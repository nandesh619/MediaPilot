package app.mediapilot

import android.Manifest
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.TrafficStats
import android.widget.Toast
import java.util.Locale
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
    var accessToken by remember { mutableStateOf(prefs.getString(MediaPilotWebService.TOKEN_PREF, null).orEmpty()) }
    var revealToken by remember { mutableStateOf(false) }
    var appRam by remember { mutableStateOf(0L) }
    var totalRam by remember { mutableStateOf(0L) }
    var availableRam by remember { mutableStateOf(0L) }
    var cpuPercent by remember { mutableStateOf<Double?>(null) }
    var rxBytes by remember { mutableStateOf(0L) }
    var txBytes by remember { mutableStateOf(0L) }
    var rxRate by remember { mutableStateOf(0L) }
    var txRate by remember { mutableStateOf(0L) }
    var previousRx by remember { mutableStateOf(TrafficStats.getUidRxBytes(android.os.Process.myUid()).coerceAtLeast(0L)) }
    var previousTx by remember { mutableStateOf(TrafficStats.getUidTxBytes(android.os.Process.myUid()).coerceAtLeast(0L)) }
    var previousSample by remember { mutableStateOf(System.currentTimeMillis()) }
    var previousCpu by remember { mutableStateOf<CpuSample?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            webRunning = prefs.getBoolean(MediaPilotWebService.RUNNING_PREF, false)
            torrentReady = MediaPilotTorrentService.engine != null
            address = localDashboardAddress()
            accessToken = prefs.getString(MediaPilotWebService.TOKEN_PREF, null).orEmpty()
            enabled = webRunning || torrentReady
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            totalRam = mi.totalMem
            availableRam = mi.availMem
            val rt = Runtime.getRuntime()
            appRam = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)
            cpuPercent = readCpuSample()?.let { now ->
                val old = previousCpu
                previousCpu = now
                if (old == null || now.total <= old.total) null else
                    ((1.0 - (now.idle - old.idle).toDouble() / (now.total - old.total)) * 100.0).coerceIn(0.0, 100.0)
            }
            val rx = TrafficStats.getUidRxBytes(android.os.Process.myUid()).coerceAtLeast(0L)
            val tx = TrafficStats.getUidTxBytes(android.os.Process.myUid()).coerceAtLeast(0L)
            val elapsed = (System.currentTimeMillis() - previousSample).coerceAtLeast(1L)
            rxRate = ((rx - previousRx).coerceAtLeast(0L) * 1000L) / elapsed
            txRate = ((tx - previousTx).coerceAtLeast(0L) * 1000L) / elapsed
            rxBytes = rx; txBytes = tx; previousRx = rx; previousTx = tx; previousSample = System.currentTimeMillis()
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
            Text("Owner / server access token", fontWeight = FontWeight.Medium)
            Text(if (revealToken) accessToken.ifBlank { "Token will be created when server starts" } else if (accessToken.isBlank()) "Token will be created when server starts" else "••••••••••••••••••••••••")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { revealToken = !revealToken }, enabled = accessToken.isNotBlank()) { Text(if (revealToken) "Hide" else "Reveal") }
                Button(onClick = {
                    if (accessToken.isNotBlank()) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("MediaPilot server token", accessToken))
                        Toast.makeText(context, "Access token copied", Toast.LENGTH_SHORT).show()
                    }
                }, enabled = accessToken.isNotBlank()) { Text("Copy") }
                Button(onClick = {
                    if (accessToken.isNotBlank()) {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "MediaPilot server access")
                            .putExtra(Intent.EXTRA_TEXT, "MediaPilot dashboard: " + address + "\nAccess token: " + accessToken)
                        context.startActivity(Intent.createChooser(send, "Share server access"))
                    }
                }, enabled = accessToken.isNotBlank()) { Text("Share") }
            }
            Text("Treat this token like a password. Anyone with it can access your server.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        RootAccessPanel()

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Server usage", fontWeight = FontWeight.Medium)
            Text("App RAM: " + formatBytes(appRam))
            Text("Device RAM: " + formatBytes(totalRam - availableRam) + " used / " + formatBytes(totalRam) + " total")
            Text("CPU: " + (cpuPercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "Measuring…"))
            Text("Network received: " + formatBytes(rxBytes) + " · " + formatBytes(rxRate) + "/s")
            Text("Network sent: " + formatBytes(txBytes) + " · " + formatBytes(txRate) + "/s")
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Dashboard address", fontWeight = FontWeight.Medium)
            Text(
                if (webRunning) address else "Start the server to open the dashboard",
                style = MaterialTheme.typography.bodyMedium
            )
            Text("Open this address from a device on the same network.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val ipAddress = address.removePrefix("http://").substringBefore(":")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("MediaPilot IP address", ipAddress))
                    Toast.makeText(context, "IP address copied", Toast.LENGTH_SHORT).show()
                }, enabled = ipAddress != "Device IP unavailable") { Text("Copy IP") }
                Button(onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "MediaPilot server IP")
                        .putExtra(Intent.EXTRA_TEXT, "MediaPilot server IP: $ipAddress\nDashboard: $address")
                    context.startActivity(Intent.createChooser(send, "Share server IP"))
                }, enabled = ipAddress != "Device IP unavailable") { Text("Share IP") }
                Button(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("MediaPilot dashboard URL", address))
                    Toast.makeText(context, "Dashboard URL copied", Toast.LENGTH_SHORT).show()
                }, enabled = webRunning) { Text("Copy URL") }
            }
        }

        TmdbApiSettings()
        LibraryStorageSettings()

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


private data class CpuSample(val idle: Long, val total: Long)

private fun readCpuSample(): CpuSample? = runCatching {
    val fields = java.io.File("/proc/stat").bufferedReader().use { it.readLine() }.trim().split(Regex("\\s+"))
    if (fields.firstOrNull() != "cpu" || fields.size < 5) return null
    val values = fields.drop(1).map { it.toLong() }
    CpuSample(values[3] + values.getOrElse(4) { 0L }, values.take(8).sum())
}.getOrNull()

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = -1
    do { value /= 1024.0; index++ } while (value >= 1024.0 && index < units.lastIndex)
    return String.format(Locale.US, "%.1f %s", value, units[index])
}
