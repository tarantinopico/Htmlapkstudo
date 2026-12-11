package com.example.builder

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import com.android.apksig.KeyConfig
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date

/**
 * Pure-JVM / Android-compatible APK signing and verification engine using
 * BouncyCastle X.509 certificate generation, PKCS12 keystores, and Google's apksig.
 */
object ApkSigningManager {

    enum class KeyAlgorithm { RSA_2048, ECDSA_P256 }

    data class GeneratedPkcs12(
        val pkcs12Bytes: ByteArray,
        val alias: String,
        val sha256Fingerprint: String,
        val subjectDn: String,
        val expiresAtEpochMs: Long
    )

    data class VerificationOutcome(
        val verified: Boolean,
        val v1Verified: Boolean,
        val v2Verified: Boolean,
        val v3Verified: Boolean,
        val signerSha256: String?,
        val errors: List<String>,
        val warnings: List<String>
    )

    fun generateSelfSignedPkcs12(
        commonName: String,
        organization: String,
        alias: String,
        storePassword: CharArray,
        algorithm: KeyAlgorithm = KeyAlgorithm.RSA_2048,
        validityDays: Long = 365L * 30L
    ): GeneratedPkcs12 {
        val random = SecureRandom()
        val keyPair = when (algorithm) {
            KeyAlgorithm.RSA_2048 -> {
                KeyPairGenerator.getInstance("RSA").apply {
                    initialize(2048, random)
                }.generateKeyPair()
            }
            KeyAlgorithm.ECDSA_P256 -> {
                KeyPairGenerator.getInstance("EC").apply {
                    initialize(ECGenParameterSpec("secp256r1"), random)
                }.generateKeyPair()
            }
        }

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 60_000L)
        val notAfter = Date(now + validityDays * 86_400_000L)
        val safeCn = commonName.replace(",", " ").ifBlank { "HTML APK Studio" }
        val safeOrg = organization.replace(",", " ").ifBlank { "HTML APK Studio" }
        val subject = X500Name("CN=$safeCn, O=$safeOrg")
        val serial = BigInteger(63, random).abs().max(BigInteger.ONE)

        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            keyPair.public
        )
        val sigAlg = when (algorithm) {
            KeyAlgorithm.RSA_2048 -> "SHA256withRSA"
            KeyAlgorithm.ECDSA_P256 -> "SHA256withECDSA"
        }
        val signer = JcaContentSignerBuilder(sigAlg).build(keyPair.private)
        val certHolder = certBuilder.build(signer)
        val cert: X509Certificate = JcaX509CertificateConverter().getCertificate(certHolder)

        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, storePassword)
        ks.setKeyEntry(alias, keyPair.private, storePassword, arrayOf(cert))
        val out = ByteArrayOutputStream()
        ks.store(out, storePassword)

        return GeneratedPkcs12(
            pkcs12Bytes = out.toByteArray(),
            alias = alias,
            sha256Fingerprint = sha256Hex(cert.encoded),
            subjectDn = cert.subjectX500Principal.name,
            expiresAtEpochMs = notAfter.time
        )
    }

    fun signApk(
        alignedUnsignedApk: File,
        signedApk: File,
        pkcs12Bytes: ByteArray,
        alias: String,
        password: CharArray,
        minSdkVersion: Int = 30
    ) {
        val ks = KeyStore.getInstance("PKCS12")
        ByteArrayInputStream(pkcs12Bytes).use { ks.load(it, password) }
        val privateKey = ks.getKey(alias, password) as? PrivateKey
            ?: error("Key alias '$alias' not found in PKCS12 keystore")
        val chain = ks.getCertificateChain(alias)
            ?.filterIsInstance<X509Certificate>()
            ?.takeIf { it.isNotEmpty() }
            ?: error("Certificate chain missing for alias '$alias'")

        val signerConfig = ApkSigner.SignerConfig.Builder(alias, KeyConfig.Jca(privateKey), chain).build()
        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(alignedUnsignedApk)
            .setOutputApk(signedApk)
            .setMinSdkVersion(minSdkVersion)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .build()
            .sign()
    }

    fun verifyApk(apkFile: File, minSdkVersion: Int = 30): VerificationOutcome {
        val result = ApkVerifier.Builder(apkFile)
            .setMinCheckedPlatformVersion(minSdkVersion)
            .build()
            .verify()
        val signerCert = result.signerCertificates.firstOrNull()
        return VerificationOutcome(
            verified = result.isVerified && (result.isVerifiedUsingV2Scheme || result.isVerifiedUsingV3Scheme),
            v1Verified = result.isVerifiedUsingV1Scheme,
            v2Verified = result.isVerifiedUsingV2Scheme,
            v3Verified = result.isVerifiedUsingV3Scheme,
            signerSha256 = signerCert?.let { sha256Hex(it.encoded) },
            errors = result.allErrors.map { it.toString() },
            warnings = result.warnings.map { it.toString() }
        )
    }

    fun inspectPkcs12(pkcs12Bytes: ByteArray, password: CharArray): GeneratedPkcs12 {
        val ks = KeyStore.getInstance("PKCS12")
        ByteArrayInputStream(pkcs12Bytes).use { ks.load(it, password) }
        val alias = ks.aliases().toList().firstOrNull { ks.isKeyEntry(it) }
            ?: error("Keystore neobsahuje žádný soukromý klíč.")
        val cert = ks.getCertificate(alias) as? X509Certificate
            ?: error("Chybí X.509 certifikát pro alias $alias.")
        return GeneratedPkcs12(
            pkcs12Bytes = pkcs12Bytes,
            alias = alias,
            sha256Fingerprint = sha256Hex(cert.encoded),
            subjectDn = cert.subjectX500Principal.name,
            expiresAtEpochMs = cert.notAfter.time
        )
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
