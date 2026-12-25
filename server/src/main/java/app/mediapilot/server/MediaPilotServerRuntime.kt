package app.mediapilot.server

import io.ktor.server.application.Application
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.cio.CIO

/**
 * Owns the Ktor engine lifecycle while leaving Android Service lifecycle ownership
 * to MediaPilotWebService in this module. Route registration is supplied by the service so Android-specific dependencies
 * and stores never become dependencies of this module.
 */
class MediaPilotServerRuntime(
    private val port: Int,
    private val host: String = "0.0.0.0"
) {
    private var engine: ApplicationEngine? = null

    @Synchronized
    fun start(configure: Application.() -> Unit): MediaPilotServerRuntime {
        check(engine == null) { "MediaPilot HTTP server is already started." }
        engine = embeddedServer(
            factory = CIO,
            host = host,
            port = port,
            module = configure
        ).start(wait = false)
        return this
    }

    @Synchronized
    fun stop(gracePeriodMillis: Long = 500L, timeoutMillis: Long = 1_000L) {
        val running = engine ?: return
        try {
            running.stop(gracePeriodMillis, timeoutMillis)
        } finally {
            engine = null
        }
    }

    val isRunning: Boolean
        @Synchronized get() = engine != null
}
