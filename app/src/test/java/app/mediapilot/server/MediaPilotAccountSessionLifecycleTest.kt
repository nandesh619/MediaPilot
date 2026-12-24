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
}
