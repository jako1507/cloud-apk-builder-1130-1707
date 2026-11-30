package com.example.data.crypto

import java.math.BigInteger
import java.security.SecureRandom

/**
 * Pure-Kotlin implementation of Libsodium `crypto_box_seal` (X25519 + Blake2b-192 + XSalsa20-Poly1305)
 * required by GitHub Actions Repository Secrets API (`PUT /repos/{owner}/{repo}/actions/secrets/{name}`).
 */
object GitHubSecretCrypto {

    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val A24 = BigInteger.valueOf(121665)
    private val CURVE25519_BASE_POINT = ByteArray(32).apply { this[0] = 9 }
    private val SIGMA = "expand 32-byte k".encodeToByteArray()

    fun sealForGitHubSecret(
        recipientPublicKey: ByteArray,
        secretPlaintext: ByteArray,
        ephemeralSecretSeed: ByteArray? = null,
    ): ByteArray {
        require(recipientPublicKey.size == 32) { "GitHub public key must be 32 bytes" }

        val ephemeralSk = if (ephemeralSecretSeed != null) {
            require(ephemeralSecretSeed.size == 32) { "Ephemeral secret key must be 32 bytes" }
            ephemeralSecretSeed.copyOf()
        } else {
            ByteArray(32).also { SecureRandom().nextBytes(it) }
        }
        val ephemeralPk = x25519ScalarMultBase(ephemeralSk)
        val nonce = blake2b192(ephemeralPk + recipientPublicKey)
        val sharedSecret = x25519ScalarMult(ephemeralSk, recipientPublicKey)
        val boxKey = hsalsa20(ByteArray(16), sharedSecret)
        val sealedBox = cryptoSecretBox(secretPlaintext, nonce, boxKey)

        ephemeralSk.fill(0)
        sharedSecret.fill(0)
        boxKey.fill(0)

        return ephemeralPk + sealedBox
    }

    internal fun x25519ScalarMultBase(scalar: ByteArray): ByteArray =
        x25519ScalarMult(scalar, CURVE25519_BASE_POINT)

    internal fun x25519ScalarMult(scalarInput: ByteArray, uCoordinate: ByteArray): ByteArray {
        require(scalarInput.size == 32 && uCoordinate.size == 32)
        val kBytes = scalarInput.copyOf()
        kBytes[0] = (kBytes[0].toInt() and 248).toByte()
        kBytes[31] = (kBytes[31].toInt() and 127).toByte()
        kBytes[31] = (kBytes[31].toInt() or 64).toByte()

        val uBytes = uCoordinate.copyOf()
        uBytes[31] = (uBytes[31].toInt() and 127).toByte()

        val x1 = decodeLittleEndian25519(uBytes)
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = x1
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val bit = (kBytes[t / 8].toInt() shr (t and 7)) and 1
            swap = swap xor bit
            if (swap != 0) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = bit

            val a = modP(x2.add(z2))
            val aa = modP(a.multiply(a))
            val b = modP(x2.subtract(z2))
            val bb = modP(b.multiply(b))
            val e = modP(aa.subtract(bb))
            val c = modP(x3.add(z3))
            val d = modP(x3.subtract(z3))
            val da = modP(d.multiply(a))
            val cb = modP(c.multiply(b))

            val daPlusCb = modP(da.add(cb))
            val daMinusCb = modP(da.subtract(cb))
            x3 = modP(daPlusCb.multiply(daPlusCb))
            z3 = modP(x1.multiply(modP(daMinusCb.multiply(daMinusCb))))
            x2 = modP(aa.multiply(bb))
            z2 = modP(e.multiply(modP(aa.add(modP(A24.multiply(e))))))
        }

