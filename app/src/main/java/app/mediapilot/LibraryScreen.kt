package app.mediapilot

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.mediapilot.library.LibraryCatalogStore
import org.json.JSONArray

private data class LibraryTitle(val id: String, val title: String, val year: String, val poster: String)

@Composable
fun LibraryScreen(engine: app.mediapilot.torrent.MediaPilotTorrentEngine, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var titles by remember { mutableStateOf(emptyList<LibraryTitle>()) }

    LaunchedEffect(engine) {
        while (true) {
            val catalogued = withContext(Dispatchers.IO) {
                runCatching {
                    LibraryCatalogStore(context).use { catalog ->
                        catalog.list().map { item ->
                            LibraryTitle(
                                item.id,
                                item.title,
                                item.year?.toString().orEmpty(),
                                ""
                            )
                        }
                    }
                }.getOrDefault(emptyList())
            }
            val saved = runCatching {
                val prefs = context.getSharedPreferences("mediapilot_library", android.content.Context.MODE_PRIVATE)
                val rows = JSONArray(prefs.getString("titles", "[]"))
                (0 until rows.length()).mapNotNull { i ->
                    val item = rows.optJSONObject(i) ?: return@mapNotNull null
                    val name = item.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    LibraryTitle(item.optString("id", name), name, item.optString("year"), item.optString("poster"))
                }
            }.getOrDefault(emptyList())
            val monitored = runCatching {
                val prefs = context.getSharedPreferences(MonitoringWorker.PREFS, android.content.Context.MODE_PRIVATE)
                val rows = JSONArray(prefs.getString(MonitoringWorker.KEY_RECORDS, "[]"))
                (0 until rows.length()).mapNotNull { i ->
                    val item = rows.optJSONObject(i) ?: return@mapNotNull null
                    val name = item.optString("title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    LibraryTitle(item.optString("id", name), name, item.optInt("year").takeIf { it > 0 }?.toString().orEmpty(), item.optString("poster"))
                }
            }.getOrDefault(emptyList())
            titles = (catalogued + saved + monitored).distinctBy { it.id }.sortedBy { it.title.lowercase() }
            delay(2500)
        }
    }

    if (titles.isEmpty()) {
        Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Library", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("YOUR COLLECTION", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text("Your media starts here.", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Movies and TV shows you add or monitor will appear here. Once a download is imported, it becomes part of your library.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 112.dp),
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(titles, key = { it.id }) { title ->
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (title.poster.isNotBlank()) {
                        AsyncImage(
                            model = title.poster,
                            contentDescription = title.title,
                            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Surface(
                            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)
                        ) {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = androidx.compose.ui.Alignment.Center
                            ) {
                                Text("MEDIA", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Text(title.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    if (title.year.isNotBlank()) Text(title.year, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
