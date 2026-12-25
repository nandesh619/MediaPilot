package app.mediapilot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Read-only, user-triggered root diagnostics. This deliberately does not expose
 * a shell or perform privileged system changes.
 */
@Composable
internal fun RootAccessPanel() {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Not checked") }
    var detail by remember { mutableStateOf("Root access is optional. Check only when you want to.") }
    var checking by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Root access", style = MaterialTheme.typography.titleMedium)
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !checking,
                onClick = {
                    checking = true
                    status = "Checking…"
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { RootAccessProbe.check() }
                        status = result.first
                        detail = result.second
                        checking = false
                    }
                }
            ) { Text(if (checking) "Checking…" else "Check root") }
        }
    }
}

private object RootAccessProbe {
    fun check(): Pair<String, String> {
        return try {
            val process = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val completed = process.waitFor(8, TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForcibly()
                return "Root check timed out" to "No system changes were made. Check Magisk's superuser request if it appeared."
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
            if (process.exitValue() != 0 || !output.contains("uid=0")) {
                "Root unavailable" to (output.ifBlank { "The su command was denied or unavailable." })
            } else {
                val magisk = runMagiskVersion()
                "Root available" to if (magisk == null) {
                    "su returned uid=0. Magisk CLI version was not available; another su provider may be installed."
                } else {
                    "su returned uid=0 · Magisk $magisk"
                }
            }
        } catch (error: Exception) {
            "Root unavailable" to (error.message ?: "Could not execute su.")
        }
    }

    private fun runMagiskVersion(): String? = try {
        val process = ProcessBuilder("su", "-c", "magisk -v").redirectErrorStream(true).start()
        if (!process.waitFor(4, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            null
        } else if (process.exitValue() == 0) {
            process.inputStream.bufferedReader().use { it.readText().trim().take(80) }.ifBlank { null }
        } else null
    } catch (_: Exception) {
        null
    }
}
