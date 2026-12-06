package net.kigawa.recl.storage.fortis.remote

import kotlinx.coroutines.runBlocking
import net.kigawa.fortis.raft.kv.KvNodeResolver
import net.kigawa.fortis.raft.kv.NettyQuicKvClient
import net.kigawa.fortis.raft.transport.RaftPeerAddress
import net.kigawa.recl.storage.fortis.FortisConditionalBatch
import net.kigawa.recl.storage.fortis.FortisLookupResult
import net.kigawa.recl.storage.fortis.FortisMutation
import net.kigawa.recl.storage.fortis.FortisOutcome
import net.kigawa.recl.storage.fortis.FortisRead
import net.kigawa.recl.storage.fortis.FortisScanResult
import net.kigawa.recl.storage.fortis.FortisSubmitResult
import org.junit.jupiter.api.AfterEach
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** リモート port の写像（エラー分類・scan・lookup）を検証する。契約そのものは [FortisRemoteKvPortContractTest]。 */
class FortisRemoteKvPortTest {
    private val key = "prefix/1"
    private val value = "value".encodeToByteArray()
    private var fixture: FortisRemoteFixture? = null

    @AfterEach
    fun closeFixture() {
        fixture?.close()
        fixture = null
    }

    private fun open(
        principal: String = "recl",
        allowedPrincipals: Set<String>? = setOf("recl"),
        elect: Boolean = true,
    ) = FortisRemoteFixture.start(principal, allowedPrincipals, elect).also { fixture = it }

    private fun batch(requestId: String, bytes: ByteArray = value) = FortisConditionalBatch(
        principal = "ignored-by-server",
        requestId = requestId,
        conditions = emptyList(),
        mutations = listOf(FortisMutation.Put(key, bytes)),
    )

    @Test
    fun submitReadAndLookupRoundTrip() {
        val f = open()
        val submitted = assertIs<FortisSubmitResult.Stored>(f.port.submit(batch("s1")))
        assertEquals(FortisOutcome.Applied, submitted.receipt.outcome)

        val read = assertIs<FortisRead.Value>(f.port.getLinearizable(key))
        assertContentEquals(value, read.value)
        assertEquals(submitted.receipt.logIndex, read.revision)

        assertIs<FortisLookupResult.Found>(f.port.lookup(batch("s1")))
        assertEquals(FortisLookupResult.DigestMismatch, f.port.lookup(batch("s1", "other".encodeToByteArray())))
        assertEquals(FortisLookupResult.ReceiptExpiredOrUnknown, f.port.lookup(batch("never")))

        // 再送は再提案されず同じ結果
        val resent = assertIs<FortisSubmitResult.Stored>(f.port.submit(batch("s1")))
        assertEquals(submitted.receipt.logIndex, resent.receipt.logIndex)

        // 既に存在するキーへ Absent 条件 → Rejected（raftIndex 付き）
        val rejected = assertIs<FortisSubmitResult.Stored>(
            f.port.submit(
                FortisConditionalBatch(
                    principal = "ignored-by-server",
                    requestId = "s2",
                    conditions = listOf(net.kigawa.recl.storage.fortis.FortisCondition.Absent(key)),
                    mutations = listOf(FortisMutation.Put(key, value)),
                ),
            ),
        )
        val outcome = assertIs<FortisOutcome.Rejected>(rejected.receipt.outcome)
        assertEquals(0, outcome.failedConditionIndex)
    }

    @Test
    fun sameRequestIdAcrossPrincipalsDoesNotCollide() {
        // リモートでは principal は証明書で上書きされる。requestId に principal を前置して
        // テナント跨ぎの digest 不一致（→ OutcomeUnknown）を防ぐ。
        val f = open()
        val first = FortisConditionalBatch(
            principal = "tenant-a",
            requestId = "shared-1",
            conditions = emptyList(),
            mutations = listOf(FortisMutation.Put("a/1", "v1".encodeToByteArray())),
        )
        val second = FortisConditionalBatch(
            principal = "tenant-b",
            requestId = "shared-1",
            conditions = emptyList(),
            mutations = listOf(FortisMutation.Put("b/1", "v2".encodeToByteArray())),
        )
        assertIs<FortisSubmitResult.Stored>(f.port.submit(first))
        val stored = assertIs<FortisSubmitResult.Stored>(f.port.submit(second))
        assertEquals(FortisOutcome.Applied, stored.receipt.outcome)
        assertIs<FortisLookupResult.Found>(f.port.lookup(first))
        assertIs<FortisLookupResult.Found>(f.port.lookup(second))
    }

