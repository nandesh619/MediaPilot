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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.mediapilot.logging.MediaPilotLogStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
            MaterialTheme(colorScheme = darkColorScheme(primary=Color(0xFFE87532),secondary=Color(0xFFF28B42),background=Color(0xFF101113),surface=Color(0xFF1B1C1F),onBackground=Color(0xFFF4F4F5),onSurface=Color(0xFFF4F4F5))) {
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
    var autoStart by remember { mutableStateOf(prefs.getBoolean(MediaPilotBootReceiver.AUTO_START_PREF, true)) }
    var webRunning by remember { mutableStateOf(prefs.getBoolean(MediaPilotWebService.RUNNING_PREF, false)) }
    var torrentReady by remember { mutableStateOf(MediaPilotTorrentService.engine != null) }
    var address by remember { mutableStateOf(localDashboardAddress()) }
    var accessToken by remember { mutableStateOf(prefs.getString(MediaPilotWebService.TOKEN_PREF, null).orEmpty()) }
    var revealToken by remember { mutableStateOf(false) }
    var loggingEnabled by remember { mutableStateOf(MediaPilotLogStore.isEnabled(context)) }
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

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=18.dp,vertical=22.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Surface(color=Color(0xFF30231D),shape=MaterialTheme.shapes.large){Text("MP",Modifier.padding(horizontal=13.dp,vertical=11.dp),color=Color(0xFFF28B42),fontWeight=FontWeight.Bold)}
                Column { Text("MediaPilot",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold); Text("SERVER CONTROL",style=MaterialTheme.typography.labelSmall,color=Color(0xFF9A9AA1)) }
            }
            Surface(color=if(webRunning&&torrentReady) Color(0xFF173B2B) else Color(0xFF3B2B1D),shape=MaterialTheme.shapes.large){Text(if(webRunning&&torrentReady)"● ONLINE" else "● OFFLINE",Modifier.padding(horizontal=11.dp,vertical=7.dp),color=if(webRunning&&torrentReady) Color(0xFF78D6A0) else Color(0xFFFFB66D),style=MaterialTheme.typography.labelMedium)}
        }
        ControlPanelCard {
            Column(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Text(if(webRunning&&torrentReady)"Your server is running" else if(webRunning||torrentReady)"Starting services…" else "Your server is stopped",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
                Text("Your MediaPilot services at a glance.",color=Color(0xFFA1A1AA),style=MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    OutlinedButton(onStart,enabled=!enabled,modifier=Modifier.weight(1f)){Text("Start")}
                    OutlinedButton(onStop,enabled=enabled,modifier=Modifier.weight(1f)){Text("Stop")}
                    Button(onRestart,enabled=enabled,modifier=Modifier.weight(1f)){Text("Restart")}
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)){Text("Web dashboard");Text(if(webRunning)"Running · port 8787" else "Stopped",color=Color(0xFFA1A1AA),style=MaterialTheme.typography.bodySmall)}
                    Text(if(torrentReady)"Torrent engine ready" else "Torrent engine starting",color=if(torrentReady) Color(0xFF78D6A0) else Color(0xFFFFB66D),style=MaterialTheme.typography.labelSmall)
                }
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            MetricTile("CPU",cpuPercent?.let{String.format(Locale.US,"%.0f%%",it)}?:"—",Modifier.weight(1f))
            MetricTile("APP RAM",formatBytes(appRam),Modifier.weight(1f))
            MetricTile("DEVICE RAM",if(totalRam>0)formatBytes(totalRam-availableRam) else "—",Modifier.weight(1f))
        }
        ControlPanelCard {
            Column(verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Text("Dashboard address",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                Text(if(webRunning)address else "Start the server to open the dashboard",color=Color(0xFFE7E7EA))
                Text("Open this address from a device on the same network.",color=Color(0xFF9A9AA1),style=MaterialTheme.typography.bodySmall)
                val ipAddress=address.removePrefix("http://").substringBefore(":")
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
                    OutlinedButton(onClick={val cb=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;cb.setPrimaryClip(ClipData.newPlainText("MediaPilot IP address",ipAddress));Toast.makeText(context,"IP address copied",Toast.LENGTH_SHORT).show()},enabled=ipAddress!="Device IP unavailable",modifier=Modifier.weight(1f)){Text("Copy IP")}
                    OutlinedButton(onClick={val send=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT,"MediaPilot server IP").putExtra(Intent.EXTRA_TEXT,"MediaPilot server IP: $ipAddress\nDashboard: $address");context.startActivity(Intent.createChooser(send,"Share server IP"))},enabled=ipAddress!="Device IP unavailable",modifier=Modifier.weight(1f)){Text("Share IP")}
                    OutlinedButton(onClick={val cb=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;cb.setPrimaryClip(ClipData.newPlainText("MediaPilot dashboard URL",address));Toast.makeText(context,"Dashboard URL copied",Toast.LENGTH_SHORT).show()},enabled=webRunning,modifier=Modifier.weight(1f)){Text("Copy URL")}
                }
            }
        }
        ControlPanelCard {
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Owner / server access token",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                Text(if(revealToken)accessToken.ifBlank{"Token will be created when server starts"} else if(accessToken.isBlank())"Token will be created when server starts" else "••••••••••••••••••••••••")
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                    OutlinedButton(onClick={revealToken=!revealToken},enabled=accessToken.isNotBlank(),modifier=Modifier.weight(1f)){Text(if(revealToken)"Hide" else "Reveal")}
                    OutlinedButton(onClick={if(accessToken.isNotBlank()){val cb=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager;cb.setPrimaryClip(ClipData.newPlainText("MediaPilot server token",accessToken));Toast.makeText(context,"Access token copied",Toast.LENGTH_SHORT).show()}},enabled=accessToken.isNotBlank(),modifier=Modifier.weight(1f)){Text("Copy")}
                    OutlinedButton(onClick={if(accessToken.isNotBlank()){val send=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT,"MediaPilot server access").putExtra(Intent.EXTRA_TEXT,"MediaPilot dashboard: $address\nAccess token: $accessToken");context.startActivity(Intent.createChooser(send,"Share server access"))}},enabled=accessToken.isNotBlank(),modifier=Modifier.weight(1f)){Text("Share")}
                }
                Text("Treat this token like a password. Anyone with it can access your server.",color=Color(0xFF9A9AA1),style=MaterialTheme.typography.bodySmall)
            }
        }
        ControlPanelCard {
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("Network activity",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                Text("Received  "+formatBytes(rxRate)+"/s  ·  Total "+formatBytes(rxBytes),color=Color(0xFFD4D4D8),style=MaterialTheme.typography.bodySmall)
                Text("Sent  "+formatBytes(txRate)+"/s  ·  Total "+formatBytes(txBytes),color=Color(0xFFD4D4D8),style=MaterialTheme.typography.bodySmall)
            }
        }
        ControlPanelCard {
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("Server persistence",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Start server after reboot")
                        Text(if (autoStart) "Enabled · services restore after device restart and app update" else "Disabled · start the server manually", color=Color(0xFFA1A1AA), style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked=autoStart,onCheckedChange={ value ->
                        autoStart=value
                        prefs.edit().putBoolean(MediaPilotBootReceiver.AUTO_START_PREF,value).apply()
                        MediaPilotLogStore(context).record("INFO","BOOT","Automatic server startup ${if(value) "enabled" else "disabled"}")
                    })
                }
                Text("Android battery settings",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                Text("Set MediaPilot to Unrestricted / allow background activity in your device settings. Realme may also have an Auto-launch control.",color=Color(0xFFA1A1AA),style=MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick={
                    runCatching {
                        context.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure {
                        Toast.makeText(context,"Could not open battery settings",Toast.LENGTH_SHORT).show()
                    }
                },modifier=Modifier.fillMaxWidth()) { Text("Open battery optimization settings") }
                androidx.compose.material3.HorizontalDivider(color=Color(0xFF343438))
                RootBackgroundProtectionPanel()
                androidx.compose.material3.HorizontalDivider(color=Color(0xFF343438))
                Text("Settings & diagnostics",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Headless Mode logging")
                        Text(if (loggingEnabled) "Diagnostic logging is enabled" else "Routine diagnostic logging is paused", color=Color(0xFFA1A1AA), style=MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = loggingEnabled, onCheckedChange = { enabled ->
                        if (enabled) {
                            MediaPilotLogStore.setEnabled(context, true)
                            MediaPilotLogStore(context).record("INFO", "LOGGING", "Headless Mode logging enabled")
                        } else {
                            MediaPilotLogStore(context).record("INFO", "LOGGING", "Headless Mode logging disabled")
                            MediaPilotLogStore.setEnabled(context, false)
                        }
                        loggingEnabled = enabled
                    })
                }
                TmdbApiSettings()
                androidx.compose.material3.HorizontalDivider(color=Color(0xFF343438))
                LibraryStorageSettings()
                androidx.compose.material3.HorizontalDivider(color=Color(0xFF343438))
                RootAccessPanel()
            }
        }
        Text("Use the web dashboard for discovery, library, users and administration.",color=Color(0xFF9A9AA1),style=MaterialTheme.typography.bodySmall)
        Text("v"+BuildConfig.VERSION_NAME+" · build "+BuildConfig.BUILD_NUMBER,color=Color(0xFF77777F),style=MaterialTheme.typography.labelSmall)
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


@androidx.compose.runtime.Composable
private fun ControlPanelCard(content: @androidx.compose.runtime.Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=Color(0xFF1B1C1F)),shape=MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){content()}
    }
}

