package com.turnertechsolutions.headsupvr.shared

import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts and authenticates every message with AES-256-GCM.
 *
 * Wire format of one frame:  [4-byte big-endian length][12-byte nonce][ciphertext + 16-byte tag]
 *
 * If the two sides have different pairing codes, decryption fails with a
 * GeneralSecurityException and the connection is dropped.
 */
class SecureChannel(pairingCode: String) {

    private val key = SecretKeySpec(
        MessageDigest.getInstance("SHA-256")
            .digest("questnotify-v1:$pairingCode".toByteArray(Charsets.UTF_8)),
        "AES"
    )
    private val random = SecureRandom()

    fun seal(plain: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_LEN)
        random.nextBytes(nonce)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, nonce))
        return nonce + cipher.doFinal(plain)
    }

    /** Throws GeneralSecurityException if the key is wrong or the data was tampered with. */
    fun open(frame: ByteArray): ByteArray {
        if (frame.size < NONCE_LEN + TAG_BITS / 8) throw IOException("Frame too short")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, frame, 0, NONCE_LEN))
        return cipher.doFinal(frame, NONCE_LEN, frame.size - NONCE_LEN)
    }

    fun writeJson(out: DataOutputStream, json: JSONObject) {
        val sealed = seal(json.toString().toByteArray(Charsets.UTF_8))
        synchronized(out) {
            out.writeInt(sealed.size)
            out.write(sealed)
            out.flush()
        }
    }

    fun readJson(input: DataInputStream): JSONObject {
        val length = input.readInt()
        if (length <= 0 || length > MAX_FRAME) throw IOException("Bad frame length $length")
        val buffer = ByteArray(length)
        input.readFully(buffer)
        return JSONObject(String(open(buffer), Charsets.UTF_8))
    }

    companion object {
        const val NONCE_LEN = 12
        const val TAG_BITS = 128
        const val MAX_FRAME = 1 shl 20 // 1 MB
    }
}
