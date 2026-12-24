package app.mediapilot.server

import java.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PBKDF2 password hashing and random bearer-token primitives. */
object MediaPilotCredentialSecurity {
    const val PASSWORD_ITERATIONS = 600_000
    const val PASSWORD_KEY_BITS = 256
    const val PASSWORD_SALT_BYTES = 16
    const val SESSION_TOKEN_BYTES = 32
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    data class PasswordDigest(val algorithm: String, val iterations: Int, val salt: String, val hash: String)

    fun hashPassword(password: CharArray): PasswordDigest {
        require(password.size >= 12) { "Password must contain at least 12 characters." }
        val salt = ByteArray(PASSWORD_SALT_BYTES).also(random::nextBytes)
        val hash = derive(password, salt, PASSWORD_ITERATIONS)
        return PasswordDigest("PBKDF2WithHmacSHA256", PASSWORD_ITERATIONS,
            encoder.encodeToString(salt), encoder.encodeToString(hash))
    }

    fun verifyPassword(password: CharArray, digest: PasswordDigest): Boolean {
        if (digest.algorithm != "PBKDF2WithHmacSHA256" || digest.iterations !in 100_000..2_000_000) return false
        return runCatching {
            val salt = decoder.decode(digest.salt)
            val expected = decoder.decode(digest.hash)
            if (salt.size != PASSWORD_SALT_BYTES || expected.size != PASSWORD_KEY_BITS / 8) return false
            MessageDigest.isEqual(expected, derive(password, salt, digest.iterations))
        }.getOrDefault(false)
    }

    fun newSessionToken(): String =
        encoder.encodeToString(ByteArray(SESSION_TOKEN_BYTES).also(random::nextBytes))

    fun fingerprintSessionToken(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, PASSWORD_KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