@androidx.compose.runtime.Composable
private fun MetricTile(label:String,value:String,modifier:Modifier=Modifier) {
    Card(modifier,colors=CardDefaults.cardColors(containerColor=Color(0xFF202124)),shape=MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(11.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(label,style=MaterialTheme.typography.labelSmall,color=Color(0xFFA1A1AA))
            Text(value,style=MaterialTheme.typography.titleMedium,color=Color(0xFFF4F4F5),fontWeight=FontWeight.Bold)
        }
    }
}


@androidx.compose.runtime.Composable
private fun RootBackgroundProtectionPanel() {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("Optional. Requires Magisk root approval.") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Root background protection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text("Optionally whitelist MediaPilot from Doze and relax Android background app-ops. This is app-specific and reversible; it does not make Android force-stop impossible.", color = Color(0xFFA1A1AA), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                busy = true
                scope.launch {
                    result = withContext(Dispatchers.IO) {
                        runMediaPilotRootCommands(
                            listOf(
                                "cmd deviceidle whitelist +app.mediapilot",
                                "cmd appops set app.mediapilot RUN_IN_BACKGROUND allow",
                                "cmd appops set app.mediapilot RUN_ANY_IN_BACKGROUND allow"
                            )
                        )
                    }
                    busy = false
                }
            }, enabled = !busy, modifier = Modifier.weight(1f)) { Text(if (busy) "Applying…" else "Apply root protection") }
            OutlinedButton(onClick = {
                busy = true
                scope.launch {
                    result = withContext(Dispatchers.IO) {
                        runMediaPilotRootCommands(
                            listOf(
                                "cmd deviceidle whitelist -app.mediapilot",
                                "cmd appops set app.mediapilot RUN_IN_BACKGROUND default",
                                "cmd appops set app.mediapilot RUN_ANY_IN_BACKGROUND default"
                            )
                        )
                    }
                    busy = false
                }
            }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Revert") }
        }
        Text(result, color = Color(0xFFD4D4D8), style = MaterialTheme.typography.bodySmall)
    }
}

private fun runMediaPilotRootCommands(commands: List<String>): String {
    val output = StringBuilder()
    for (command in commands) {
        try {
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().use { it.readText() }.trim()
            val exit = process.waitFor()
            output.append(if (exit == 0) "✓ " else "✕ ")
                .append(command).append(" (exit ").append(exit).append(")")
            if (text.isNotBlank()) output.append("\\n").append(text)
            output.append("\\n")
        } catch (error: Exception) {
            output.append("✕ ").append(command).append(": ")
                .append(error.message ?: "root command failed").append("\\n")
        }
    }
    return output.toString().trim().ifBlank { "No root command output." }
}
