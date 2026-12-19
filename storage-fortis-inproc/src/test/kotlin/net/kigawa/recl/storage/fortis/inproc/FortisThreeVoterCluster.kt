package net.kigawa.recl.storage.fortis.inproc

import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.kigawa.fortis.io.fs.Fs
import net.kigawa.fortis.raft.FileRaftPersistentStateStore
import net.kigawa.fortis.raft.StorageEngineStateMachine
import net.kigawa.fortis.raft.batch.ConditionalBatchClient
import net.kigawa.fortis.raft.leader.LeaderNode
import net.kigawa.fortis.raft.log.FileRaftLog
import net.kigawa.fortis.raft.node.CoroutineRaftTimer
import net.kigawa.fortis.raft.node.RaftNodeBuilder
import net.kigawa.fortis.raft.node.RaftTimeoutEvent
import net.kigawa.fortis.raft.node.RandomizedRaftElectionTimeoutProvider
import net.kigawa.fortis.raft.runtime.RaftRuntime
import net.kigawa.fortis.raft.scan.RevisionScanClient
import net.kigawa.fortis.raft.snapshot.FileRaftSnapshotStore
import net.kigawa.fortis.raft.snapshot.RaftSnapshotApplier
import net.kigawa.fortis.raft.transport.RaftRpcChannel
import net.kigawa.fortis.raft.transport.RaftRpcHandler
import net.kigawa.fortis.raft.transport.RaftTransportException
import net.kigawa.fortis.raft.transport.RpcRaftTransport
import net.kigawa.fortis.raft.transport.codec.RaftRpcCodec
import net.kigawa.fortis.raft.vote.RaftVolatileState
import net.kigawa.fortis.storage.engine.mvcc.MemoryMvccStorageEngine
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * In-process three-voter Fortis Raft cluster used by recl #65 evidence tests. Runs the real Fortis
 * RaftRuntime stack (durable log, persistent state, snapshots, leader election) with RPC carried
 * over a controllable loopback bus so tests can partition voters without sockets.
 *
 * Not production code: the single-node embedder remains [FortisInprocNode].
 */