    @Test
    fun followerAnswersUnavailableInsteadOfProposing() {
        val f = open(elect = false)
        val submitted = assertIs<FortisSubmitResult.Unavailable>(f.port.submit(batch("s1")))
        assertTrue(submitted.reason.contains("NOT_LEADER"), submitted.reason)
        assertEquals(FortisRead.Unavailable, f.port.getLinearizable(key))
        assertIs<FortisLookupResult.Unavailable>(f.port.lookup(batch("s1")))
    }

    @Test
    fun deniedPrincipalIsUnavailable() {
        val f = open(principal = "intruder", allowedPrincipals = setOf("recl"))
        val submitted = assertIs<FortisSubmitResult.Unavailable>(f.port.submit(batch("s1")))
        assertTrue(submitted.reason.contains("PERMISSION_DENIED"), submitted.reason)
        assertEquals(FortisRead.Unavailable, f.port.getLinearizable(key))
        assertIs<FortisLookupResult.Unavailable>(f.port.lookup(batch("s1")))
    }

    @Test
    fun unreachableServerFailsClosed() {
        val certificates = FortisTestCertificates.create()
        val client = NettyQuicKvClient(
            KvNodeResolver { RaftPeerAddress("127.0.0.1", 1) },
            certificates.clientTls("recl"),
            connectTimeout = 300.milliseconds,
            requestTimeout = 300.milliseconds,
        )
        val port = FortisRemoteKvPort(client, "kv-server", 1.seconds)
        try {
            // 読み取りは確定できない → Unavailable
            assertEquals(FortisRead.Unavailable, port.getLinearizable(key))
            // 書き込みは結果が確認できない → OutcomeUnknown（lookup で照合される）
            assertIs<FortisSubmitResult.OutcomeUnknown>(port.submit(batch("s1")))
            assertIs<FortisLookupResult.Unavailable>(port.lookup(batch("s1")))
            assertIs<FortisScanResult.Unavailable>(port.scanPrefix("prefix/", 10, null, null))
        } finally {
            runBlocking { client.close() }
        }
    }

    @Test
    fun scanPaginatesAndRejectsForeignCursors() {
        val f = open()
        assertIs<FortisSubmitResult.Stored>(f.port.submit(batch("a", "v1".encodeToByteArray())))
        val second = assertIs<FortisSubmitResult.Stored>(
            f.port.submit(
                FortisConditionalBatch(
                    principal = "ignored-by-server",
                    requestId = "b",
                    conditions = emptyList(),
                    mutations = listOf(FortisMutation.Put("prefix/2", "v2".encodeToByteArray())),
                ),
            ),
        )

        val firstPage = assertIs<FortisScanResult.Page>(f.port.scanPrefix("prefix/", 1, null, null))
        assertEquals(1, firstPage.entries.size)
        assertEquals("prefix/1", firstPage.entries.single().key)
        val cursor = assertNotNull(firstPage.nextCursor)

        // 書き込みがあっても pinned revision のまま続きを読める
        val nextPage = assertIs<FortisScanResult.Page>(
            f.port.scanPrefix("prefix/", 1, firstPage.revision, cursor),
        )
        assertEquals(firstPage.revision, nextPage.revision)
        assertEquals("prefix/2", nextPage.entries.single().key)
        assertEquals(second.receipt.logIndex, nextPage.entries.single().revision)

        // 別 prefix の cursor は使えない
        assertIs<FortisScanResult.InvalidCursor>(f.port.scanPrefix("other/", 1, firstPage.revision, cursor))
        // 過去より新しい revision は要求できない
        assertIs<FortisScanResult.Unavailable>(f.port.scanPrefix("prefix/", 10, Long.MAX_VALUE, null))
    }
}
