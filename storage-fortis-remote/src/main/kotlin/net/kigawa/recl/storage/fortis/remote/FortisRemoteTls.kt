package net.kigawa.recl.storage.fortis.remote

import java.io.File
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import net.kigawa.fortis.raft.transport.netty.NettyRaftTlsConfig
import net.kigawa.fortis.raft.transport.netty.NettyRaftTlsIdentity

/**
 * リモート接続用の TLS 材料を PEM から読む。
 *
 * - 証明書: X.509 PEM（チェーンを連結してあるものを想定。`CertificateFactory` が複数枚を読む）
 * - 秘密鍵: **PKCS#8** の PEM（`openssl genpkey` / certbot の既定出力）。暗号化鍵は未対応。
 * - CA: 相手（Fortis サーバ）の証明書を検証するためのルート CA
 *
 * クライアント証明書には `fortis://client/<principal>` の SAN が 1 つ必要（Fortis 側が principal を導出する）。
 */
object FortisRemoteTls {
    fun tlsConfig(caPath: String, certificatePath: String, privateKeyPath: String): NettyRaftTlsConfig =
        NettyRaftTlsConfig(
            identity = NettyRaftTlsIdentity(
                certificateChain = certificates(certificatePath),
                privateKey = privateKey(privateKeyPath),
            ),
            trustedCertificates = certificates(caPath),
        )

    fun certificates(path: String): List<X509Certificate> {
        val file = requireReadable(path)
        val certificates = try {
            file.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificates(it) }
        } catch (cause: Exception) {
            throw IllegalArgumentException("could not read X.509 certificates from $path: ${cause.message}", cause)
        }
        require(certificates.isNotEmpty()) { "no X.509 certificate found in $path" }
        @Suppress("UNCHECKED_CAST")
        return certificates.filterIsInstance<X509Certificate>()
    }

    fun privateKey(path: String): PrivateKey {
        val pem = requireReadable(path).readText()
        val der = decodePem(pem, setOf("PRIVATE KEY"), path)
            ?: throw IllegalArgumentException(
                "$path must contain a PKCS#8 \"BEGIN PRIVATE KEY\" block " +
                    "(encrypted keys are not supported)",
            )
        val spec = PKCS8EncodedKeySpec(der)
        for (algorithm in listOf("RSA", "EC", "Ed25519")) {
            try {
                return KeyFactory.getInstance(algorithm).generatePrivate(spec)
            } catch (_: Exception) {
                // 次のアルゴリズムで試す
            }
        }
        throw IllegalArgumentException("unsupported private key algorithm in $path (tried RSA, EC, Ed25519)")
    }

    /** PEM ブロックを 1 つ選び、Base64 本体をデコードする。 */
    private fun decodePem(pem: String, labels: Set<String>, path: String): ByteArray? {
        for (label in labels) {
            val begin = "-----BEGIN $label-----"
            val end = "-----END $label-----"
            val start = pem.indexOf(begin)
            if (start < 0) continue
            val stop = pem.indexOf(end, start)
            require(stop > start) { "unterminated PEM block for $label in $path" }
            val body = pem.substring(start + begin.length, stop)
            return try {
                Base64.getMimeDecoder().decode(body)
            } catch (cause: IllegalArgumentException) {
                throw IllegalArgumentException("invalid base64 in PEM block for $label in $path", cause)
            }
        }
        return null
    }

    private fun requireReadable(path: String): File {
        val file = File(path)
        require(file.isFile && file.canRead()) { "TLS material is not a readable file: $path" }
        return file
    }
}