internal class FortisThreeVoterCluster private constructor(
    private val root: Path,
    val voterIds: List<String>,
) : AutoCloseable {
    private val codec = RaftRpcCodec()
    private val nodes = Collections.synchronizedMap(HashMap<String, Voter>())

    internal inner class Voter(
        val id: String,
        val dir: Path,
        val machine: StorageEngineStateMachine,
        @Volatile var runtime: RaftRuntime?,
        @Volatile var handler: RaftRpcHandler?,
        @Volatile var job: CompletableJob?,
    ) {
        /** peerId -> blocked flag. Both directions are cut independently. */
        val blocked = Collections.synchronizedSet(HashSet<String>())

        val isLeader: Boolean
            get() = runtime?.currentNode is LeaderNode

        /** The synchronous KV port bound to this voter's runtime. Valid while it is the leader. */
        fun kvPort(): FortisRaftKvPort {
            val runtime = requireNotNull(runtime) { "voter $id is stopped" }
            return FortisRaftKvPort(
                runtime, machine,
                ConditionalBatchClient(runtime, TIMEOUT),
                RevisionScanClient(runtime, TIMEOUT),
                TIMEOUT,
            )
        }

        suspend fun knownLeaderId(): String? = runtime?.knownLeaderId()
    }

    private inner class BusChannel(private val voter: Voter) : RaftRpcChannel {
        override suspend fun request(peerId: String, frame: ByteArray): ByteArray {
            val target = nodes[peerId] ?: throw RaftTransportException("unknown peer $peerId")
            if (voter.blocked.contains(peerId) || target.blocked.contains(voter.id)) {
                // Must be a RaftTransportException: RaftRuntime swallows that type around
                // concurrent RPCs, so a partition kills neither the sibling vote request nor the
                // caller's election round (an IOException would cancel the whole coroutineScope).
                throw RaftTransportException("partition: ${voter.id} <-> $peerId", IOException("partitioned"))
            }
            val handler = requireNotNull(target.handler) { "peer $peerId is stopped" }
            val decoded = codec.decode(frame)
            val message = when (decoded) {
                is net.kigawa.fortis.raft.transport.codec.RaftRpcDecodeResult.Success -> decoded.message
                else -> throw RaftTransportException("undecodable Raft RPC frame (${frame.size} bytes)")
            }
            val response = handler.handle(message)
            return codec.encode(response)
        }
    }

    fun voter(id: String): Voter = requireNotNull(nodes[id]) { "unknown voter $id" }

    fun leaders(): List<Voter> = synchronized(nodes) { nodes.values.filter { it.isLeader } }

    /** Waits for a leader other than [exclude]. Elections run on the voters' own randomized timers.
     * CI runners can be slow, so the default ceiling is generous. */
    fun awaitLeader(timeout: Duration = 45.seconds, exclude: Voter? = null): Voter = runBlocking {
        withTimeout(timeout) {
            while (true) {
                delay(100)
                val candidate = synchronized(nodes) { nodes.values }
                    .filter { it !== exclude }
                    .firstNotNullOfOrNull { voter -> voter.knownLeaderId()?.let { nodes[it] } }
                if (candidate != null && candidate.isLeader && candidate !== exclude) {
                    return@withTimeout candidate
                }
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    /** Isolates [a] from [b] in both directions. */
    fun partition(a: Voter, b: Voter) {
        a.blocked.add(b.id)
        b.blocked.add(a.id)
    }

    fun heal(a: Voter, b: Voter) {
        a.blocked.remove(b.id)
        b.blocked.remove(a.id)
    }

    fun isolate(voter: Voter) {
        voterIds.filter { it != voter.id }.forEach { peer -> partition(voter, voter(peer)) }
    }

    fun rejoin(voter: Voter) {
        voterIds.filter { it != voter.id }.forEach { peer -> heal(voter, voter(peer)) }
    }

    /** Stops every voter process (durable dirs survive); the cluster can be restarted via [restart]. */
    fun stopAll() {
        synchronized(nodes) { nodes.values.toList() }.forEach { voter ->
            runBlocking {
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                    runCatching { voter.runtime?.stop() }
                }
                voter.job?.cancelAndJoin()
            }
            voter.runtime = null
            voter.handler = null
        }
    }

    /** Restarts every voter from its durable directory and re-elects a leader. */
    fun restart(): Voter {
        stopAll()
        synchronized(nodes) { nodes.keys.toList() }.forEach { id -> startVoter(id) }
        return awaitLeader()
    }

    override fun close() {
        runCatching { stopAll() }
    }

    private fun startVoter(id: String) {
        val dir = Files.createDirectories(root.resolve(id))
        val machine = StorageEngineStateMachine(MemoryMvccStorageEngine())
        val voter = Voter(id, dir, machine, runtime = null, handler = null, job = null)
        nodes[id] = voter
        val job = SupervisorJob()
        val scope = CoroutineScope(Dispatchers.IO + job)
        val peers = voterIds.filter { it != id }.toSet()
        runBlocking {
            val log = FileRaftLog.open(Fs.getPath(dir.resolve("log").toString()).toFile())
            val state = FileRaftPersistentStateStore(Fs.getPath(dir.resolve("state").toString()).toFile())
            val snapshots = FileRaftSnapshotStore(Fs.getPath(dir.resolve("snapshot").toString()).toFile())
            val timer = CoroutineRaftTimer(
                scope,
                RandomizedRaftElectionTimeoutProvider(300.milliseconds, 600.milliseconds),
                150.milliseconds,
            ) { event ->
                val runtime = voter.runtime ?: return@CoroutineRaftTimer
                when (event) {
                    RaftTimeoutEvent.Election -> runtime.onElectionTimeout()
                    RaftTimeoutEvent.Heartbeat -> runtime.onHeartbeatTimeout()
                }
            }
            val node = RaftNodeBuilder(id, peers, state, RaftVolatileState(), log, machine, timer).build(
                snapshots, RaftSnapshotApplier { _, data -> machine.restoreSnapshot(data) },
            )
            val runtime = RaftRuntime(
                node, RpcRaftTransport(BusChannel(voter)), snapshots,
                proposalCoroutineContext = scope.coroutineContext,
                snapshotApplier = RaftSnapshotApplier { _, data -> machine.installSnapshot(data) },
            )
            voter.runtime = runtime
            voter.handler = RaftRpcHandler(runtime)
            voter.job = job
            withContext(Dispatchers.IO) { runtime.start() }
            timer.reset(RaftTimeoutEvent.Election)
        }
    }

    companion object {
        internal val TIMEOUT: Duration = 5.seconds

        fun start(root: Path, voterIds: List<String> = listOf("voter-1", "voter-2", "voter-3")): FortisThreeVoterCluster {
            require(voterIds.size == 3) { "exactly three voters expected" }
            val cluster = FortisThreeVoterCluster(Files.createDirectories(root), voterIds)
            voterIds.forEach { cluster.startVoter(it) }
            return cluster
        }
    }
}
