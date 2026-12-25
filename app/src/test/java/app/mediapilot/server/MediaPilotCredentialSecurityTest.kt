package app.mediapilot.server

import org.junit.Assert.*
import org.junit.Test

class MediaPilotCredentialSecurityTest {
    @Test fun passwordDigestVerifiesOnlyMatchingPassword() {
        val digest = MediaPilotCredentialSecurity.hashPassword("Correct Horse Battery Staple!".toCharArray())
        assertTrue(MediaPilotCredentialSecurity.verifyPassword("Correct Horse Battery Staple!".toCharArray(), digest))
        assertFalse(MediaPilotCredentialSecurity.verifyPassword("wrong password!".toCharArray(), digest))
    }

    @Test fun passwordDigestsUseIndependentSalts() {
        val first = MediaPilotCredentialSecurity.hashPassword("Correct Horse Battery Staple!".toCharArray())
        val second = MediaPilotCredentialSecurity.hashPassword("Correct Horse Battery Staple!".toCharArray())
        assertNotEquals(first.salt, second.salt)
        assertNotEquals(first.hash, second.hash)
    }

    @Test fun sessionTokensAreRandomAndOnlyFingerprintsAreStable() {
        val first = MediaPilotCredentialSecurity.newSessionToken()
        val second = MediaPilotCredentialSecurity.newSessionToken()
        assertNotEquals(first, second)
        assertEquals(64, MediaPilotCredentialSecurity.fingerprintSessionToken(first).length)
        assertNotEquals(first, MediaPilotCredentialSecurity.fingerprintSessionToken(first))
    }

    @Test fun acceptsSixCharacterPasswordsAndRejectsShorterPasswords() {
        val digest = MediaPilotCredentialSecurity.hashPassword("abcdef".toCharArray())
        assertTrue(MediaPilotCredentialSecurity.verifyPassword("abcdef".toCharArray(), digest))
        assertThrows(IllegalArgumentException::class.java) {
            MediaPilotCredentialSecurity.hashPassword("abcde".toCharArray())
        }
    }

    @Test fun rejectsUnknownDigestAlgorithms() {
        val digest = MediaPilotCredentialSecurity.hashPassword("Correct Horse Battery Staple!".toCharArray())
        assertFalse(MediaPilotCredentialSecurity.verifyPassword(
            "Correct Horse Battery Staple!".toCharArray(), digest.copy(algorithm = "plain-text")))
    }
}
