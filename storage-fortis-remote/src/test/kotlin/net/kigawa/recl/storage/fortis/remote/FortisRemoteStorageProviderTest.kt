package net.kigawa.recl.storage.fortis.remote

import java.nio.file.Path
import net.kigawa.recl.core.ContextAggregate
import net.kigawa.recl.core.ContextKind
import net.kigawa.recl.core.ContextStatus
import net.kigawa.recl.core.OperationReceipt
import net.kigawa.recl.core.ReadResult
import net.kigawa.recl.core.WriteResult
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FortisRemoteStorageProviderTest {
    @field:TempDir
    lateinit var directory: Path

    private var fixture: FortisRemoteFixture? = null

    @AfterEach
    fun closeFixture() {
        fixture?.close()
        fixture = null
    }

    private fun settings(
        nodes: String? = "kv-server=127.0.0.1:7000",
        nodeId: String? = null,
        ca: String? = null,
        cert: String? = null,
        key: String? = null,
    ) = buildMap {
        if (nodes != null) put("nodes", nodes)
        if (nodeId != null) put("nodeId", nodeId)
        if (ca != null) put("ca", ca)
        if (cert != null) put("cert", cert)
        if (key != null) put("key", key)
    }

    @Test
    fun incompleteSettingsAreRejected() {
        val provider = FortisRemoteStorageProvider()
        assertEqualsMessage("nodes is required", assertFailsWith<IllegalArgumentException> {
            provider.open(settings(nodes = null))
        })
        assertEqualsMessage("host:port", assertFailsWith<IllegalArgumentException> {
            provider.open(settings(nodes = "kv-server=localhost"))
        })
        assertEqualsMessage("invalid port", assertFailsWith<IllegalArgumentException> {
            provider.open(settings(nodes = "kv-server=localhost:not-a-port"))
        })
        assertEqualsMessage("duplicate addresses", assertFailsWith<IllegalArgumentException> {
            provider.open(settings(nodes = "a=127.0.0.1:7000,b=127.0.0.1:7000"))
        })
        assertEqualsMessage("not listed in nodes", assertFailsWith<IllegalArgumentException> {
            provider.open(settings(nodeId = "node-9"))
        })
        assertEqualsMessage("ca is required", assertFailsWith<IllegalArgumentException> {
            provider.open(settings(cert = "/tmp/x.pem", key = "/tmp/y.pem"))
        })
        assertEqualsMessage("cert is required", assertFailsWith<IllegalArgumentException> {
            provider.open(settings(ca = "/tmp/x.pem", key = "/tmp/y.pem"))
        })
        assertEqualsMessage("key is required", assertFailsWith<IllegalArgumentException> {
            provider.open(settings(ca = "/tmp/x.pem", cert = "/tmp/y.pem"))
        })
    }

    @Test
    fun contextSurvivesProviderReopen() {
        val certificates = FortisTestCertificates.create()
        val server = FortisRemoteFixture.start(certificates = certificates)
        fixture = server
        val (ca, cert, key) = certificates.writeClientMaterial(directory.toFile(), "recl")
        val spec = settings(
            nodes = "kv-server=${server.address.host}:${server.address.port}",
            ca = ca.path,
            cert = cert.path,
            key = key.path,
        )
        val provider = FortisRemoteStorageProvider()
        val aggregate = aggregate()

        provider.open(spec).use { opened ->
            assertTrue(opened.mode.contains("fortis-remote"), opened.mode)
            assertIs<WriteResult.Applied>(opened.storage.createIfAbsent(aggregate))
        }

        // サーバはそのまま、クライアントだけ作り直して読む（＝再接続してもデータは残る）
        provider.open(spec).use { reopened ->
            val read = assertIs<ReadResult.Found>(reopened.storage.get(aggregate.tenantId, aggregate.id))
            assertTrue(read.stored.storageRevision > 0)
        }
    }

    private fun assertEqualsMessage(fragment: String, error: IllegalArgumentException) {
        assertTrue(
            error.message.orEmpty().contains(fragment),
            "expected message containing '$fragment' but was: ${error.message}",
        )
    }

    private fun aggregate() = ContextAggregate(
        tenantId = "tenant-a",
        id = "0190d6c2-1a2b-7c3d-8e4f-000000000001",
        ownerId = "owner-1",
        kind = ContextKind.DECISION,
        status = ContextStatus.CONFIRMED,
        title = "Title",
        summary = "Summary",
        content = "Content",
        contentRevision = 1,
        operationReceipts = listOf(OperationReceipt("create-1", "digest-create-1", 1)),
    )
}
