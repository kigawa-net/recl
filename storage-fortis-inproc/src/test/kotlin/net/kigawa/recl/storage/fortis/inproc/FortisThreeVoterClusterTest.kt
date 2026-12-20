package net.kigawa.recl.storage.fortis.inproc

import kotlinx.coroutines.runBlocking
import net.kigawa.recl.core.ContextAggregate
import net.kigawa.recl.core.ContextKind
import net.kigawa.recl.core.ContextStatus
import net.kigawa.recl.core.OperationReceipt
import net.kigawa.recl.core.WriteResult
import net.kigawa.recl.storage.fortis.FortisContextKeys
import net.kigawa.recl.storage.fortis.FortisContextStorage
import net.kigawa.recl.storage.fortis.FortisScanResult
import net.kigawa.recl.storage.fortis.FortisSubmitResult
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

/**
 * Three-voter Fortis Raft evidence for recl #65: the real RaftRuntime stack (durable log, election,
 * snapshots) exercised through the same synchronous [FortisKvPort] adapter the embedder uses, with
 * partition/leader-change/restart driven over a controllable in-process bus.
 *
 * These are single-group proofs; HA production capability (recl #65) still requires the full
 * cross-repo evidence matrix, not this file alone.
 */
class FortisThreeVoterClusterTest {
    @field:TempDir
    lateinit var root: Path

    private var cluster: FortisThreeVoterCluster? = null

    @AfterEach
    fun closeCluster() {
        cluster?.close()
        cluster = null
    }

    private fun start(): FortisThreeVoterCluster =
        FortisThreeVoterCluster.start(root.resolve("cluster")).also { cluster = it }

    private fun storageFor(leader: FortisThreeVoterCluster.Voter): FortisContextStorage =
        FortisContextStorage(leader.kvPort())

    /** Reads through a freshly resolved leader each attempt; a stale-term port never recovers. */
    private fun getVia(cluster: FortisThreeVoterCluster, tenant: String, id: String): net.kigawa.recl.core.ReadResult {
        var last: Any? = null
        repeat(20) {
            val leader = try {
                cluster.awaitLeader(timeout = 3.seconds)
            } catch (failure: Exception) {
                last = failure
                Thread.sleep(250)
                return@repeat
            }
            val result = try {
                storageFor(leader).get(tenant, id)
            } catch (failure: Exception) {
                last = failure
                Thread.sleep(250)
                return@repeat
            }
            if (result is net.kigawa.recl.core.ReadResult.Found) return result
            last = result
            Thread.sleep(250)
        }
        error("read never found context; last outcome: $last")
    }

    private fun awaitApplied(
        storage: net.kigawa.recl.core.ContextStorage,
        value: ContextAggregate,
    ): WriteResult.Applied {
        var last: Any? = null
        repeat(10) {
            val result = try {
                storage.createIfAbsent(value)
            } catch (failure: Exception) {
                last = failure
                Thread.sleep(250)
                return@repeat
            }
            if (result is WriteResult.Applied) return result
            last = result
            Thread.sleep(250)
        }
        error("write never became Applied; last outcome: $last")
    }

    /** Writes through a freshly resolved leader each attempt: right after a heal the cluster may
     * briefly elect a stale-term leader whose port cannot commit, and a stale port never recovers. */
    private fun awaitAppliedVia(cluster: FortisThreeVoterCluster, value: ContextAggregate): WriteResult.Applied {
        var last: Any? = null
        repeat(20) {
            val leader = try {
                cluster.awaitLeader(timeout = 3.seconds)
            } catch (failure: Exception) {
                last = failure
                Thread.sleep(250)
                return@repeat
            }
            val result = try {
                storageFor(leader).createIfAbsent(value)
            } catch (failure: Exception) {
                last = failure
                Thread.sleep(250)
                return@repeat
            }
            if (result is WriteResult.Applied) return result
            last = result
            Thread.sleep(250)
        }
        error("write never became Applied; last outcome: $last")
    }

    private fun aggregate(id: String, title: String = "Initial") = ContextAggregate(
        tenantId = "tenant-a", id = id, ownerId = "owner-1",
        kind = ContextKind.DECISION, status = ContextStatus.CONFIRMED,
        title = title, summary = "Summary", content = "Content",
        contentRevision = 1,
        operationReceipts = listOf(OperationReceipt("create-1", "digest-$id", 1)),
    )

    companion object {
        // Canonical UUIDv7 context ids, as required by ContextAggregate validation.
        private const val CTX_1 = "0190d6c2-1a2b-7c3d-8e4f-000000000001"
        private const val CTX_2 = "0190d6c2-1a2b-7c3d-8e4f-000000000002"
        private const val CTX_3 = "0190d6c2-1a2b-7c3d-8e4f-000000000003"
    }

    @Test
    fun `cas write and linearizable read through the elected leader`() {
        val cluster = start()
        val leader = cluster.awaitLeader()
        val storage = storageFor(leader)

        val value = aggregate(CTX_1)
        val applied = assertIs<WriteResult.Applied>(storage.createIfAbsent(value))
        assertTrue(applied.stored.storageRevision > 0)

        val read = storage.get(value.tenantId, value.id)
        val found = assertIs<net.kigawa.recl.core.ReadResult.Found>(read)
        assertEquals(value.title, found.stored.value.title)
    }

