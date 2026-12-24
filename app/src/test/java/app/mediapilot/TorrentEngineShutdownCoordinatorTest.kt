package app.mediapilot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TorrentEngineShutdownCoordinatorTest {
    @Test
    fun replacementWaitsUntilPreviousShutdownThreadCompletes() {
        val coordinator = TorrentEngineShutdownCoordinator()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val shutdown = Thread {
            entered.countDown()
            release.await()
        }

        assertTrue(coordinator.registerShutdown(shutdown))
        shutdown.start()
        assertTrue(entered.await(1, TimeUnit.SECONDS))

        assertFalse(coordinator.awaitPreviousShutdown(10))
        assertFalse(coordinator.registerShutdown(Thread {}))

        release.countDown()
        shutdown.join(1_000)
        coordinator.completeShutdown(shutdown)

        assertTrue(coordinator.awaitPreviousShutdown(10))
        assertTrue(coordinator.registerShutdown(Thread {}))
    }

    @Test
    fun completedShutdownCanBeClearedAndReused() {
        val coordinator = TorrentEngineShutdownCoordinator()
        val completed = Thread {}
        assertTrue(coordinator.registerShutdown(completed))
        completed.start()
        completed.join(1_000)

        assertTrue(coordinator.awaitPreviousShutdown(100))
        assertTrue(coordinator.registerShutdown(Thread {}))
    }

    @Test
    fun timedOutWaitDoesNotReleaseNativeOwnership() {
        val coordinator = TorrentEngineShutdownCoordinator()
        val release = CountDownLatch(1)
        val shutdown = Thread { release.await() }

        assertTrue(coordinator.registerShutdown(shutdown))
        shutdown.start()
        assertFalse(coordinator.awaitPreviousShutdown(1))
        assertFalse(coordinator.registerShutdown(Thread {}))

        release.countDown()
        shutdown.join(1_000)
        coordinator.completeShutdown(shutdown)
        assertTrue(coordinator.awaitPreviousShutdown(10))
    }
}
