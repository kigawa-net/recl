package net.kigawa.recl.storage.fortis.remote

import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import net.kigawa.fortis.raft.MemoryRaftPersistentStateStore
import net.kigawa.fortis.raft.RaftPersistentState
import net.kigawa.fortis.raft.StorageEngineStateMachine
import net.kigawa.fortis.raft.kv.KvNodeResolver
import net.kigawa.fortis.raft.kv.NettyQuicKvClient
import net.kigawa.fortis.raft.kv.NettyQuicKvServer
import net.kigawa.fortis.raft.kv.SingleGroupKvService
import net.kigawa.fortis.raft.log.MemoryRaftLog
import net.kigawa.fortis.raft.node.RaftNodeBuilder
import net.kigawa.fortis.raft.runtime.RaftRuntime
import net.kigawa.fortis.raft.transport.LocalRaftTransport
import net.kigawa.fortis.raft.transport.RaftPeerAddress
import net.kigawa.fortis.raft.vote.RaftVolatileState
import net.kigawa.fortis.storage.engine.mvcc.MemoryMvccStorageEngine
import net.kigawa.recl.core.ContextStorage
import net.kigawa.recl.storage.fortis.FortisContextStorage
import kotlin.time.Duration.Companion.seconds

/**
 * 単一ノードの Fortis KV サーバ（QUIC + mTLS）と、それへ接続するリモート port を 1 組用意する。
 * テストごとに別ディレクトリ・別ポートで起動するため、状態は共有されない。
 */
internal class FortisRemoteFixture private constructor(
    private val client: NettyQuicKvClient,
    private val server: NettyQuicKvServer,
    private val runtime: RaftRuntime,
    private val directory: Path,
) : AutoCloseable {
    val port: FortisRemoteKvPort = FortisRemoteKvPort(client, NODE_ID, 10.seconds)
    val storage: ContextStorage = FortisContextStorage(port)

    /** サーバの実アドレス（provider の `nodes` 設定に渡す）。 */
    val address: RaftPeerAddress get() = server.boundAddress

    override fun close() {
        try {
            runBlocking {
                try {
                    client.close()
                } finally {
                    try {
                        server.stop()
                    } finally {
                        runtime.stop()
                    }
                }
            }
        } finally {
            directory.toFile().deleteRecursively()
        }
    }

    companion object {
        const val NODE_ID = "kv-server"

        /**
         * @param elect false なら選挙を起こさない（フォロワー）。`NOT_LEADER` の写像検証に使う。
         * @param allowedPrincipals サーバ側の allow-list。null なら許可リストなし。
         */
        fun start(
            principal: String = "recl",
            allowedPrincipals: Set<String>? = setOf("recl"),
            elect: Boolean = true,
            certificates: FortisTestCertificates = FortisTestCertificates.create(),
        ): FortisRemoteFixture = runBlocking {
            val directory = Files.createTempDirectory("recl-fortis-remote")
            val machine = StorageEngineStateMachine(MemoryMvccStorageEngine())
            val node = RaftNodeBuilder(
                nodeId = "node-1",
                peerIds = emptySet(),
                persistentStateStore = MemoryRaftPersistentStateStore(RaftPersistentState(0)),
                volatileState = RaftVolatileState(),
                log = MemoryRaftLog(),
                stateMachine = machine,
            ).build()
            val runtime = RaftRuntime(node, LocalRaftTransport())
            if (elect) runtime.onElectionTimeout()
            val service = SingleGroupKvService(runtime, allowedPrincipals = allowedPrincipals)
            val server = NettyQuicKvServer(
                RaftPeerAddress("127.0.0.1", 0),
                certificates.serverTls(NODE_ID),
                service,
            )
            server.start()
            val client = NettyQuicKvClient(
                KvNodeResolver { server.boundAddress },
                certificates.clientTls(principal),
                connectTimeout = 5.seconds,
                requestTimeout = 10.seconds,
            )
            FortisRemoteFixture(client, server, runtime, directory)
        }
    }
}
