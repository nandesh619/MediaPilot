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
import kotlinx.coroutines.delay
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.weight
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
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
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
    val tmdbClient = remember { TmdbClient() }

    Scaffold(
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
            NavigationBar {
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
            1 -> DownloadsScreen(modifier = Modifier.padding(innerPadding))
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
private fun DownloadsScreen(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val engine = remember { MediaPilotTorrentEngine() }
    val scope = rememberCoroutineScope()
    var magnet by remember { mutableStateOf("") }
    var engineStarted by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("Engine stopped") }
    var torrents by remember { mutableStateOf(emptyList<TorrentSnapshot>()) }
    var globalDown by remember { mutableStateOf("0 B/s") }
    var globalUp by remember { mutableStateOf("0 B/s") }

    LaunchedEffect(engineStarted) {
        while (engineStarted) {
            try {
                torrents = engine.snapshots()
                globalDown = formatRate(engine.downloadRateBytesPerSecond())
                globalUp = formatRate(engine.uploadRateBytesPerSecond())
            } catch (e: Exception) {
                statusMessage = e.message ?: "Unable to read torrent status"
            }
            delay(1000)
        }
    }

    val colors = darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFFC5A3FF),
        onPrimary = androidx.compose.ui.graphics.Color(0xFF20152F),
        background = androidx.compose.ui.graphics.Color(0xFF111116),
        onBackground = androidx.compose.ui.graphics.Color(0xFFF3F0F7),
        surface = androidx.compose.ui.graphics.Color(0xFF211F27),
        onSurface = androidx.compose.ui.graphics.Color(0xFFF3F0F7),
        surfaceVariant = androidx.compose.ui.graphics.Color(0xFF302D38),
        onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFBEB8C8),
        outline = androidx.compose.ui.graphics.Color(0xFF655D70)
    )

    MaterialTheme(colorScheme = colors) {
        Surface(modifier = modifier.fillMaxSize(), color = colors.background) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Torrents", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                        Text("Built-in engine · jlibtorrent", color = colors.onSurfaceVariant)
                    }
                    Text(if (engineStarted) "● RUNNING" else "○ STOPPED",
                        color = if (engineStarted) androidx.compose.ui.graphics.Color(0xFF8CE0B0) else colors.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium)
                }

                Row(
                    modifier = Modifier.fillMaxWidth().background(colors.surface, androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("↓ $globalDown", fontWeight = FontWeight.SemiBold)
                        Text("↑ $globalUp", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        Text("${torrents.size} active torrents", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !busy && !engineStarted, onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    engine.start()
                                    engineStarted = true
                                    statusMessage = "Torrent engine running"
                                } catch (e: Exception) {
                                    statusMessage = e.message ?: "Engine failed to start"
                                } finally { busy = false }
                            }
                        }) { Text("Start") }
                        OutlinedButton(enabled = !busy && engineStarted, onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    engine.stop()
                                    engineStarted = false
                                    torrents = emptyList()
                                    statusMessage = "Engine stopped"
                                } catch (e: Exception) {
                                    statusMessage = e.message ?: "Could not stop engine"
                                } finally { busy = false }
                            }
                        }) { Text("Stop") }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("DOWNLOAD QUEUE", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        scope.launch {
                            try { torrents = engine.snapshots() }
                            catch (e: Exception) { statusMessage = e.message ?: "Refresh failed" }
                        }
                    }, enabled = engineStarted) { Text("Refresh") }
                }

                if (torrents.isEmpty()) {
                    Surface(color = colors.surface, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
                        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("No torrents in queue", fontWeight = FontWeight.SemiBold)
                            Text("Add a magnet link below to start downloading.", color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } else {
                    torrents.forEach { torrent ->
                        Surface(color = colors.surface, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(torrent.name, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                                LinearProgressIndicator(
                                    progress = { torrent.progress },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = colors.primary,
                                    trackColor = colors.surfaceVariant
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        when {
                                            torrent.finished -> "Seeding"
                                            torrent.paused -> "Paused"
                                            torrent.progress > 0f -> "Downloading"
                                            else -> "Connecting"
                                        },
                                        color = colors.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text("↓ ${formatRate(torrent.downloadRate)}  ↑ ${formatRate(torrent.uploadRate)}",
                                        style = MaterialTheme.typography.labelSmall)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${formatBytes(torrent.downloadedBytes)} / ${formatBytes(torrent.totalBytes)} · ${(torrent.progress * 100).toInt()}%",
                                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.weight(1f))
                                    Text("↓ ${torrent.peers} peers · ${torrent.seeds} seeds",
                                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled = engineStarted, onClick = {
                                        scope.launch {
                                            try {
                                                if (torrent.paused) engine.resumeTorrent(torrent.id)
                                                else engine.pauseTorrent(torrent.id)
                                                torrents = engine.snapshots()
                                            } catch (e: Exception) {
                                                statusMessage = e.message ?: "Torrent control failed"
                                            }
                                        }
                                    }) { Text(if (torrent.paused) "▶ Resume" else "Ⅱ Pause") }
                                    OutlinedButton(enabled = engineStarted, onClick = {
                                        scope.launch {
                                            try {
                                                engine.removeTorrent(torrent.id)
                                                torrents = engine.snapshots()
                                                statusMessage = "Torrent removed from session; downloaded files kept."
                                            } catch (e: Exception) {
                                                statusMessage = e.message ?: "Could not remove torrent"
                                            }
                                        }
                                    }) { Text("Remove") }
                                }
                            }
                        }
                    }
                }

                Text("ADD TORRENT", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                OutlinedTextField(
                    value = magnet,
                    onValueChange = { magnet = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Magnet URI") },
                    placeholder = { Text("magnet:?xt=urn:btih:…") },
                    minLines = 2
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
                                torrents = engine.snapshots()
                                statusMessage = "Magnet added. Waiting for torrent metadata…"
                            } catch (e: Exception) {
                                statusMessage = e.message ?: "Could not add magnet"
                            } finally { busy = false }
                        }
                    }
                ) { Text(if (busy) "Adding…" else "＋ Add torrent") }

                Text(statusMessage, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Text("Live session view. Queue persistence, foreground download service and removable-storage selection are the next implementation steps.",
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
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
        modifier = modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Find something to watch", style = MaterialTheme.typography.headlineMedium)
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
