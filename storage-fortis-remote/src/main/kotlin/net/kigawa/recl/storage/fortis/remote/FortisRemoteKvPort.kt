package net.kigawa.recl.storage.fortis.remote

import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import net.kigawa.fortis.raft.batch.ConditionalBatchRequest
import net.kigawa.fortis.raft.batch.KvCondition
import net.kigawa.fortis.raft.batch.KvMutation
import net.kigawa.fortis.raft.kv.KvConditionalBatch
import net.kigawa.fortis.raft.kv.KvErrorCode
import net.kigawa.fortis.raft.kv.KvOutcome
import net.kigawa.fortis.raft.kv.KvReceipt
import net.kigawa.fortis.raft.kv.KvRequest
import net.kigawa.fortis.raft.kv.KvResponse
import net.kigawa.fortis.raft.kv.NettyQuicKvClient
import net.kigawa.recl.storage.fortis.FortisConditionalBatch
import net.kigawa.recl.storage.fortis.FortisCondition
import net.kigawa.recl.storage.fortis.FortisKvPort
import net.kigawa.recl.storage.fortis.FortisLookupResult
import net.kigawa.recl.storage.fortis.FortisMutation
import net.kigawa.recl.storage.fortis.FortisOutcome
import net.kigawa.recl.storage.fortis.FortisRead
import net.kigawa.recl.storage.fortis.FortisReceipt
import net.kigawa.recl.storage.fortis.FortisScanEntry
import net.kigawa.recl.storage.fortis.FortisScanResult
import net.kigawa.recl.storage.fortis.FortisSubmitResult

/**
 * Fortis の公開 KV API（`docs/kv-api-protocol.md`）経由の [FortisKvPort]。
 *
 * 同期の port を suspend のクライアントへ `runBlocking` で接続する。principal は**サーバが mTLS
 * 証明書から導出**するため送信しない（[FortisConditionalBatch.principal] は無視される）。
 *
 * 失敗の写像（recl の契約を壊さないため fail-safe）:
 * - 読み取り・scan・lookup が確定できない → `Unavailable`
 * - 書き込みが `OutcomeUnknown`、または接続・タイムアウトの失敗 → `OutcomeUnknown`
 *   （クライアントは同じ requestId で再送するか `lookup` で照合する）
 * - サーバが「まだ提案していない」と断言できるエラー（NOT_LEADER / INVALID_ARGUMENT /
 *   PERMISSION_DENIED / UNAUTHENTICATED / PROTOCOL_VERSION_UNSUPPORTED）→ `Unavailable`
 *
 * [NettyQuicKvClient.callWithRedirect] を使うので、証明書検証済みの `NOT_LEADER` ヒントを追って再送する。
 */
