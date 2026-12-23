package app.mediapilot

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import app.mediapilot.torrent.MediaPilotTorrentEngine
import app.mediapilot.torrent.TorrentSnapshot
import app.mediapilot.torrent.TorrentState
import kotlinx.coroutines.delay
import org.json.JSONArray

private data class LibraryEntry(val id: String, val title: String, val type: String, val state: String, val detail: String)

@Composable
fun LibraryScreen(engine: MediaPilotTorrentEngine, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var filter by remember { mutableStateOf("All") }
    var monitored by remember { mutableStateOf(emptyList<LibraryEntry>()) }
    var torrents by remember { mutableStateOf(emptyList<TorrentSnapshot>()) }

    LaunchedEffect(engine) {
        while (true) {
            monitored = runCatching {
                val prefs = context.getSharedPreferences(MonitoringWorker.PREFS, android.content.Context.MODE_PRIVATE)
                val records = JSONArray(prefs.getString(MonitoringWorker.KEY_RECORDS, "[]"))
                (0 until records.length()).mapNotNull { i ->
                    val item = records.optJSONObject(i) ?: return@mapNotNull null
                    val title = item.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val state = when (item.optString("state", "waiting")) {
                        "download_started" -> "Download queued"
                        "provider_error" -> "Needs attention"
                        else -> if (item.optBoolean("monitored", true)) "Monitoring" else "Unmonitored"
                    }
                    LibraryEntry(item.optString("id", title), title,
                        if (item.optString("type") == "tv") "TV Show" else "Movie",
                        state, item.optString("last_message", "Waiting for a suitable release"))
                }
            }.getOrDefault(emptyList())
            torrents = runCatching { engine.snapshots() }.getOrDefault(emptyList())
            delay(2500)
        }
    }

    val downloadEntries = torrents.map { torrent ->
        val state = when (torrent.state) {
            TorrentState.DOWNLOADING -> "Downloading"
            TorrentState.USER_PAUSED -> "Paused"
            TorrentState.STALLED -> "Stalled"
            TorrentState.FINISHED, TorrentState.SEEDING -> "Downloaded"
            TorrentState.ERROR -> "Failed"
            TorrentState.METADATA -> "Preparing"
            else -> "Queued"
        }
        LibraryEntry("torrent-" + torrent.id, torrent.name, "Download", state,
            if (torrent.totalBytes > 0) "${(torrent.progress * 100).toInt()}% · ${libraryFormatBytes(torrent.downloadedBytes)} / ${libraryFormatBytes(torrent.totalBytes)}" else "Fetching torrent metadata")
    }
    val entries = (monitored + downloadEntries).distinctBy { it.id }
    val visible = entries.filter { entry ->
        when (filter) {
            "Movies" -> entry.type == "Movie"
            "TV Shows" -> entry.type == "TV Show"
            "Attention" -> entry.state in setOf("Needs attention", "Stalled", "Failed")
            else -> true
        }
    }

    LazyColumn(modifier.fillMaxSize().padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Library", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("Track your added titles and download progress.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf("All", "Movies", "TV Shows", "Attention").forEach { option ->
                    FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(option) })
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                LibraryCount("All", entries.size, Modifier.weight(1f))
                LibraryCount("Wanted", monitored.count { it.state == "Monitoring" }, Modifier.weight(1f))
                LibraryCount("Active", torrents.count { !it.finished }, Modifier.weight(1f))
                LibraryCount("Ready", torrents.count { it.finished }, Modifier.weight(1f))
            }
        }
        if (visible.isEmpty()) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(if (entries.isEmpty()) "Your library is empty" else "Nothing in this filter", fontWeight = FontWeight.SemiBold)
                        Text(if (entries.isEmpty()) "Add a movie or TV show from Discover. Monitored titles and downloads will appear here." else "Try another filter.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        items(visible, key = { it.id }) { entry ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, fontWeight = FontWeight.SemiBold, maxLines = 2)
                            Text(entry.type, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val color = when (entry.state) {
                            "Downloaded" -> MaterialTheme.colorScheme.primary
                            "Needs attention", "Stalled", "Failed" -> MaterialTheme.colorScheme.error
                            "Downloading" -> MaterialTheme.colorScheme.secondary
                            else -> MaterialTheme.colorScheme.tertiary
                        }
                        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(50), color = color.copy(alpha = .14f)) {
                            Text(entry.state, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                color = color, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Text(entry.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun LibraryCount(label: String, count: Int, modifier: Modifier = Modifier) {
    Card(modifier) {
        Column(Modifier.padding(9.dp)) {
            Text(count.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun libraryFormatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "%.1f kB".format(bytes / 1_000.0)
    else -> "$bytes B"
}
