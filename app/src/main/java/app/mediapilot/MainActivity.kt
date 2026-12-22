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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.background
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("mediapilot", MODE_PRIVATE)
        val webToken = prefs.getString(MediaPilotWebService.TOKEN_PREF, null)
            ?: UUID.randomUUID().toString().replace("-", "").also {
                prefs.edit().putString(MediaPilotWebService.TOKEN_PREF, it).apply()
            }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFC8F29B), onPrimary = Color(0xFF17243A),
                    secondary = Color(0xFF35C5DE), tertiary = Color(0xFFD6BDE8),
                    background = Color(0xFF17263F), surface = Color(0xFF1D2E4B),
                    surfaceVariant = Color(0xFF263957), onSurface = Color(0xFFF2F5FA),
                    onSurfaceVariant = Color(0xFFAFBCD0), error = Color(0xFFFF8B8B)
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MediaPilotApp(
                        initialApiKey = prefs.getString("tmdb_api_key", "") ?: "",
                        webToken = webToken,
                        initialWebRunning = prefs.getBoolean(MediaPilotWebService.RUNNING_PREF, false),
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
    onStartWeb: () -> Unit,
    onStopWeb: () -> Unit,
    onSaveApiKey: (String) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val torrentEngine = remember {
        MediaPilotTorrentEngine(
            queueStore = TorrentQueueStore(java.io.File(context.filesDir, "torrent-queue.properties"))
        )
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
    val scope = rememberCoroutineScope()
    LaunchedEffect(torrentEngine) {
        try {
            torrentEngine.start()
        } catch (_: Exception) {
            // The Downloads screen reports engine errors and allows an explicit retry.
        }
    }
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
            NavigationBar(containerColor = Color(0xFF1D2E4B)) {
                listOf("Discover", "Downloads", "Settings").forEachIndexed { index, label ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = {},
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
                    onDownload = { release ->
                        scope.launch {
                            try {
                                torrentEngine.start()
                                val magnet = release.magnetUri
                                    ?: error("This release only has a .torrent link; torrent-file import is not supported yet.")
                                torrentEngine.addMagnet(magnet, downloadRoot)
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
            1 -> DownloadsScreen(engine = torrentEngine, modifier = Modifier.padding(innerPadding))
            else -> SettingsScreen(
                apiKey = apiKey,
                webToken = webToken,
                webRunning = webRunning,
                onStartWeb = { onStartWeb(); webRunning = true },
                onStopWeb = { onStopWeb(); webRunning = false },
                onApiKeyChange = { apiKey = it },
                onSaveApiKey = { onSaveApiKey(apiKey) },
                modifier = Modifier.padding(innerPadding)
            )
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
    var status by remember { mutableStateOf("Torrent engine is stopped.") }
    var torrents by remember { mutableStateOf(emptyList<TorrentSnapshot>()) }
    var sessionDown by remember { mutableStateOf("0 B/s") }
    var sessionUp by remember { mutableStateOf("0 B/s") }

    LaunchedEffect(engine) {
        try {
            engine.start()
            engineStarted = true
            status = "Torrent engine running. Saved queue restored."
        } catch (e: Exception) {
            status = e.message ?: "Unable to restore torrent queue."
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
                status = e.message ?: "Unable to read torrent status."
                delay(2000)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Downloads", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("Built-in torrent engine · jlibtorrent",
            color = MaterialTheme.colorScheme.onSurfaceVariant)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (engineStarted) "Engine running" else "Engine stopped", fontWeight = FontWeight.SemiBold)
                Text("Active torrents: ${torrents.size}")
                Text("↓ $sessionDown   ↑ $sessionUp")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !busy && !engineStarted, onClick = {
                        busy = true
                        scope.launch {
                            try {
                                engine.start()
                                engineStarted = true
                                status = "Torrent engine started."
                            } catch (e: Exception) {
                                status = e.message ?: "Engine failed to start."
                            } finally { busy = false }
                        }
                    }) { Text(if (busy) "Starting…" else "Start engine") }
                    OutlinedButton(enabled = !busy && engineStarted, onClick = {
                        busy = true
                        scope.launch {
                            try {
                                engine.stop()
                                engineStarted = false
                                torrents = emptyList()
                                sessionDown = "0 B/s"
                                sessionUp = "0 B/s"
                                status = "Engine stopped. Active session has been closed."
                            } catch (e: Exception) {
                                status = e.message ?: "Could not stop engine."
                            } finally { busy = false }
                        }
                    }) { Text("Stop engine") }
                }
            }
        }

        Text("Add magnet link", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = magnet, onValueChange = { magnet = it },
            modifier = Modifier.fillMaxWidth(), label = { Text("Magnet URI") },
            placeholder = { Text("magnet:?xt=urn:btih:…") }, minLines = 2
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
                        status = "Magnet added. Waiting for torrent metadata…"
                        torrents = engine.snapshots()
                    } catch (e: Exception) {
                        status = e.message ?: "Could not add magnet."
                    } finally { busy = false }
                }
            }
        ) { Text(if (busy) "Adding…" else "Add torrent") }

        Text("Queue", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (torrents.isEmpty()) {
            Text("No torrents in this session yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        torrents.forEach { torrent ->
            val torrentCardColor = when (torrent.state) {
                app.mediapilot.torrent.TorrentState.FINISHED,
                app.mediapilot.torrent.TorrentState.SEEDING -> Color(0xFFC8F29B)
                app.mediapilot.torrent.TorrentState.ERROR,
                app.mediapilot.torrent.TorrentState.STALLED -> Color(0xFF35C5DE)
                app.mediapilot.torrent.TorrentState.DOWNLOADING -> Color(0xFFD6BDE8)
                else -> Color(0xFFB8D9E8)
            }
            Card(modifier = Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = torrentCardColor, contentColor = Color(0xFF14233A))) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(torrent.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        androidx.compose.material3.LinearProgressIndicator(progress = { torrent.progress }, modifier = Modifier.weight(1f), color = Color(0xFF263957), trackColor = Color(0x55263957))
                        Text("\${(torrent.progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    }
                    val stateLabel = when (torrent.state) {
                        app.mediapilot.torrent.TorrentState.ERROR -> "Error"
                        app.mediapilot.torrent.TorrentState.USER_PAUSED -> "Paused"
                        app.mediapilot.torrent.TorrentState.QUEUED -> "Queued"
                        app.mediapilot.torrent.TorrentState.CHECKING -> "Checking files"
                        app.mediapilot.torrent.TorrentState.METADATA -> "Fetching metadata"
                        app.mediapilot.torrent.TorrentState.DOWNLOADING -> "Downloading"
                        app.mediapilot.torrent.TorrentState.STALLED -> "Stalled"
                        app.mediapilot.torrent.TorrentState.SEEDING -> "Seeding"
                        app.mediapilot.torrent.TorrentState.FINISHED -> "Complete"
                    }
                    Text(stateLabel, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "${formatBytes(torrent.downloadedBytes)} / ${formatBytes(torrent.totalBytes)} · ${(torrent.progress * 100).toInt()}%   ↓ ${formatRate(torrent.downloadRate)} · ↑ ${formatRate(torrent.uploadRate)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text("${torrent.peers} connected peers", style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF34445D))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !busy, onClick = {
                            scope.launch {
                                try {
                                    if (torrent.paused) engine.resume(torrent.id) else engine.pause(torrent.id)
                                    torrents = engine.snapshots()
                                } catch (e: Exception) { status = e.message ?: "Torrent control failed." }
                            }
                        }) { Text(if (torrent.paused) "▶ Resume" else "Ⅱ Pause") }
                        var showRemoveDialog by remember(torrent.id) { mutableStateOf(false) }
                        TextButton(enabled = !busy, onClick = { showRemoveDialog = true }) { Text("Remove") }
                        if (showRemoveDialog) {
                            AlertDialog(
                                onDismissRequest = { showRemoveDialog = false },
                                title = { Text("Remove torrent?") },
                                text = { Text("What should MediaPilot do with the downloaded data?") },
                                confirmButton = {
                                    TextButton(onClick = {
                                        showRemoveDialog = false
                                        scope.launch {
                                            try {
                                                engine.remove(torrent.id, deleteFiles = true)
                                                torrents = engine.snapshots()
                                                status = "Torrent removed and downloaded data deleted."
                                            } catch (e: Exception) { status = e.message ?: "Could not remove torrent." }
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
                                                    status = "Torrent removed; downloaded data kept."
                                                } catch (e: Exception) { status = e.message ?: "Could not remove torrent." }
                                            }
                                        }) { Text("Keep data") }
                                        TextButton(onClick = { showRemoveDialog = false }) { Text("Cancel") }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()) {
            Text(status, modifier = Modifier.padding(14.dp))
        }
        Text(
            "Queue recovery is attempted automatically on app launch. Persistent foreground downloading and removable-storage support are still pending.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
            Text("Discover", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "Search TMDB for movies and TV shows.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Movie or TV show") },
                placeholder = { Text("Enter a title") }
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
                modifier = Modifier.fillMaxWidth()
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (title.posterUrl != null) {
                AsyncImage(
                    model = title.posterUrl,
                    contentDescription = "Poster for ${title.title}",
                    modifier = Modifier.size(width = 88.dp, height = 132.dp)
                )
            } else {
                Surface(
                    modifier = Modifier.size(width = 88.dp, height = 132.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    BoxPosterPlaceholder()
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.weight(1f)) {
                Text(title.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(title.year, "★ ${"%.1f".format(title.voteAverage)}").joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    title.overview.ifBlank { "No overview available." },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 5
                )
            }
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
private fun SettingsScreen(
    apiKey: String,
    webToken: String,
    webRunning: Boolean,
    onStartWeb: () -> Unit,
    onStopWeb: () -> Unit,
    onApiKeyChange: (String) -> Unit,
    onSaveApiKey: () -> Unit,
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
        Text("TMDB")
        OutlinedTextField(
            value = apiKey,
            onValueChange = onApiKeyChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("TMDB API key (v3)") },
            placeholder = { Text("Paste your API key") }
        )
        Button(onClick = onSaveApiKey, modifier = Modifier.fillMaxWidth()) {
            Text("Save TMDB key")
        }
        Text(
            "Your key is stored locally on this device and is not included in the APK or sent anywhere except TMDB.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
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