class FortisRemoteKvPort(
    private val client: NettyQuicKvClient,
    private val nodeId: String,
    private val timeout: Duration = DEFAULT_TIMEOUT,
) : FortisKvPort {
    init {
        require(timeout.isPositive() && timeout.isFinite()) { "timeout must be positive and finite" }
    }

    private val traceCounter = AtomicLong()

    override fun getLinearizable(key: String): FortisRead = execute(
        request = KvRequest.GetWithRevision(traceId(), key.toByteArray(Charsets.UTF_8)),
        onFailure = { FortisRead.Unavailable },
    ) { response ->
        when (response) {
            is KvResponse.Value -> FortisRead.Value(response.value, response.revision)
            KvResponse.Absent -> FortisRead.Absent
            else -> FortisRead.Unavailable
        }
    }

    override fun submit(batch: FortisConditionalBatch): FortisSubmitResult = execute(
        request = KvRequest.Submit(scopedRequestId(batch), batch.toKvBatch()),
        // 送信結果が確認できないときだけ OutcomeUnknown（lookup で照合される）
        onFailure = { FortisSubmitResult.OutcomeUnknown },
    ) { response ->
        when (response) {
            is KvResponse.Stored -> FortisSubmitResult.Stored(response.receipt.toPortReceipt())
            KvResponse.DigestMismatch -> FortisSubmitResult.DigestMismatch
            KvResponse.OutcomeUnknown -> FortisSubmitResult.OutcomeUnknown
            is KvResponse.Unavailable -> FortisSubmitResult.Unavailable(response.reason)
            is KvResponse.Error ->
                if (response.code.knowsNotProposed) {
                    FortisSubmitResult.Unavailable(response.describe())
                } else {
                    FortisSubmitResult.OutcomeUnknown
                }

            else -> FortisSubmitResult.OutcomeUnknown
        }
    }

    override fun lookup(batch: FortisConditionalBatch): FortisLookupResult = execute(
        request = KvRequest.Lookup(scopedRequestId(batch), batch.toKvBatch()),
        onFailure = { FortisLookupResult.Unavailable("transport failure") },
    ) { response ->
        when (response) {
            is KvResponse.Found -> FortisLookupResult.Found(response.receipt.toPortReceipt())
            KvResponse.DigestMismatch -> FortisLookupResult.DigestMismatch
            KvResponse.ReceiptExpiredOrUnknown -> FortisLookupResult.ReceiptExpiredOrUnknown
            is KvResponse.Unavailable -> FortisLookupResult.Unavailable(response.reason)
            is KvResponse.Error -> FortisLookupResult.Unavailable(response.describe())
            else -> FortisLookupResult.Unavailable("unexpected response: $response")
        }
    }

    override fun scanPrefix(
        prefix: String,
        pageSize: Int,
        readRevision: Long?,
        cursor: ByteArray?,
    ): FortisScanResult = execute(
        request = KvRequest.Scan(
            requestId = traceId(),
            prefix = prefix.toByteArray(Charsets.UTF_8),
            readRevision = readRevision ?: 0L,
            cursor = cursor,
            pageSize = pageSize,
        ),
        onFailure = { FortisScanResult.Unavailable("transport failure") },
    ) { response ->
        when (response) {
            is KvResponse.ScanPage -> FortisScanResult.Page(
                response.entries.map { FortisScanEntry(it.key.toString(Charsets.UTF_8), it.value, it.revision) },
                response.revision,
                response.nextCursor,
            )

            is KvResponse.RevisionCompacted -> FortisScanResult.RevisionCompacted(response.floor)
            is KvResponse.InvalidCursor -> FortisScanResult.InvalidCursor(response.reason)
            is KvResponse.Unsupported -> FortisScanResult.Unsupported(response.reason)
            is KvResponse.Unavailable -> FortisScanResult.Unavailable(response.reason)
            is KvResponse.Error -> FortisScanResult.Unavailable(response.describe())
            else -> FortisScanResult.Unavailable("unexpected response: $response")
        }
    }

    private fun <T> execute(request: KvRequest, onFailure: (Throwable) -> T, map: (KvResponse) -> T): T {
        val response = try {
            runBlocking { withTimeout(timeout) { client.callWithRedirect(nodeId, request) } }
        } catch (cause: TimeoutCancellationException) {
            return onFailure(cause)
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Exception) {
            return onFailure(cause)
        }
        return map(response)
    }

    private fun traceId(): String = "r-${traceCounter.incrementAndGet()}-${UUID.randomUUID()}"

    /**
     * 受付記録の衝突を避けるため requestId に principal を前置する。
     *
     * リモートでは principal が**クライアント証明書で上書き**されるので、in-process 版の
     * 「principal = tenant」前提がそのままは成立しない（同じ requestId を別テナントで使うと
     * digest 不一致 → `OutcomeUnknown` になる）。submit と lookup が同じ変換をすること。
     */
    private fun scopedRequestId(batch: FortisConditionalBatch): String {
        val scoped = "${batch.principal}/${batch.requestId}"
        if (scoped.toByteArray(Charsets.UTF_8).size <= MAX_IDENTITY_BYTES) return scoped
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(batch.principal.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "${batch.requestId.take(160)}-t$digest"
    }

    private fun FortisConditionalBatch.toKvBatch() = KvConditionalBatch(
        conditions = conditions.map { condition ->
            when (condition) {
                is FortisCondition.Absent -> KvCondition.Absent(condition.key.toByteArray(Charsets.UTF_8))
                is FortisCondition.RevisionEquals ->
                    KvCondition.RevisionEquals(condition.key.toByteArray(Charsets.UTF_8), condition.revision)
            }
        },
        mutations = mutations.map { mutation ->
            when (mutation) {
                is FortisMutation.Put -> KvMutation.Put(mutation.key.toByteArray(Charsets.UTF_8), mutation.value)
            }
        },
    )

    private fun KvReceipt.toPortReceipt() = FortisReceipt(
        logIndex = logIndex,
        outcome = when (val outcome = outcome) {
            KvOutcome.Applied -> FortisOutcome.Applied
            is KvOutcome.Rejected -> FortisOutcome.Rejected(outcome.failedCondition, outcome.observedRevision)
        },
    )

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS: Long = 10
        private const val MAX_IDENTITY_BYTES = ConditionalBatchRequest.MAX_IDENTITY_LENGTH
        private val DEFAULT_TIMEOUT: Duration = DEFAULT_TIMEOUT_SECONDS.seconds

        /** サーバが「まだ提案していない」と断言できるエラー。 */
        private val notProposedCodes = setOf(
            KvErrorCode.NOT_LEADER,
            KvErrorCode.INVALID_ARGUMENT,
            KvErrorCode.PERMISSION_DENIED,
            KvErrorCode.UNAUTHENTICATED,
            KvErrorCode.PROTOCOL_VERSION_UNSUPPORTED,
        )

        private val KvErrorCode.knowsNotProposed: Boolean get() = this in notProposedCodes

        private fun KvResponse.Error.describe(): String = "$code: $message"
    }
}
