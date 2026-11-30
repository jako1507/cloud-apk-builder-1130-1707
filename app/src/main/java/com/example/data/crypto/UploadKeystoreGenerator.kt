package com.example.data.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class GeneratedUploadKeystore(
    val keystoreBytes: ByteArray,
    val fileName: String,
    val keyAlias: String,
    val certificateSha256: String,
)

/**
 * Pure Kotlin / JDK PKCS#12 Upload Keystore generator with self-signed X.509 v3 certificate.
 * Produces a valid Play-compatible upload keystore without requiring external `keytool` binary on Android.
 */
object UploadKeystoreGenerator {

    fun generatePkcs12UploadKeystore(
        keyAlias: String,
        storePassword: String,
        keyPassword: String,
        commonName: String = "Cloud APK Builder Upload Key",
        validityYears: Int = 30,
        fileName: String = "upload-key.p12",
    ): GeneratedUploadKeystore {
        val cleanAlias = keyAlias.trim()
        require(cleanAlias.isNotBlank()) { "Key Alias bo'sh bo'lmasligi kerak." }
        require(storePassword.length >= 6) { "Store paroli kamida 6 ta belgidan iborat bo'lishi kerak." }
        require(keyPassword.length >= 6) { "Key paroli kamida 6 ta belgidan iborat bo'lishi kerak." }
        require(validityYears in 1..100) { "Amal qilish muddati 1 dan 100 yilgacha bo'lishi kerak." }

        val keyPairGen = KeyPairGenerator.getInstance("RSA")
        keyPairGen.initialize(2048, SecureRandom())
        val keyPair = keyPairGen.generateKeyPair()

        val notBefore = Date(System.currentTimeMillis() - 60_000L)
        val notAfter = Date(notBefore.time + validityYears * 365L * 24L * 3600L * 1000L)

        val certDer = buildSelfSignedX509Der(
            subjectPublicKeyDer = keyPair.public.encoded,
            privateKey = keyPair.private,
            commonName = commonName.trim().ifBlank { "Cloud APK Builder Upload Key" },
            notBefore = notBefore,
            notAfter = notAfter,
        )

        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        cert.verify(keyPair.public)

        val keyStore = KeyStore.getInstance("PKCS12")
        keyStore.load(null, null)
        keyStore.setKeyEntry(cleanAlias, keyPair.private, keyPassword.toCharArray(), arrayOf(cert))

        val out = ByteArrayOutputStream()
        keyStore.store(out, storePassword.toCharArray())
        val bytes = out.toByteArray()

        // Immediately verify reload and signing round-trip
        val reloaded = KeyStore.getInstance("PKCS12")
        reloaded.load(ByteArrayInputStream(bytes), storePassword.toCharArray())
        val loadedPrivate = reloaded.getKey(cleanAlias, keyPassword.toCharArray()) as PrivateKey
        val loadedCert = reloaded.getCertificate(cleanAlias) as X509Certificate

        val testPayload = "cloud-apk-builder-upload-key-verify".toByteArray(Charsets.UTF_8)
        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(loadedPrivate)
        sig.update(testPayload)
        val signatureBytes = sig.sign()

        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(loadedCert.publicKey)
        verifier.update(testPayload)
        check(verifier.verify(signatureBytes)) { "Yaratilgan Keystore imzo tekshiruvidan o'tmadi." }

        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(loadedCert.encoded)
            .joinToString(":") { "%02X".format(it) }

        val cleanFileName = fileName.trim().ifBlank { "upload-key.p12" }
        return GeneratedUploadKeystore(
            keystoreBytes = bytes,
            fileName = cleanFileName,
            keyAlias = cleanAlias,
            certificateSha256 = fingerprint,
        )
    }

