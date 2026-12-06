package net.kigawa.recl.storage.fortis.remote

import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import net.kigawa.fortis.raft.transport.netty.NettyRaftTlsConfig
import net.kigawa.fortis.raft.transport.netty.NettyRaftTlsIdentity
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/**
 * テスト専用の CA。Fortis の識別子規約に従う証明書をその場で作る:
 * - サーバ: SAN `fortis://raft/<nodeId>`（クライアントが接続先を照合する）
 * - クライアント: SAN `fortis://client/<principal>`（サーバが principal を導出する）
 */
internal class FortisTestCertificates private constructor(
    val caCertificate: X509Certificate,
    private val caKey: PrivateKey,
) {
    fun serverTls(nodeId: String): NettyRaftTlsConfig =
        NettyRaftTlsConfig(identity(nodeId, "fortis://raft/$nodeId"), listOf(caCertificate))

    fun clientTls(principal: String): NettyRaftTlsConfig =
        NettyRaftTlsConfig(identity(principal, "fortis://client/$principal"), listOf(caCertificate))

    /** PEM 3 点組を書き出す（[FortisRemoteTls] が読める形式）。 */
    fun writeClientMaterial(directory: File, principal: String): Triple<File, File, File> {
        val identity = clientTls(principal).identity
        val ca = File(directory, "ca.pem")
        val cert = File(directory, "client.pem")
        val key = File(directory, "client-key.pem")
        ca.writeText(pem("CERTIFICATE", caCertificate.encoded))
        cert.writeText(identity.certificateChain.joinToString("") { pem("CERTIFICATE", it.encoded) })
        key.writeText(pem("PRIVATE KEY", identity.privateKey.encoded))
        return Triple(ca, cert, key)
    }

    private fun identity(name: String, sanUri: String): NettyRaftTlsIdentity {
        val keyPair = keyPair()
        val builder = JcaX509v3CertificateBuilder(
            X500Name(caCertificate.subjectX500Principal.name),
            serial(),
            Date.from(Instant.now().minus(1, ChronoUnit.DAYS)),
            Date.from(Instant.now().plus(1, ChronoUnit.DAYS)),
            X500Name("CN=$name"),
            keyPair.public,
        )
            .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
            .addExtension(
                Extension.extendedKeyUsage,
                false,
                ExtendedKeyUsage(arrayOf(KeyPurposeId.id_kp_serverAuth, KeyPurposeId.id_kp_clientAuth)),
            )
            .addExtension(
                Extension.subjectAlternativeName,
                false,
                GeneralNames(GeneralName(GeneralName.uniformResourceIdentifier, sanUri)),
            )
        val certificate = JcaX509CertificateConverter()
            .getCertificate(builder.build(JcaContentSignerBuilder("SHA256withRSA").build(caKey)))
        return NettyRaftTlsIdentity(listOf(certificate, caCertificate), keyPair.private)
    }

    private fun pem(label: String, der: ByteArray): String {
        val body = Base64.getEncoder().encodeToString(der).chunked(64).joinToString("\n")
        return "-----BEGIN $label-----\n$body\n-----END $label-----\n"
    }

    companion object {
        private val serial = AtomicLong(1)

        fun create(): FortisTestCertificates {
            val caKeyPair = keyPair()
            val name = X500Name("CN=Recl Fortis Test CA")
            val certificate = JcaX509CertificateConverter().getCertificate(
                JcaX509v3CertificateBuilder(
                    name,
                    serial(),
                    Date.from(Instant.now().minus(1, ChronoUnit.DAYS)),
                    Date.from(Instant.now().plus(1, ChronoUnit.DAYS)),
                    name,
                    caKeyPair.public,
                )
                    .addExtension(Extension.basicConstraints, true, BasicConstraints(true))
                    .addExtension(
                        Extension.keyUsage,
                        true,
                        KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign),
                    )
                    .build(JcaContentSignerBuilder("SHA256withRSA").build(caKeyPair.private)),
            )
            return FortisTestCertificates(certificate, caKeyPair.private)
        }

        private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("RSA").run {
            initialize(2048)
            generateKeyPair()
        }

        private fun serial(): BigInteger = BigInteger.valueOf(serial.getAndIncrement())
    }
}
