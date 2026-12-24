package com.minavigate.miwear

// Ported from BandNotes (MIT, github.com/iamtrungtran/BandNotes, MiWearCrypto.swift).
// Protocol parameters cross-checked against Gadgetbridge's description of the Xiaomi auth flow.

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class SessionKeys(
    /** Band -> phone. */
    val decKey: ByteArray,
    /** Phone -> band. */
    val encKey: ByteArray,
    val decNonce: ByteArray,
    val encNonce: ByteArray,
) {
    override fun toString() = "SessionKeys(****)"
}

/**
 * How protobuf payloads are protected after auth. Firmware lines differ; Band 9/10/11 use
 * [VELA_CTR] (AES-CTR with IV = key, counter restarting per packet). The rest are probe fallbacks.
 */
enum class CipherMode(val opcode: Int) {
    VELA_CTR(2), CCM_CTR0(2), CCM_CTR1(2), PLAIN(1);

    val encrypted get() = this != PLAIN
}

object MiWearCrypto {
    private val random = SecureRandom()

    fun randomBytes(n: Int) = ByteArray(n).also(random::nextBytes)

    /** CRC-16/ARC: reflected poly 0xA001, init 0, xorout 0. Check value for "123456789" is 0xBB3D. */
    fun crc16Arc(data: ByteArray, from: Int = 0, to: Int = data.size): Int {
        var crc = 0
        for (i in from until to) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc and 0xFFFF
    }

    /** CRC-32/IEEE (zlib). Check value for "123456789" is 0xCBF43926. */
    fun crc32(data: ByteArray): Long = java.util.zip.CRC32().apply { update(data) }.value