    private fun buildSelfSignedX509Der(
        subjectPublicKeyDer: ByteArray,
        privateKey: PrivateKey,
        commonName: String,
        notBefore: Date,
        notAfter: Date,
    ): ByteArray {
        val serial = BigInteger(120, SecureRandom()).abs().let {
            if (it == BigInteger.ZERO) BigInteger.ONE else it
        }

        val sha256WithRsaAlgId = derSequence(
            derOid(intArrayOf(1, 2, 840, 113549, 1, 1, 11)), // sha256WithRSAEncryption
            byteArrayOf(0x05, 0x00), // NULL
        )

        val dn = buildDistinguishedName(commonName)
        val validity = derSequence(
            derGeneralizedTime(notBefore),
            derGeneralizedTime(notAfter),
        )

        // v3 explicit tag [0]: INTEGER 2
        val versionV3 = derExplicit(0, derInteger(BigInteger.valueOf(2)))

        // BasicConstraints (2.5.29.19) critical=true, CA=false -> SEQUENCE {}
        val basicConstraintsExt = derSequence(
            derOid(intArrayOf(2, 5, 29, 19)),
            byteArrayOf(0x01, 0x01, 0xFF.toByte()), // BOOLEAN TRUE
            derOctetString(derSequence()),
        )
        // KeyUsage (2.5.29.15) critical=true, digitalSignature (bit 0) -> BIT STRING unused=7, 0x80
        val keyUsageExt = derSequence(
            derOid(intArrayOf(2, 5, 29, 15)),
            byteArrayOf(0x01, 0x01, 0xFF.toByte()), // BOOLEAN TRUE
            derOctetString(derTlv(0x03, byteArrayOf(0x07, 0x80.toByte()))),
        )
        val extensions = derExplicit(3, derSequence(basicConstraintsExt, keyUsageExt))

        val tbsCertificate = derSequence(
            versionV3,
            derInteger(serial),
            sha256WithRsaAlgId,
            dn, // issuer
            validity,
            dn, // subject (self-signed)
            subjectPublicKeyDer,
            extensions,
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(privateKey)
        signer.update(tbsCertificate)
        val sigBytes = signer.sign()

        val sigBitString = derTlv(0x03, byteArrayOf(0x00) + sigBytes)

        return derSequence(
            tbsCertificate,
            sha256WithRsaAlgId,
            sigBitString,
        )
    }

    private fun buildDistinguishedName(commonName: String): ByteArray {
        val cnAttr = derSet(
            derSequence(
                derOid(intArrayOf(2, 5, 4, 3)), // CN
                derUtf8String(commonName.take(64)),
            ),
        )
        val orgAttr = derSet(
            derSequence(
                derOid(intArrayOf(2, 5, 4, 10)), // O
                derUtf8String("Cloud APK Builder"),
            ),
        )
        return derSequence(cnAttr, orgAttr)
    }

    private fun derSequence(vararg items: ByteArray): ByteArray = derTlv(0x30, concat(*items))

    private fun derSet(vararg items: ByteArray): ByteArray = derTlv(0x31, concat(*items))

    private fun derExplicit(tagNumber: Int, inner: ByteArray): ByteArray =
        derTlv(0xA0 or (tagNumber and 0x1F), inner)

    private fun derInteger(value: BigInteger): ByteArray = derTlv(0x02, value.toByteArray())

    private fun derOctetString(value: ByteArray): ByteArray = derTlv(0x04, value)

    private fun derUtf8String(text: String): ByteArray = derTlv(0x0C, text.toByteArray(Charsets.UTF_8))

    private fun derGeneralizedTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTlv(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    private fun derOid(arcs: IntArray): ByteArray {
        require(arcs.size >= 2)
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (i in 2 until arcs.size) {
            encodeBase128(out, arcs[i])
        }
        return derTlv(0x06, out.toByteArray())
    }

    private fun encodeBase128(out: ByteArrayOutputStream, value: Int) {
        if (value < 128) {
            out.write(value)
            return
        }
        val stack = IntArray(5)
        var n = value
        var len = 0
        while (n > 0) {
            stack[len++] = n and 0x7F
            n = n ushr 7
        }
        for (i in len - 1 downTo 0) {
            val b = stack[i] or if (i > 0) 0x80 else 0
            out.write(b)
        }
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 128 -> out.write(len)
            len <= 0xFF -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(0x82)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    private fun concat(vararg arrays: ByteArray): ByteArray {
        val total = arrays.sumOf { it.size }
        val res = ByteArray(total)
        var pos = 0
        for (arr in arrays) {
            System.arraycopy(arr, 0, res, pos, arr.size)
            pos += arr.size
        }
        return res
    }
}
