package app.mediapilot

import android.os.Bundle
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import app.mediapilot.torrent.TorrentSnapshot
import app.mediapilot.torrent.TorrentQueueStore
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.AssistChip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import app.mediapilot.tmdb.TmdbClient
import app.mediapilot.tmdb.TmdbMediaType
import app.mediapilot.tmdb.TmdbTitle
import app.mediapilot.torrent.MediaPilotTorrentEngine
import kotlinx.coroutines.launch

private enum class MediaType { MOVIE, TV }

private val MediaPilotFont = FontFamily(Font(app.mediapilot.R.font.instrument_sans))
private val MediaPilotTypography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(fontFamily = MediaPilotFont),
        displayMedium = displayMedium.copy(fontFamily = MediaPilotFont),
        displaySmall = displaySmall.copy(fontFamily = MediaPilotFont),
        headlineLarge = headlineLarge.copy(fontFamily = MediaPilotFont),
        headlineMedium = headlineMedium.copy(fontFamily = MediaPilotFont),
        headlineSmall = headlineSmall.copy(fontFamily = MediaPilotFont),
        titleLarge = titleLarge.copy(fontFamily = MediaPilotFont),
        titleMedium = titleMedium.copy(fontFamily = MediaPilotFont),
        titleSmall = titleSmall.copy(fontFamily = MediaPilotFont),
        bodyLarge = bodyLarge.copy(fontFamily = MediaPilotFont),
        bodyMedium = bodyMedium.copy(fontFamily = MediaPilotFont),
        bodySmall = bodySmall.copy(fontFamily = MediaPilotFont),
        labelLarge = labelLarge.copy(fontFamily = MediaPilotFont),
        labelMedium = labelMedium.copy(fontFamily = MediaPilotFont),
        labelSmall = labelSmall.copy(fontFamily = MediaPilotFont)
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("mediapilot", MODE_PRIVATE)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 8788)
        }
        ContextCompat.startForegroundService(this, Intent(this, MediaPilotTorrentService::class.java))
        val webToken = prefs.getString(MediaPilotWebService.TOKEN_PREF, null)
            ?: UUID.randomUUID().toString().replace("-", "").also {
                prefs.edit().putString(MediaPilotWebService.TOKEN_PREF, it).apply()
            }
        setContent {
            MaterialTheme(
                typography = MediaPilotTypography,
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE78A4D), onPrimary = Color(0xFF171513),
                    secondary = Color(0xFFAAA59D), tertiary = Color(0xFFAAA59D),
                    background = Color(0xFF0C0C0B), surface = Color(0xFF171715),
                    surfaceVariant = Color(0xFF252420), onSurface = Color(0xFFF2F0EC),
                    onSurfaceVariant = Color(0xFFA9A59D), error = Color(0xFFE78A4D)
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MediaPilotApp(
                        initialApiKey = prefs.getString("tmdb_api_key", "") ?: "",
                        webToken = webToken,
                        initialWebRunning = prefs.getBoolean(MediaPilotWebService.RUNNING_PREF, false),
                        keepTorrentServiceIdle = prefs.getBoolean(MediaPilotTorrentService.KEEP_IDLE_SERVICE_PREF, false),
                        onKeepTorrentServiceIdleChange = { enabled ->
                            prefs.edit().putBoolean(MediaPilotTorrentService.KEEP_IDLE_SERVICE_PREF, enabled).apply()
                        },
                        onStartWeb = {
                            if (android.os.Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 8787)
                            }
                            ContextCompat.startForegroundService(this, Intent(this, MediaPilotWebService::class.java))
                        },
                        onStopWeb = {
                            startService(Intent(this, MediaPilotWebService::class.java).apply {
                                action = MediaPilotWebService.ACTION_STOP
                            })
                        },
                        onSaveApiKey = { key -> prefs.edit().putString("tmdb_api_key", key.trim()).apply() }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MediaPilotApp(
    initialApiKey: String,
    webToken: String,
    initialWebRunning: Boolean,
    keepTorrentServiceIdle: Boolean,
    onKeepTorrentServiceIdleChange: (Boolean) -> Unit,
    onStartWeb: () -> Unit,
    onStopWeb: () -> Unit,
    onSaveApiKey: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var torrentEngine by remember { mutableStateOf(MediaPilotTorrentService.engine) }
    LaunchedEffect(Unit) {
        repeat(100) {
            MediaPilotTorrentService.engine?.let {
                torrentEngine = it
                return@LaunchedEffect
            }
            delay(50)
        }
    }
    val downloadRoot = remember { java.io.File(context.filesDir, "downloads") }
    var selectedTab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var mediaType by remember { mutableStateOf(MediaType.MOVIE) }
    var apiKey by remember { mutableStateOf(initialApiKey) }
    var webRunning by remember { mutableStateOf(initialWebRunning) }
    var results by remember { mutableStateOf(emptyList<TmdbTitle>()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var searched by remember { mutableStateOf(false) }
    var selectedTitle by remember { mutableStateOf<TmdbTitle?>(null) }
    var providerLogs by remember { mutableStateOf(emptyList<String>()) }
    var torrentDiagnostics by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(torrentEngine) {
        while (true) {
            torrentDiagnostics = torrentEngine?.diagnostics().orEmpty()
            delay(2000)
        }
    }
    val scope = rememberCoroutineScope()
    val tmdbClient = remember { TmdbClient() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(title = {
                Column {
                    Text("MediaPilot", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Discover · Select · Download",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            })
        },
        bottomBar = {
            NavigationBar(containerColor = Color(0xFF171715)) {
                listOf(
                    "Discover" to Icons.Filled.Explore,
                    "Library" to Icons.Filled.VideoLibrary,
                    "Downloads" to Icons.Filled.Download,
                    "Server" to Icons.Filled.Dns,
                    "Logs" to Icons.Filled.Article,
                    "Settings" to Icons.Filled.Settings
                ).forEachIndexed { index, item ->
                    val (label, icon) = item
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(imageVector = icon, contentDescription = label) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            0 -> if (selectedTitle != null) {
                ProviderSearchScreen(
                    title = selectedTitle!!,
                    onBack = { selectedTitle = null },
                    onProviderStatusesChange = { providerLogs = it },
                    onDownload = { release ->
                        scope.launch {
                            try {
                                val engine = torrentEngine ?: error("Download service is still starting. Try again.")
                                engine.start()
                                val libraryPrefs = context.getSharedPreferences("mediapilot_library", android.content.Context.MODE_PRIVATE)
                                val libraryRows = org.json.JSONArray(libraryPrefs.getString("titles", "[]"))
                                val libraryId = "${selectedTitle!!.mediaType.name.lowercase()}-${selectedTitle!!.id}"
                                val libraryEntry = org.json.JSONObject()
                                    .put("id", libraryId)
                                    .put("title", selectedTitle!!.title)
                                    .put("type", if (selectedTitle!!.mediaType == TmdbMediaType.MOVIE) "movie" else "tv")
                                    .put("year", selectedTitle!!.year ?: "")
                                    .put("poster", selectedTitle!!.posterUrl ?: "")
                                var replaced = false
                                for (i in 0 until libraryRows.length()) {
                                    if (libraryRows.optJSONObject(i)?.optString("id") == libraryId) {
                                        libraryRows.put(i, libraryEntry)
                                        replaced = true
                                        break
                                    }
                                }
                                if (!replaced) libraryRows.put(libraryEntry)
                                libraryPrefs.edit().putString("titles", libraryRows.toString()).apply()
                                val magnet = release.magnetUri
                                    ?: error("This release only has a .torrent link; torrent-file import is not supported yet.")
                                engine.addMagnet(magnet, downloadRoot)
                                MonitorRecordStore.markManualGrab(
                                    context,
                                    selectedTitle!!.title,
                                    if (selectedTitle!!.mediaType == TmdbMediaType.MOVIE) "movie" else "tv",
                                    selectedTitle!!.year?.toIntOrNull(),
                                    release.releaseTitle
                                )
                                selectedTab = 1
                            } catch (failure: Exception) {
                                android.widget.Toast.makeText(
                                    context,
                                    failure.message ?: "Could not add download",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    modifier = Modifier.padding(innerPadding)
                )
            } else DiscoverScreen(
                query = query,
                onQueryChange = { query = it },
                mediaType = mediaType,
                onMediaTypeChange = {
                    mediaType = it
                    results = emptyList()
                    searched = false
                    error = null
                },
                results = results,
                loading = loading,
                error = error,
                searched = searched,
                onTitleSelected = { selectedTitle = it },
                onSearch = {
                    if (apiKey.isBlank()) {
                        error = "Add your TMDB API key in Settings before searching."
                    } else if (query.isBlank()) {
                        error = "Enter a movie or TV title."
                    } else {
                        loading = true
                        error = null
                        searched = true
                        scope.launch {
                            try {
                                results = tmdbClient.search(
                                    apiKey,
                                    query,
                                    if (mediaType == MediaType.MOVIE) TmdbMediaType.MOVIE else TmdbMediaType.TV
                                )
                            } catch (exception: Exception) {
                                error = exception.message ?: "TMDB search failed. Check your connection and API key."
                                results = emptyList()
                            } finally {
                                loading = false
                            }
                        }
                    }
                },
                modifier = Modifier.padding(innerPadding)
            )
            1 -> torrentEngine?.let { LibraryScreen(engine = it, modifier = Modifier.padding(innerPadding)) }
                ?: EmptyStateScreen("Library", "Starting media service…", Modifier.padding(innerPadding))
            2 -> torrentEngine?.let { DownloadsScreen(engine = it, modifier = Modifier.padding(innerPadding)) }
                ?: Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                    Text("Starting download service…")
                }
            3 -> ServerScreen(
                webToken = webToken,
                webRunning = webRunning,
                torrentEngineReady = torrentEngine != null,
                onStartWeb = { onStartWeb(); webRunning = true },
                onStopWeb = { onStopWeb(); webRunning = false },
                modifier = Modifier.padding(innerPadding)
            )
            4 -> LogsScreen(
                providerLogs = providerLogs,
                torrentDiagnostics = torrentDiagnostics,
                modifier = Modifier.padding(innerPadding)
            )
            else -> SettingsScreen(
                apiKey = apiKey,
                webToken = webToken,
                webRunning = webRunning,
                keepTorrentServiceIdle = keepTorrentServiceIdle,
                onKeepTorrentServiceIdleChange = onKeepTorrentServiceIdleChange,
                onStartWeb = { onStartWeb(); webRunning = true },
                onStopWeb = { onStopWeb(); webRunning = false },
                onApiKeyChange = { apiKey = it },
                onSaveApiKey = onSaveApiKey,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}



@Composable
private fun ServerScreen(
    webToken: String,
    webRunning: Boolean,
    torrentEngineReady: Boolean,
    onStartWeb: () -> Unit,
    onStopWeb: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = LocalClipboardManager.current
    val address = "http://" + getLanAddress() + ":" + MediaPilotWebService.PORT
    val shareText = "MediaPilot dashboard: $address\\nOwner token: $webToken"

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Server", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Headless media server controls and connection details.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("SERVER STATUS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (webRunning) "Running" else "Stopped", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text("Web dashboard · " + if (webRunning) "Online" else "Offline", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Torrent engine · " + if (torrentEngineReady) "Ready" else "Starting", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onStartWeb, enabled = !webRunning) { Text("Start server") }
                    OutlinedButton(onClick = onStopWeb, enabled = webRunning) { Text("Stop") }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("DASHBOARD ADDRESS", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(address, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium)
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(address)) }) { Text("Copy address") }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("OWNER TOKEN", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    webToken,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { clipboard.setText(AnnotatedString(webToken)) }) { Text("Copy token") }
                    Button(onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        context.startActivity(Intent.createChooser(send, "Share MediaPilot connection"))
                    }) { Text("Share") }
                }
                Text(
                    "This token stays on this device unless you choose to share it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DownloadsScreen(engine: MediaPilotTorrentEngine, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var magnet by remember { mutableStateOf("") }
    var engineStarted by remember { mutableStateOf(engine.isStarted()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Ready") }
    var torrents by remember { mutableStateOf(emptyList<TorrentSnapshot>()) }
    var sessionDown by remember { mutableStateOf("0 B/s") }
    var sessionUp by remember { mutableStateOf("0 B/s") }

    LaunchedEffect(engine) {
        try {
            engine.start()
            engineStarted = true
            status = "Queue restored"
        } catch (e: Exception) {
            status = e.message ?: "Unable to restore queue"
        }
    }
    LaunchedEffect(engineStarted) {
        while (engineStarted) {
            try {
                torrents = engine.snapshots()
                sessionDown = formatRate(engine.downloadRateBytesPerSecond())
                sessionUp = formatRate(engine.uploadRateBytesPerSecond())
                delay(1000)
            } catch (e: Exception) {
                status = e.message ?: "Unable to read torrent status"
                delay(2000)
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Spacer(Modifier.height(4.dp))
                Text("Downloads", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text("Your active transfers at a glance", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(
                            shape = androidx.compose.foundation.shape.CircleShape,
                            color = if (engineStarted) Color(0xFFE78A4D) else MaterialTheme.colorScheme.error
                        ) { Spacer(Modifier.size(9.dp)) }
                        Text(if (engineStarted) "  Engine running" else "  Engine stopped",
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${torrents.size} torrents", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("↓ Download", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(sessionDown, fontWeight = FontWeight.SemiBold)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("↑ Upload", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(sessionUp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        if (engineStarted) {
                                            engine.stop()
                                            engineStarted = false
                                            torrents = emptyList()
                                            status = "Engine stopped"
                                        } else {
                                            engine.start()
                                            engineStarted = true
                                            status = "Engine started"
                                        }
                                    } catch (e: Exception) {
                                        status = e.message ?: "Engine action failed"
                                    } finally { busy = false }
                                }
                            },
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) { Text(if (engineStarted) "Stop" else "Start") }
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("Add torrent", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = magnet, onValueChange = { magnet = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Magnet link") },
                        placeholder = { Text("magnet:?xt=urn:btih:…") }
                    )
                    Button(
                        enabled = engineStarted && !busy && magnet.trim().startsWith("magnet:?", true),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    engine.addMagnet(magnet.trim(), java.io.File(context.filesDir, "downloads"))
                                    magnet = ""
                                    status = "Torrent added"
                                    torrents = engine.snapshots()
                                } catch (e: Exception) {
                                    status = e.message ?: "Could not add torrent"
                                } finally { busy = false }
                            }
                        }
                    ) { Text(if (busy) "Working…" else "Add to queue") }
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Queue", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f))
                Text(status, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        if (torrents.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Your queue is clear", fontWeight = FontWeight.SemiBold)
                        Text("Add a magnet link to start a download.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        items(torrents, key = { it.id }) { torrent ->
            var showRemoveDialog by remember(torrent.id) { mutableStateOf(false) }
            val accent = when (torrent.state) {
                app.mediapilot.torrent.TorrentState.FINISHED,
                app.mediapilot.torrent.TorrentState.SEEDING -> Color(0xFFE78A4D)
                app.mediapilot.torrent.TorrentState.ERROR,
                app.mediapilot.torrent.TorrentState.STALLED -> Color(0xFF35C5DE)
                app.mediapilot.torrent.TorrentState.DOWNLOADING -> Color(0xFFD6BDE8)
                else -> Color(0xFFB8D9E8)
            }
            val stateLabel = when (torrent.state) {
                app.mediapilot.torrent.TorrentState.ERROR -> "Error"
                app.mediapilot.torrent.TorrentState.USER_PAUSED -> "Paused"
                app.mediapilot.torrent.TorrentState.QUEUED -> "Queued"
                app.mediapilot.torrent.TorrentState.CHECKING -> "Checking"
                app.mediapilot.torrent.TorrentState.METADATA -> "Metadata"
                app.mediapilot.torrent.TorrentState.DOWNLOADING -> "Downloading"
                app.mediapilot.torrent.TorrentState.STALLED -> "Stalled"
                app.mediapilot.torrent.TorrentState.SEEDING -> "Seeding"
                app.mediapilot.torrent.TorrentState.FINISHED -> "Complete"
            }
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(torrent.name, modifier = Modifier.weight(1f), maxLines = 2,
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
                            color = accent) {
                            Text(stateLabel, modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                color = Color(0xFF17263F), style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(progress = { torrent.progress },
                            modifier = Modifier.weight(1f).height(6.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant)
                        Text("${(torrent.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold)
                    }
                    Text("${formatBytes(torrent.downloadedBytes)} / ${formatBytes(torrent.totalBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (torrent.error != null) {
                        Text(
                            "Recovery error: ${torrent.error}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (torrent.state == app.mediapilot.torrent.TorrentState.STALLED) {
                        Text(
                            "No download progress for 90 seconds despite connected peers. You can pause and resume to retry.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else if (torrent.state == app.mediapilot.torrent.TorrentState.QUEUED && torrent.peers == 0) {
                        Text(
                            "Waiting for peers. This is not counted as stalled.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("↓ ${formatRate(torrent.downloadRate)}  ↑ ${formatRate(torrent.uploadRate)}  ·  ${torrent.peers} peers",
                            modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!torrent.paused && !torrent.finished &&
                            (torrent.state == app.mediapilot.torrent.TorrentState.STALLED ||
                             torrent.state == app.mediapilot.torrent.TorrentState.QUEUED)) {
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        try {
                                            engine.retryConnections(torrent.id)
                                            status = "Requested fresh tracker and DHT peers"
                                            torrents = engine.snapshots()
                                        } catch (e: Exception) {
                                            status = e.message ?: "Retry request failed"
                                        } finally { busy = false }
                                    }
                                }
                            ) { Text("Retry") }
                        }
                        OutlinedButton(
                            enabled = !busy,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            onClick = {
                                scope.launch {
                                    try {
                                        if (torrent.paused) engine.resume(torrent.id) else engine.pause(torrent.id)
                                        torrents = engine.snapshots()
                                    } catch (e: Exception) { status = e.message ?: "Torrent control failed" }
                                }
                            }
                        ) { Text(if (torrent.paused) "Resume" else "Pause") }
                        TextButton(enabled = !busy, onClick = { showRemoveDialog = true }) { Text("Remove") }
                    }
                }
            }
            if (showRemoveDialog) {
                AlertDialog(
                    onDismissRequest = { showRemoveDialog = false },
                    title = { Text("Remove torrent?") },
                    text = { Text("Choose what to do with the downloaded data. Nothing will be deleted unless you choose Delete data.") },
                    confirmButton = {
                        TextButton(onClick = {
                            showRemoveDialog = false
                            scope.launch {
                                try {
                                    engine.remove(torrent.id, deleteFiles = true)
                                    torrents = engine.snapshots()
                                    status = "Torrent removed; data deleted"
                                } catch (e: Exception) { status = e.message ?: "Could not remove torrent" }
                            }
                        }) { Text("Delete data") }
                    },
                    dismissButton = {
                        Row {
                            TextButton(onClick = {
                                showRemoveDialog = false
                                scope.launch {
                                    try {
                                        engine.remove(torrent.id, deleteFiles = false)
                                        torrents = engine.snapshots()
                                        status = "Torrent removed; data kept"
                                    } catch (e: Exception) { status = e.message ?: "Could not remove torrent" }
                                }
                            }) { Text("Keep data") }
                            TextButton(onClick = { showRemoveDialog = false }) { Text("Cancel") }
                        }
                    }
                )
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

private fun formatRate(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.2f MB/s".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "%.1f kB/s".format(bytes / 1_000.0)
    else -> "$bytes B/s"
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "%.1f kB".format(bytes / 1_000.0)
    else -> "$bytes B"
}

@Composable
private fun DiscoverScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    mediaType: MediaType,
    onMediaTypeChange: (MediaType) -> Unit,
    results: List<TmdbTitle>,
    loading: Boolean,
    error: String?,
    searched: Boolean,
    onSearch: () -> Unit,
    onTitleSelected: (TmdbTitle) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("YOUR NEXT WATCH", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text("Discover", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Search movies and series, then let MediaPilot find the right release.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Movie or TV show") },
                placeholder = { Text("Search by title…") },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = mediaType == MediaType.MOVIE,
                    onClick = { onMediaTypeChange(MediaType.MOVIE) },
                    label = { Text("Movies") }
                )
                FilterChip(
                    selected = mediaType == MediaType.TV,
                    onClick = { onMediaTypeChange(MediaType.TV) },
                    label = { Text("TV shows") }
                )
            }
            Button(
                onClick = onSearch,
                enabled = !loading,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Text("  Searching…")
                } else {
                    Text("Search TMDB")
                }
            }
        }
        if (error != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Text(
                        error,
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
        if (searched && !loading && error == null && results.isEmpty()) {
            item { Text("No matching titles found.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(results, key = { "${it.mediaType}-${it.id}" }) { title ->
            androidx.compose.material3.Card(
                onClick = { onTitleSelected(title) },
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                TitleCard(title)
            }
        }
        if (!searched) {
            item {
                Text(
                    "Search results will appear here. Choose a title to continue to release discovery.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TitleCard(title: TmdbTitle) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (title.posterUrl != null) {
            AsyncImage(
                model = title.posterUrl,
                contentDescription = "Poster for ${title.title}",
                modifier = Modifier.size(width = 88.dp, height = 132.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop
            )
        } else {
            Surface(
                modifier = Modifier.size(width = 88.dp, height = 132.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
            ) {
                BoxPosterPlaceholder()
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
            Text(title.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                listOfNotNull(title.year, "★ ${"%.1f".format(title.voteAverage)}").joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                title.overview.ifBlank { "No overview available." },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4
            )
        }
    }
}

@Composable
private fun BoxPosterPlaceholder() {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text("No poster", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun EmptyStateScreen(title: String, message: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title, style = MaterialTheme.typography.headlineMedium)
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LogsScreen(providerLogs: List<String>, torrentDiagnostics: List<String>, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Logs", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Provider health and search diagnostics from the most recent release search.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text("Torrent diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        val allLogs = torrentDiagnostics.map { "TORRENT · " + it } + providerLogs.map { "PROVIDER · " + it }
        if (allLogs.isEmpty()) {
            Text("No diagnostics yet. Tracker and torrent errors will appear here when reported.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            allLogs.take(150).forEach { line ->
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Text(line, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    apiKey: String,
    webToken: String,
    webRunning: Boolean,
    keepTorrentServiceIdle: Boolean,
    onKeepTorrentServiceIdleChange: (Boolean) -> Unit,
    onStartWeb: () -> Unit,
    onStopWeb: () -> Unit,
    onApiKeyChange: (String) -> Unit,
    onSaveApiKey: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val address = "http://" + getLanAddress() + ":" + MediaPilotWebService.PORT
    val shareText = "MediaPilot Web: $address\nAccess token: $webToken"
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        var keyAccepted by remember(apiKey) { mutableStateOf(false) }
        var validatingKey by remember { mutableStateOf(false) }
        var keyMessage by remember { mutableStateOf<String?>(null) }
        val tmdbClient = remember { TmdbClient() }
        val keyScope = rememberCoroutineScope()
        // Re-validate the locally saved key whenever Settings is opened. Never
        // assume a stored key is still valid; lock the field only after TMDB confirms it.
        androidx.compose.runtime.LaunchedEffect(Unit) {
            if (apiKey.isNotBlank()) {
                validatingKey = true
                try {
                    tmdbClient.validateApiKey(apiKey)
                    keyAccepted = true
                    keyMessage = "TMDB API key accepted"
                } catch (e: Exception) {
                    keyAccepted = false
                    keyMessage = e.message ?: "Saved TMDB API key could not be verified. Edit and verify it again."
                } finally {
                    validatingKey = false
                }
            }
        }
        Text("TMDB", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    onApiKeyChange(it)
                    keyAccepted = false
                    keyMessage = null
                },
                enabled = !keyAccepted && !validatingKey,
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("TMDB API key (v3)") },
                placeholder = { Text("Paste your API key") }
            )
            if (keyAccepted) {
                TextButton(onClick = {
                    keyAccepted = false
                    keyMessage = null
                }) { Text("Edit") }
            }
        }
        if (keyAccepted) {
            Text("✓ Accepted", color = Color(0xFFE78A4D), style = MaterialTheme.typography.labelMedium)
        } else {
            Button(
                enabled = apiKey.isNotBlank() && !validatingKey,
                onClick = {
                    validatingKey = true
                    keyMessage = null
                    keyScope.launch {
                        try {
                            tmdbClient.validateApiKey(apiKey)
                            onSaveApiKey(apiKey.trim())
                            keyAccepted = true
                            keyMessage = "TMDB API key accepted"
                        } catch (e: Exception) {
                            keyAccepted = false
                            keyMessage = e.message ?: "TMDB API key validation failed"
                        } finally {
                            validatingKey = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                if (validatingKey) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(if (validatingKey) "Checking key…" else "Verify and save key")
            }
        }
        keyMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall,
                color = if (keyAccepted) Color(0xFFE78A4D) else MaterialTheme.colorScheme.error)
        }
        Text(
            "Your key is stored locally on this device and sent only to TMDB for verification and searches.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LibraryStorageSettings()
        Spacer(Modifier.height(18.dp))
        Text("Downloads", style = MaterialTheme.typography.titleLarge)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Keep service running when idle", fontWeight = FontWeight.SemiBold)
                Text(
                    "When off, the persistent download notification is removed whenever no downloads are active. Active downloads always keep the service in the foreground.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = keepTorrentServiceIdle,
                onCheckedChange = onKeepTorrentServiceIdleChange
            )
        }
        Spacer(Modifier.height(18.dp))
        Text("MediaPilot Web", style = MaterialTheme.typography.titleLarge)
        Text("Start local network search. Other devices on the same Wi-Fi can open this address.", style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(address, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(address)) }) { Text("Copy") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Access token: $webToken", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { clipboard.setText(AnnotatedString(webToken)) }) { Text("Copy") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onStartWeb, enabled = !webRunning) { Text(if (webRunning) "Web Running" else "Start Web") }
            TextButton(onClick = onStopWeb, enabled = webRunning) { Text("Stop") }
            AssistChip(onClick = {}, label = { Text(if (webRunning) "● Running" else "○ Stopped") })
        }
        OutlinedButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shareText)
            }
            context.startActivity(Intent.createChooser(send, "Share MediaPilot connection"))
        }) { Text("Share address + token") }
        Text("Keep this token private. Do not forward the web port to the internet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text("Build " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodyMedium)
        Text("CI build " + BuildConfig.BUILD_NUMBER, style = MaterialTheme.typography.bodySmall)
        Text("Commit " + BuildConfig.GIT_SHA, style = MaterialTheme.typography.bodySmall)
    }
}


@Composable
private fun TitleDetailsScreen(
    title: TmdbTitle,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = onBack) { Text("Back to results") }
        if (title.posterUrl != null) {
            AsyncImage(
                model = title.posterUrl,
                contentDescription = "Poster for ${title.title}",
                modifier = Modifier.size(width = 132.dp, height = 198.dp)
            )
        }
        Text(title.title, style = MaterialTheme.typography.headlineSmall)
        Text(
            listOfNotNull(title.year, "★ ${"%.1f".format(title.voteAverage)}").joinToString(" · "),
            color = MaterialTheme.colorScheme.primary
        )
        Text(title.overview.ifBlank { "No overview available." })
        Text("TMDB ID: ${title.id}", style = MaterialTheme.typography.labelSmall)
        Text(
            "Release discovery will be connected in the next development step.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun getLanAddress(): String = try {
    NetworkInterface.getNetworkInterfaces().toList()
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
        ?.hostAddress ?: "tablet-ip"
} catch (_: Exception) { "tablet-ip" }
