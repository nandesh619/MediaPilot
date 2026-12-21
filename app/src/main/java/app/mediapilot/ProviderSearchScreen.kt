package app.mediapilot

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mediapilot.providers.*
import app.mediapilot.providers.MediaType as ProviderMediaType
import app.mediapilot.tmdb.TmdbTitle
import app.mediapilot.tmdb.TmdbMediaType
import kotlinx.coroutines.launch

@Composable
fun ProviderSearchScreen(title: TmdbTitle, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val providers = remember { listOf(YtsApiProvider(), PirateBayApiProvider()) + PublicHtmlProviders.providers() }
    val coordinator = remember { ProviderSearchCoordinator(providers) }
    val results = remember { mutableStateListOf<ProviderResult>() }
    val statuses = remember { mutableStateListOf<String>() }
    var searching by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val mediaType = if (title.mediaType == TmdbMediaType.MOVIE) ProviderMediaType.MOVIE else ProviderMediaType.TV
    Column(modifier.fillMaxSize().padding(20.dp)) {
        OutlinedButton(onClick = onBack) { Text("Back to results") }
        Text(title.title, style = MaterialTheme.typography.headlineSmall)
        Text("Search built-in torrent providers. Results are candidates only; downloads are not connected yet.", style = MaterialTheme.typography.bodySmall)
        Button(onClick = {
            results.clear(); statuses.clear(); error = null; searching = true; finished = false
            scope.launch {
                try {
                    val query = MediaQuery(title.title, title.year?.toIntOrNull(), mediaType)
                    coordinator.search(query).collect { event ->
                        when (event) {
                            is ProviderSearchEvent.Results -> results.addAll(event.results)
                            is ProviderSearchEvent.Finished -> statuses.add(event.providerId + ": " + event.status.health.name.lowercase() + (event.status.lastError?.let { " — " + it } ?: ""))
                        }
                    }
                } catch (failure: Exception) { error = failure.message ?: "Provider search failed." }
                finally { searching = false; finished = true }
            }
        }, enabled = !searching, modifier = Modifier.fillMaxWidth()) {
            if (searching) { CircularProgressIndicator(strokeWidth = 2.dp); Text("  Searching providers…") }
            else Text(if (finished) "Search again" else "Search releases")
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (statuses.isNotEmpty()) {
            Text("Provider status", style = MaterialTheme.typography.titleMedium)
            statuses.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        if (finished && results.isEmpty()) Text("No results returned by the configured providers.")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results, key = { it.infoHash ?: it.magnetUri ?: it.torrentUrl.orEmpty() }) { result ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(result.releaseTitle, style = MaterialTheme.typography.titleSmall)
                        Text(listOfNotNull(result.providerId, result.sizeBytes?.let { "%.2f GB".format(it / 1073741824.0) }, result.seeders?.let { "↑ " + it }, result.leechers?.let { "↓ " + it }).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        Text(if (result.magnetUri != null) "Magnet available" else "Torrent file link available", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
