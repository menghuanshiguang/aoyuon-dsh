package io.aoyuon.dsh.domain

import java.security.MessageDigest

/**
 * Digest of the assistant text a draw actually rendered, so evidence ties the screen to the
 * streamed deltas instead of only to a character count.
 */
object ContentDigest {
    @JvmStatic
    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val out = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val value = byte.toInt() and 0xff
            out.append(HEX[value ushr 4]).append(HEX[value and 0x0f])
        }
        return out.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()
}
