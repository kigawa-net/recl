package net.kigawa.recl.storage.fortis.remote

import java.nio.file.Path
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FortisRemoteTlsTest {
    @field:TempDir
    lateinit var directory: Path

    @Test
    fun loadsCaCertificateChainAndPkcs8KeyFromPem() {
        val certificates = FortisTestCertificates.create()
        val (ca, cert, key) = certificates.writeClientMaterial(directory.toFile(), "recl")

        val config = FortisRemoteTls.tlsConfig(ca.path, cert.path, key.path)
        assertEquals(2, config.identity.certificateChain.size)
        assertEquals("RSA", config.identity.privateKey.algorithm)
        assertEquals(1, config.trustedCertificates.size)
        // サーバの CA で検証できること（CA ファイルとチェーン末尾は同じ CA）
        config.identity.certificateChain.last().verify(config.trustedCertificates.single().publicKey)
    }

    @Test
    fun missingFilesAreRejected() {
        val missing = directory.resolve("nope.pem").toString()
        val error = assertFailsWith<IllegalArgumentException> {
            FortisRemoteTls.tlsConfig(missing, missing, missing)
        }
        assertTrue(error.message.orEmpty().contains("not a readable file"), error.message)
    }

    @Test
    fun legacyRsaKeyFormatIsRejectedWithGuidance() {
        val key = directory.resolve("legacy-key.pem")
        key.toFile().writeText(
            """
            -----BEGIN RSA PRIVATE KEY-----
            MC0CAQAwBQYDK2wAAQ==
            -----END RSA PRIVATE KEY-----
            """.trimIndent(),
        )
        val error = assertFailsWith<IllegalArgumentException> {
            FortisRemoteTls.privateKey(key.toString())
        }
        assertTrue(error.message.orEmpty().contains("PKCS#8"), error.message)
    }
}
