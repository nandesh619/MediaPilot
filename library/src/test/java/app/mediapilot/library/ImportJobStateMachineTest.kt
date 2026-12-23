package app.mediapilot.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportJobStateMachineTest {
    @Test
    fun copyingCanAdvanceToVerification() {
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.COPYING, ImportJobState.VERIFYING))
    }

    @Test
    fun completedJobCannotBeReopened() {
        assertFalse(ImportJobStateMachine.canTransition(ImportJobState.COMPLETED, ImportJobState.RETRY_PENDING))
    }

    @Test
    fun finalizingCannotReturnToCopying() {
        assertFalse(ImportJobStateMachine.canTransition(ImportJobState.FINALIZING, ImportJobState.COPYING))
    }

    @Test
    fun interruptedCopyRequiresReview() {
        assertEquals(
            ImportJobState.NEEDS_REVIEW,
            ImportJobStateMachine.recoveryStateAfterProcessDeath(ImportJobState.COPYING)
        )
    }

    @Test
    fun interruptedFinalizationRequiresReview() {
        assertEquals(
            ImportJobState.NEEDS_REVIEW,
            ImportJobStateMachine.recoveryStateAfterProcessDeath(ImportJobState.FINALIZING)
        )
    }

    @Test
    fun reviewedJobCanCompleteAfterExternalVerification() {
        assertTrue(ImportJobStateMachine.canTransition(ImportJobState.NEEDS_REVIEW, ImportJobState.COMPLETED))
    }

    @Test
    fun queuedJobRemainsQueuedAfterRestart() {
        assertEquals(null, ImportJobStateMachine.recoveryStateAfterProcessDeath(ImportJobState.QUEUED))
    }
}
