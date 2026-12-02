package com.turnertechsolutions.headsupvr.shared

import java.security.SecureRandom

/**
 * The pairing code is a random 16-character secret (80 bits) shown on the Quest and typed
 * once into the phone. Both sides derive the same AES key from it, so nothing readable
 * ever crosses your Wi-Fi.
 *
 * The alphabet leaves out look-alike characters (0/O, 1/I) so the code is easy to read in VR.
 */
object Pairing {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val CODE_LENGTH = 16

    fun newCode(): String {
        val random = SecureRandom()
        return buildString {
            repeat(CODE_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        }
    }

    /** Uppercases and strips spaces/dashes. Returns null if the result isn't a valid code. */
    fun normalize(input: String): String? {
        val cleaned = input.uppercase().filter { it.isLetterOrDigit() }
        if (cleaned.length != CODE_LENGTH) return null
        if (cleaned.any { it !in ALPHABET }) return null
        return cleaned
    }

    /** "ABCDEFGHJKLMNPQR" -> "ABCD-EFGH-JKLM-NPQR" */
    fun pretty(code: String): String = code.chunked(4).joinToString("-")
}
