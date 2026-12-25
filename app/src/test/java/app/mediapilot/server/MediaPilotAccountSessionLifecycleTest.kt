package app.mediapilot.server

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MediaPilotAccountSessionLifecycleTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun newStore(): MediaPilotAccountStore {
        context.deleteDatabase("mediapilot_accounts.db")
        return MediaPilotAccountStore(context)
    }

    @Test fun createdSessionResolvesForEnabledAccount() {
        val store = newStore()
        try {
            val account = store.createAccount(
                "alice", "Alice", MediaPilotRole.NORMAL_USER, "test-password".toCharArray()
            )
            val (_, token) = store.createSession(account.id)
            assertEquals(account.id, store.resolveSession(token)?.account?.id)
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_accounts.db")
        }
    }

    @Test fun disablingAccountRevokesExistingSessions() {
        val store = newStore()
        try {
            val account = store.createAccount(
                "bob", "Bob", MediaPilotRole.NORMAL_USER, "test-password".toCharArray()
            )
            val (_, token) = store.createSession(account.id)
            assertTrue(store.updateAccountAccess(account.id, enabled = false, nsfwAllowed = false))
            assertNull(store.resolveSession(token))
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_accounts.db")
        }
    }

    @Test fun deletingAccountRemovesItsSessions() {
        val store = newStore()
        try {
            val account = store.createAccount(
                "carol", "Carol", MediaPilotRole.NORMAL_USER, "test-password".toCharArray()
            )
            val (_, token) = store.createSession(account.id)
            assertTrue(store.deleteUserAccount(account.id))
            assertNull(store.resolveSession(token))
            assertNull(store.getAccount(account.id))
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_accounts.db")
        }
    }

    @Test fun rotatingSessionAtomicallyRevokesOldTokenAndIssuesUsableReplacement() {
        val store = newStore()
        try {
            val account = store.createAccount(
                "diana", "Diana", MediaPilotRole.NORMAL_USER, "test-password".toCharArray()
            )
            val (_, originalToken) = store.createSession(account.id)

            val rotated = store.rotateSession(originalToken)
            assertNotNull(rotated)
            val (replacementSession, replacementToken) = rotated!!

            assertEquals(account.id, replacementSession.account.id)
            assertNull(store.resolveSession(originalToken))
            assertEquals(account.id, store.resolveSession(replacementToken)?.account?.id)
            assertNull(store.rotateSession(originalToken))
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_accounts.db")
        }
    }

    @Test fun rotatingExpiredOrRevokedSessionFailsWithoutIssuingToken() {
        val store = newStore()
        try {
            val account = store.createAccount(
                "elena", "Elena", MediaPilotRole.NORMAL_USER, "test-password".toCharArray()
            )
            val (_, expiredToken) = store.createSession(account.id, lifetimeMillis = 60_000L)
            assertNull(store.rotateSession(expiredToken, now = System.currentTimeMillis() + 60_001L))

            val (_, revokedToken) = store.createSession(account.id)
            assertTrue(store.revokeSession(revokedToken))
            assertNull(store.rotateSession(revokedToken))
        } finally {
            store.close()
            context.deleteDatabase("mediapilot_accounts.db")
        }
    }
}