    fun md5(data: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(data)

    fun hmacSha256(key: ByteArray, msg: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(msg) }

    /** HKDF-SHA256 with salt = phoneNonce || watchNonce, IKM = authKey, info = "miwear-auth", L = 64. */
    fun deriveSessionKeys(authKey: ByteArray, phoneNonce: ByteArray, watchNonce: ByteArray): SessionKeys {
        val prk = hmacSha256(phoneNonce + watchNonce, authKey)
        val info = "miwear-auth".toByteArray(Charsets.US_ASCII)
        val t1 = hmacSha256(prk, info + byteArrayOf(1))
        val t2 = hmacSha256(prk, t1 + info + byteArrayOf(2))
        val okm = t1 + t2
        return SessionKeys(okm.copyOfRange(0, 16), okm.copyOfRange(16, 32), okm.copyOfRange(32, 36), okm.copyOfRange(36, 40))
    }

    private fun ecb(key: ByteArray): Cipher =
        Cipher.getInstance("AES/ECB/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }

    /** AES-128-CTR, 128-bit big-endian counter (what Java's CTR mode does), no padding. Symmetric. */
    fun aesCtr(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        if (data.isEmpty()) return data
        return Cipher.getInstance("AES/CTR/NoPadding")
            .apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }
            .doFinal(data)
    }

    /** 12-byte CCM nonce: prefix(4) || 00000000 || counter(u32 LE). */
    fun ccmNonce(prefix4: ByteArray, counter: Long): ByteArray {
        val n = ByteArray(12)
        prefix4.copyInto(n, 0, 0, minOf(4, prefix4.size))
        for (i in 0 until 4) n[8 + i] = (counter ushr (8 * i)).toByte()
        return n
    }

    private fun ctrBlock(nonce12: ByteArray, index: Int) = ByteArray(16).also { a ->
        a[0] = 0x02 // L - 1 with L = 3
        nonce12.copyInto(a, 1)
        a[13] = (index ushr 16).toByte(); a[14] = (index ushr 8).toByte(); a[15] = index.toByte()
    }

    private fun cbcMac(c: Cipher, nonce12: ByteArray, plaintext: ByteArray, tagLen: Int): ByteArray {
        val b0 = ByteArray(16)
        b0[0] = ((((tagLen - 2) / 2) shl 3) or 0x02).toByte() // no AAD, M', L' = 2
        nonce12.copyInto(b0, 1)
        val len = plaintext.size
        b0[13] = (len ushr 16).toByte(); b0[14] = (len ushr 8).toByte(); b0[15] = len.toByte()
        var x = c.doFinal(b0)
        var off = 0
        while (off < len) {
            val block = x.copyOf()
            for (i in 0 until minOf(16, len - off)) block[i] = (block[i].toInt() xor plaintext[off + i].toInt()).toByte()
            x = c.doFinal(block)
            off += 16
        }
        return x.copyOf(tagLen)
    }

    private fun ctrXor(c: Cipher, nonce12: ByteArray, input: ByteArray): ByteArray {
        val out = ByteArray(input.size)
        var off = 0
        var idx = 1
        while (off < input.size) {
            val s = c.doFinal(ctrBlock(nonce12, idx))
            for (i in 0 until minOf(16, input.size - off)) out[off + i] = (input[off + i].toInt() xor s[i].toInt()).toByte()
            off += 16
            idx++
        }
        return out
    }

    /** AES-128-CCM (RFC 3610), 12-byte nonce, no AAD. Output = ciphertext || encrypted tag. */
    fun ccmEncrypt(plaintext: ByteArray, key: ByteArray, prefix4: ByteArray, counter: Long, tagLen: Int = 4): ByteArray {
        val c = ecb(key)
        val nonce = ccmNonce(prefix4, counter)
        val tag = cbcMac(c, nonce, plaintext, tagLen)
        val s0 = c.doFinal(ctrBlock(nonce, 0))
        val encTag = ByteArray(tagLen) { (tag[it].toInt() xor s0[it].toInt()).toByte() }
        return ctrXor(c, nonce, plaintext) + encTag
    }

    /** Returns null when the tag does not verify (compared in constant time). */
    fun ccmDecrypt(input: ByteArray, key: ByteArray, prefix4: ByteArray, counter: Long, tagLen: Int = 4): ByteArray? {
        if (input.size < tagLen) return null
        val c = ecb(key)
        val nonce = ccmNonce(prefix4, counter)
        val ct = input.copyOfRange(0, input.size - tagLen)
        val s0 = c.doFinal(ctrBlock(nonce, 0))
        val pt = ctrXor(c, nonce, ct)
        val tag = cbcMac(c, nonce, pt, tagLen)
        var diff = 0
        for (i in 0 until tagLen) diff = diff or ((input[ct.size + i].toInt() xor s0[i].toInt()) xor tag[i].toInt())
        return if (diff and 0xFF == 0) pt else null
    }

    fun encryptPostAuth(pt: ByteArray, k: SessionKeys, mode: CipherMode, counter: Long): ByteArray = when (mode) {
        CipherMode.VELA_CTR -> aesCtr(pt, k.encKey, k.encKey)
        CipherMode.CCM_CTR0 -> ccmEncrypt(pt, k.encKey, k.encNonce, counter)
        CipherMode.CCM_CTR1 -> ccmEncrypt(pt, k.encKey, k.encNonce, counter + 1)
        CipherMode.PLAIN -> pt
    }

    fun decryptPostAuth(ct: ByteArray, k: SessionKeys, mode: CipherMode, counter: Long): ByteArray? = when (mode) {
        CipherMode.VELA_CTR -> aesCtr(ct, k.decKey, k.decKey)
        CipherMode.CCM_CTR0 -> ccmDecrypt(ct, k.decKey, k.decNonce, counter)
        CipherMode.CCM_CTR1 -> ccmDecrypt(ct, k.decKey, k.decNonce, counter + 1)
        CipherMode.PLAIN -> ct
    }
}

internal fun ByteArray.hex(max: Int = size) = take(max).joinToString("") { "%02x".format(it) }
