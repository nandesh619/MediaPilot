package app.mediapilot

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Local password verifier. Only a random salt and PBKDF2 hash are persisted. */
object NsfwPassword {
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256

    fun createSalt(): String {
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun hash(password: String, salt: String): String {
        require(password.isNotBlank()) { "Password cannot be empty." }
        val spec = PBEKeySpec(password.toCharArray(), Base64.decode(salt, Base64.NO_WRAP), ITERATIONS, KEY_BITS)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } finally {
            spec.clearPassword()
        }
    }

    fun verify(password: String, salt: String, expectedHash: String): Boolean {
        if (password.isEmpty() || salt.isEmpty() || expectedHash.isEmpty()) return false
        return try {
            MessageDigest.isEqual(
                Base64.decode(hash(password, salt), Base64.NO_WRAP),
                Base64.decode(expectedHash, Base64.NO_WRAP)
            )
        } catch (_: Exception) { false }
    }
}
