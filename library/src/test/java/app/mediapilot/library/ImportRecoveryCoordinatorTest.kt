package app.mediapilot.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportRecoveryCoordinatorTest {
    @Test
    fun storageUnavailableJobsCanWaitAndRetryAfterReconnect() {
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.QUEUED, ImportJobState.NEEDS_STORAGE))
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.RETRY_PENDING, ImportJobState.NEEDS_STORAGE))
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.NEEDS_STORAGE, ImportJobState.RETRY_PENDING))
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.RETRY_PENDING, ImportJobState.COPYING))
    }

    @Test
    fun interruptedImportStatesRetryThroughDigestReconciliation() {
        assertEquals(
            ImportJobState.RETRY_PENDING,
            ImportJobStateMachine.recoveryStateAfterProcessDeath(ImportJobState.COPYING)
        )
        assertEquals(
            ImportJobState.RETRY_PENDING,
            ImportJobStateMachine.recoveryStateAfterProcessDeath(ImportJobState.VERIFYING)
        )
        assertEquals(
            ImportJobState.RETRY_PENDING,
            ImportJobStateMachine.recoveryStateAfterProcessDeath(ImportJobState.FINALIZING)
        )
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.FINALIZING, ImportJobState.RETRY_PENDING))
        assertFalse(ImportJobStateMachine.canTransition(ImportJobState.NEEDS_REVIEW, ImportJobState.COPYING))
    }

    @Test
    fun onlyVerifiedFinalizationCanCompleteAnImport() {
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.COPYING, ImportJobState.VERIFYING))
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.VERIFYING, ImportJobState.FINALIZING))
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.FINALIZING, ImportJobState.COMPLETED))
        assertFalse(ImportJobStateMachine.canTransition(ImportJobState.COPYING, ImportJobState.COMPLETED))
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.NEEDS_REVIEW, ImportJobState.COMPLETED))
        assertFalse(ImportJobStateMachine.canTransition(ImportJobState.NEEDS_REVIEW, ImportJobState.COPYING))
    }

    @Test
    fun completedAndFailedJobsAreTerminal() {
        assertFalse(ImportJobStateMachine.canTransition(ImportJobState.COMPLETED, ImportJobState.RETRY_PENDING))
        assertFalse(ImportJobStateMachine.canTransition(ImportJobState.FAILED, ImportJobState.RETRY_PENDING))
    }
}