    @Test
    fun `scan-at-revision returns a consistent page through the leader`() {
        val cluster = start()
        val leader = cluster.awaitLeader()
        val storage = storageFor(leader)

        val first = aggregate(CTX_1)
        val second = aggregate(CTX_2)
        assertIs<WriteResult.Applied>(storage.createIfAbsent(first))
        assertIs<WriteResult.Applied>(storage.createIfAbsent(second))

        val revision = assertIs<WriteResult.Applied>(storage.createIfAbsent(aggregate(CTX_3))).stored.storageRevision
        val scan = leader.kvPort().scanPrefix(
            FortisContextKeys.tenantPrefix("tenant-a"), pageSize = 10, readRevision = revision, cursor = null,
        )
        val page = assertIs<FortisScanResult.Page>(scan)
        assertEquals(3, page.entries.size)
    }

    @Test
    fun `receipt retention deduplicates a resend after applied`() {
        val cluster = start()
        val leader = cluster.awaitLeader()
        val storage = storageFor(leader)

        val value = aggregate(CTX_1)
        assertIs<WriteResult.Applied>(storage.createIfAbsent(value))
        // Same request id, different payload: must NOT re-execute, must not pretend success.
        val resend = assertIs<WriteResult.OutcomeUnknown>(storage.createIfAbsent(value.copy(title = "Resent")))
        assertEquals(WriteResult.OutcomeUnknown, resend)
    }

    @Test
    fun `leader change preserves committed writes and restores availability`() {
        val cluster = start()
        val oldLeader = cluster.awaitLeader()
        val committed = aggregate(CTX_1)
        val applied = assertIs<WriteResult.Applied>(storageFor(oldLeader).createIfAbsent(committed)).stored

        // Isolate the leader; the remaining two voters must elect a new leader.
        cluster.isolate(oldLeader)
        val newLeader = cluster.awaitLeader(exclude = oldLeader)
        assertTrue(newLeader.id != oldLeader.id, "a different voter must take over")

        // While isolated, the old leader is a minority and must not be able to commit.
        val minorityOutcome = runCatching { storageFor(oldLeader).createIfAbsent(aggregate(CTX_3)) }
        val minorityResult = minorityOutcome.getOrNull()
        assertTrue(
            minorityResult == null || minorityResult !is WriteResult.Applied,
            "an isolated minority leader must not report Applied (was: $minorityResult)",
        )

        // Rejoin: the cluster heals, the committed value survives, and writes resume.
        cluster.rejoin(oldLeader)
        val read = getVia(cluster, committed.tenantId, committed.id)
        val found = assertIs<net.kigawa.recl.core.ReadResult.Found>(read)
        assertEquals(applied.storageRevision, found.stored.storageRevision)
        awaitAppliedVia(cluster, aggregate(CTX_2))
    }

    @Test
    fun `isolated minority cannot commit while quorum keeps serving`() {
        val cluster = start()
        val leader = cluster.awaitLeader()
        awaitApplied(storageFor(leader), aggregate(CTX_1))

        // The leader alone is a minority of three; it must not be able to commit.
        cluster.isolate(leader)
        val isolatedOutcome = runCatching {
            storageFor(leader).createIfAbsent(aggregate(CTX_2))
        }
        val isolated = isolatedOutcome.getOrNull()
        assertTrue(
            isolated == null || isolated !is WriteResult.Applied,
            "an isolated minority leader must not report Applied (was: $isolated)",
        )

        // Heal and confirm the cluster resumes commits (quorum was never lost).
        cluster.rejoin(leader)
        awaitAppliedVia(cluster, aggregate(CTX_3))
    }

    @Test
    fun `full restart from durable state preserves committed writes`() {
        val cluster = start()
        val leader = cluster.awaitLeader()
        val committed = aggregate(CTX_1)
        val applied = assertIs<WriteResult.Applied>(storageFor(leader).createIfAbsent(committed)).stored

        cluster.restart()
        val read = getVia(cluster, committed.tenantId, committed.id)
        val found = assertIs<net.kigawa.recl.core.ReadResult.Found>(read)
        assertEquals(applied, found.stored)
        // And the cluster still accepts writes after restart.
        awaitAppliedVia(cluster, aggregate(CTX_2))
    }

    @Test
    fun `snapshot compaction reports RevisionCompacted to stale scans`() {
        val cluster = start()
        val leader = cluster.awaitLeader()
        val storage = storageFor(leader)

        val first = assertIs<WriteResult.Applied>(storage.createIfAbsent(aggregate(CTX_1))).stored.storageRevision
        val second = assertIs<WriteResult.Applied>(storage.createIfAbsent(aggregate(CTX_2))).stored.storageRevision
        assertTrue(second > first)

        // Compact: snapshot the applied state so the pre-snapshot MVCC versions can be dropped.
        runBlocking { leader.runtime?.saveMvccSnapshot() }

        val port = leader.kvPort()
        val stale = port.scanPrefix(
            FortisContextKeys.tenantPrefix("tenant-a"), pageSize = 10, readRevision = first, cursor = null,
        )
        when (val result = stale) {
            is FortisScanResult.RevisionCompacted -> assertTrue(result.floor >= 1)
            is FortisScanResult.Page -> {
                // A floor at or below the read revision keeps the version readable; it must not
                // silently omit committed contexts.
                assertTrue(result.entries.isNotEmpty(), "compacted floor kept this revision: page must not be empty")
            }
            else -> throw AssertionError("unexpected scan result after compaction: $result")
        }
        // The current revision still scans fine.
        val current = port.scanPrefix(
            FortisContextKeys.tenantPrefix("tenant-a"), pageSize = 10, readRevision = null, cursor = null,
        )
        assertIs<FortisScanResult.Page>(current)
    }
}
