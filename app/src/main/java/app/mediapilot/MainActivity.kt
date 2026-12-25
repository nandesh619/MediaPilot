package app.mediapilot

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.mediapilot.logging.MediaPilotLogStore
import kotlinx.coroutines.delay
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Minimal Android control surface. Discovery, library, account and administration
 * live in the browser dashboard; this activity only controls the headless services.
 */
class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MediaPilotLogStore(this).record("INFO", "APP", "Headless server control activity created")
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // Default behavior: both server and download services start automatically
        // whenever the user opens MediaPilot. The switch below provides manual control.
        startMediaPilotServices()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    HeadlessServerControls(
                        onStart = { startMediaPilotServices() },
                        onStop = { stopMediaPilotServices() },
                        onRestart = { restartMediaPilotServices() }
                    )
                }
            }
        }
    }

    private fun startMediaPilotServices() {
        MediaPilotLogStore(this).record("INFO", "APP", "Headless server start requested")
        ContextCompat.startForegroundService(this, Intent(this, MediaPilotTorrentService::class.java))
        ContextCompat.startForegroundService(this, Intent(this, MediaPilotWebService::class.java))
    }

    private fun stopMediaPilotServices() {
        MediaPilotLogStore(this).record("INFO", "APP", "Headless server stop requested")
        startService(Intent(this, MediaPilotWebService::class.java).apply {
            action = MediaPilotWebService.ACTION_STOP
        })
        stopService(Intent(this, MediaPilotTorrentService::class.java))
    }

    private fun restartMediaPilotServices() {
        MediaPilotLogStore(this).record("INFO", "APP", "Headless server restart requested")
        stopMediaPilotServices()
        window.decorView.postDelayed({ startMediaPilotServices() }, 1_500L)
    }
}

@androidx.compose.runtime.Composable
private fun HeadlessServerControls(
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mediapilot", android.content.Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(true) }
    var webRunning by remember { mutableStateOf(prefs.getBoolean(MediaPilotWebService.RUNNING_PREF, false)) }
    var torrentReady by remember { mutableStateOf(MediaPilotTorrentService.engine != null) }
    var address by remember { mutableStateOf(localDashboardAddress()) }

    LaunchedEffect(Unit) {
        while (true) {
            webRunning = prefs.getBoolean(MediaPilotWebService.RUNNING_PREF, false)
            torrentReady = MediaPilotTorrentService.engine != null
            address = localDashboardAddress()
            enabled = webRunning || torrentReady
            delay(1_500)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("MediaPilot", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text("Headless media server", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (webRunning && torrentReady) "Server running" else if (webRunning || torrentReady) "Starting services…" else "Server stopped",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text("Web dashboard: " + if (webRunning) "Running" else "Stopped")
            Text("Torrent engine: " + if (torrentReady) "Ready" else "Starting / stopped")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Server enabled", fontWeight = FontWeight.Medium)
                Text("On by default · switch off to stop services", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(
                checked = enabled,
                onCheckedChange = { checked ->
                    enabled = checked
                    if (checked) onStart() else onStop()
                }
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Dashboard address", fontWeight = FontWeight.Medium)
            Text(
                if (webRunning) address else "Start the server to open the dashboard",
                style = MaterialTheme.typography.bodyMedium
            )
            Text("Open this address from a device on the same network.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onStart, enabled = !enabled) { Text("Start") }
            Button(onClick = onRestart, enabled = enabled) { Text("Restart") }
        }
        Spacer(modifier = Modifier.weight(1f))
        Text("MediaPilot services run in the background. Use the web dashboard for discovery, library, users and administration.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("v${BuildConfig.VERSION_NAME} · build ${BuildConfig.BUILD_NUMBER}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun localDashboardAddress(): String {
    val host = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    }.getOrNull() ?: "Device IP unavailable"
    return if (host == "Device IP unavailable") host else "http://$host:8787"
}