        if (swap != 0) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }

        val z2Inv = z2.modPow(P.subtract(BigInteger.TWO), P)
        val result = modP(x2.multiply(z2Inv))
        return encodeLittleEndian25519(result)
    }

    private fun modP(v: BigInteger): BigInteger {
        val r = v.mod(P)
        return if (r.signum() < 0) r.add(P) else r
    }

    private fun decodeLittleEndian25519(bytes: ByteArray): BigInteger {
        val be = ByteArray(bytes.size)
        for (i in bytes.indices) {
            be[bytes.size - 1 - i] = bytes[i]
        }
        return BigInteger(1, be)
    }

    private fun encodeLittleEndian25519(value: BigInteger): ByteArray {
        val be = value.toByteArray()
        val out = ByteArray(32)
        for (i in 0 until 32) {
            val beIdx = be.size - 1 - i
            out[i] = if (beIdx >= 0) be[beIdx] else 0
        }
        return out
    }

    internal fun cryptoSecretBox(message: ByteArray, nonce24: ByteArray, key32: ByteArray): ByteArray {
        require(nonce24.size == 24 && key32.size == 32)
        val subkey = hsalsa20(nonce24.copyOfRange(0, 16), key32)
        val salsaNonce = nonce24.copyOfRange(16, 24)

        val paddedLen = 32 + message.size
        val stream = ByteArray(paddedLen)
        var offset = 0
        var counter = 0L
        while (offset < paddedLen) {
            val block = salsa20Block(subkey, salsaNonce, counter++)
            val take = minOf(64, paddedLen - offset)
            System.arraycopy(block, 0, stream, offset, take)
            offset += take
        }

        val polyKey = stream.copyOfRange(0, 32)
        val cipherText = ByteArray(message.size)
        for (i in message.indices) {
            cipherText[i] = (message[i].toInt() xor stream[32 + i].toInt()).toByte()
        }
        val tag = poly1305Mac(cipherText, polyKey)

        subkey.fill(0)
        polyKey.fill(0)
        stream.fill(0)

        return tag + cipherText
    }

    internal fun hsalsa20(nonce16: ByteArray, key32: ByteArray): ByteArray {
        val state = IntArray(16)
        state[0] = le32(SIGMA, 0)
        state[1] = le32(key32, 0)
        state[2] = le32(key32, 4)
        state[3] = le32(key32, 8)
        state[4] = le32(key32, 12)
        state[5] = le32(SIGMA, 4)
        state[6] = le32(nonce16, 0)
        state[7] = le32(nonce16, 4)
        state[8] = le32(nonce16, 8)
        state[9] = le32(nonce16, 12)
        state[10] = le32(SIGMA, 8)
        state[11] = le32(key32, 16)
        state[12] = le32(key32, 20)
        state[13] = le32(key32, 24)
        state[14] = le32(key32, 28)
        state[15] = le32(SIGMA, 12)

        salsa20Rounds(state)

        val out = ByteArray(32)
        storeLe32(out, 0, state[0])
        storeLe32(out, 4, state[5])
        storeLe32(out, 8, state[10])
        storeLe32(out, 12, state[15])
        storeLe32(out, 16, state[6])
        storeLe32(out, 20, state[7])
        storeLe32(out, 24, state[8])
        storeLe32(out, 28, state[9])
        return out
    }

    private fun salsa20Block(key32: ByteArray, nonce8: ByteArray, counter: Long): ByteArray {
        val init = IntArray(16)
        init[0] = le32(SIGMA, 0)
        init[1] = le32(key32, 0)
        init[2] = le32(key32, 4)
        init[3] = le32(key32, 8)
        init[4] = le32(key32, 12)
        init[5] = le32(SIGMA, 4)
        init[6] = le32(nonce8, 0)
        init[7] = le32(nonce8, 4)
        init[8] = counter.toInt()
        init[9] = (counter ushr 32).toInt()
        init[10] = le32(SIGMA, 8)
        init[11] = le32(key32, 16)
        init[12] = le32(key32, 20)
        init[13] = le32(key32, 24)
        init[14] = le32(key32, 28)
        init[15] = le32(SIGMA, 12)

        val x = init.copyOf()
        salsa20Rounds(x)
        val out = ByteArray(64)
        for (i in 0 until 16) {
            storeLe32(out, i * 4, x[i] + init[i])
        }
        return out
    }

    private fun salsa20Rounds(x: IntArray) {
        repeat(10) {
            x[4] = x[4] xor rotl32(x[0] + x[12], 7)
            x[8] = x[8] xor rotl32(x[4] + x[0], 9)
            x[12] = x[12] xor rotl32(x[8] + x[4], 13)
            x[0] = x[0] xor rotl32(x[12] + x[8], 18)

            x[9] = x[9] xor rotl32(x[5] + x[1], 7)
            x[13] = x[13] xor rotl32(x[9] + x[5], 9)
            x[1] = x[1] xor rotl32(x[13] + x[9], 13)
            x[5] = x[5] xor rotl32(x[1] + x[13], 18)

            x[14] = x[14] xor rotl32(x[10] + x[6], 7)
            x[2] = x[2] xor rotl32(x[14] + x[10], 9)
            x[6] = x[6] xor rotl32(x[2] + x[14], 13)
            x[10] = x[10] xor rotl32(x[6] + x[2], 18)

            x[3] = x[3] xor rotl32(x[15] + x[11], 7)
            x[7] = x[7] xor rotl32(x[3] + x[15], 9)
            x[11] = x[11] xor rotl32(x[7] + x[3], 13)
            x[15] = x[15] xor rotl32(x[11] + x[7], 18)

            x[1] = x[1] xor rotl32(x[0] + x[3], 7)
            x[2] = x[2] xor rotl32(x[1] + x[0], 9)
            x[3] = x[3] xor rotl32(x[2] + x[1], 13)
            x[0] = x[0] xor rotl32(x[3] + x[2], 18)

            x[6] = x[6] xor rotl32(x[5] + x[4], 7)
            x[7] = x[7] xor rotl32(x[6] + x[5], 9)
            x[4] = x[4] xor rotl32(x[7] + x[6], 13)
            x[5] = x[5] xor rotl32(x[4] + x[7], 18)

            x[11] = x[11] xor rotl32(x[10] + x[9], 7)
            x[8] = x[8] xor rotl32(x[11] + x[10], 9)
            x[9] = x[9] xor rotl32(x[8] + x[11], 13)
            x[10] = x[10] xor rotl32(x[9] + x[8], 18)

            x[12] = x[12] xor rotl32(x[15] + x[14], 7)
            x[13] = x[13] xor rotl32(x[12] + x[15], 9)
            x[14] = x[14] xor rotl32(x[13] + x[12], 13)
            x[15] = x[15] xor rotl32(x[14] + x[13], 18)
        }
    }

    internal fun poly1305Mac(message: ByteArray, key32: ByteArray): ByteArray {
        val rBytes = key32.copyOfRange(0, 16)
        rBytes[3] = (rBytes[3].toInt() and 15).toByte()
        rBytes[7] = (rBytes[7].toInt() and 15).toByte()
        rBytes[11] = (rBytes[11].toInt() and 15).toByte()
        rBytes[15] = (rBytes[15].toInt() and 15).toByte()
        rBytes[4] = (rBytes[4].toInt() and 252).toByte()
        rBytes[8] = (rBytes[8].toInt() and 252).toByte()
        rBytes[12] = (rBytes[12].toInt() and 252).toByte()

        val r = decodeLittleEndianUnsigned(rBytes)
        val s = decodeLittleEndianUnsigned(key32.copyOfRange(16, 32))
        val prime = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5))

        var acc = BigInteger.ZERO
        var offset = 0
        while (offset < message.size) {
            val blockLen = minOf(16, message.size - offset)
            val block = ByteArray(blockLen + 1)
            System.arraycopy(message, offset, block, 0, blockLen)
            block[blockLen] = 1
            val n = decodeLittleEndianUnsigned(block)
            acc = acc.add(n).multiply(r).mod(prime)
            offset += blockLen
        }
        val tagVal = acc.add(s)
        val out = ByteArray(16)
        val be = tagVal.toByteArray()
        for (i in 0 until 16) {
            val beIdx = be.size - 1 - i
            out[i] = if (beIdx >= 0) be[beIdx] else 0
        }
        return out
    }

    private fun decodeLittleEndianUnsigned(bytes: ByteArray): BigInteger {
        val be = ByteArray(bytes.size)
        for (i in bytes.indices) {
            be[bytes.size - 1 - i] = bytes[i]
        }
        return BigInteger(1, be)
    }

    private val BLAKE2B_IV = longArrayOf(
        0x6a09e667f3bcc908L, -0x4498517a7b3558c5L, 0x3c6ef372fe94f82bL, -0x5ab00ac5a0e2c90fL,
        0x510e527fade682d1L, -0x64fa9773d4c193e1L, 0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L,
    )

    private val BLAKE2B_SIGMA = arrayOf(
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15),
        intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3),
        intArrayOf(11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4),
        intArrayOf(7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8),
        intArrayOf(9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13),
        intArrayOf(2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9),
        intArrayOf(12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11),
        intArrayOf(13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10),
        intArrayOf(6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5),
        intArrayOf(10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0),
        intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15),
        intArrayOf(14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3),
    )

    internal fun blake2b192(input: ByteArray): ByteArray = blake2b(input, outLen = 24)

    internal fun blake2b(input: ByteArray, outLen: Int): ByteArray {
        val h = BLAKE2B_IV.copyOf()
        h[0] = h[0] xor (0x01010000L or outLen.toLong())

        var pos = 0
        var t0 = 0L
        if (input.isEmpty()) {
            blake2bCompress(h, ByteArray(128), 0L, isLast = true)
        } else {
            while (pos < input.size) {
                val remaining = input.size - pos
                val take = minOf(128, remaining)
                val isLast = (pos + take) >= input.size
                val block = ByteArray(128)
                System.arraycopy(input, pos, block, 0, take)
                t0 += take.toLong()
                blake2bCompress(h, block, t0, isLast)
                pos += take
            }
        }

        val out = ByteArray(outLen)
        for (i in 0 until outLen) {
            out[i] = ((h[i / 8] ushr (8 * (i % 8))) and 0xFFL).toByte()
        }
        return out
    }

    private fun blake2bCompress(h: LongArray, block: ByteArray, t0: Long, isLast: Boolean) {
        val m = LongArray(16) { idx -> le64(block, idx * 8) }
        val v = LongArray(16)
        for (i in 0 until 8) {
            v[i] = h[i]
            v[i + 8] = BLAKE2B_IV[i]
        }
        v[12] = v[12] xor t0
        if (isLast) {
            v[14] = v[14].inv()
        }

        for (r in 0 until 12) {
            val s = BLAKE2B_SIGMA[r]
            blakeG(v, 0, 4, 8, 12, m[s[0]], m[s[1]])
            blakeG(v, 1, 5, 9, 13, m[s[2]], m[s[3]])
            blakeG(v, 2, 6, 10, 14, m[s[4]], m[s[5]])
            blakeG(v, 3, 7, 11, 15, m[s[6]], m[s[7]])
            blakeG(v, 0, 5, 10, 15, m[s[8]], m[s[9]])
            blakeG(v, 1, 6, 11, 12, m[s[10]], m[s[11]])
            blakeG(v, 2, 7, 8, 13, m[s[12]], m[s[13]])
            blakeG(v, 3, 4, 9, 14, m[s[14]], m[s[15]])
        }

        for (i in 0 until 8) {
            h[i] = h[i] xor v[i] xor v[i + 8]
        }
    }

    private fun blakeG(v: LongArray, a: Int, b: Int, c: Int, d: Int, x: Long, y: Long) {
        v[a] = v[a] + v[b] + x
        v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 32)
        v[c] = v[c] + v[d]
        v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 24)
        v[a] = v[a] + v[b] + y
        v[d] = java.lang.Long.rotateRight(v[d] xor v[a], 16)
        v[c] = v[c] + v[d]
        v[b] = java.lang.Long.rotateRight(v[b] xor v[c], 63)
    }

    private fun rotl32(v: Int, bits: Int): Int = Integer.rotateLeft(v, bits)

    private fun le32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun storeLe32(out: ByteArray, off: Int, v: Int) {
        out[off] = (v and 0xFF).toByte()
        out[off + 1] = ((v ushr 8) and 0xFF).toByte()
        out[off + 2] = ((v ushr 16) and 0xFF).toByte()
        out[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun le64(b: ByteArray, off: Int): Long {
        var res = 0L
        for (i in 0 until 8) {
            res = res or ((b[off + i].toLong() and 0xFFL) shl (8 * i))
        }
        return res
    }
}
