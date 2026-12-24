package app.mediapilot

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.mediapilot.providers.*
import app.mediapilot.providers.MediaType as ProviderMediaType
import app.mediapilot.tmdb.TmdbTitle
import app.mediapilot.tmdb.TmdbMediaType
import app.mediapilot.indexer.IndexerCatalog
import app.mediapilot.indexer.IndexerCategory
import kotlinx.coroutines.launch

private val resolutions = listOf("2160p", "1080p", "720p", "576p", "480p")
private val audioLanguages = listOf("English", "Hindi")

@Composable
fun ProviderSearchScreen(
    title: TmdbTitle,
    onBack: () -> Unit,
    onDownload: (ProviderResult) -> Unit,
    onProviderStatusesChange: (List<String>) -> Unit,
    modifier: Modifier = Modifier
) {
    val providers = remember(title.isNsfwSearch) {
        if (title.isNsfwSearch) IndexerCatalog.builtIn().providersFor(IndexerCategory.NSFW)
        else listOf(YtsApiProvider(), KnabenApiProvider(), PirateBayApiProvider()) + PublicHtmlProviders.providers()
    }
    val coordinator = remember { ProviderSearchCoordinator(providers) }
    val results = remember { mutableStateListOf<ProviderResult>() }
    val statuses = remember { mutableStateListOf<String>() }
    var selectedResolution by remember { mutableStateOf("1080p") }
    var selectedLanguage by remember { mutableStateOf("English") }
    var seasonText by remember { mutableStateOf("") }
    var episodeText by remember { mutableStateOf("") }
    var resolutionMenu by remember { mutableStateOf(false) }
    var languageMenu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var autoGrabBest by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val mediaType = if (title.mediaType == TmdbMediaType.MOVIE) ProviderMediaType.MOVIE else ProviderMediaType.TV
    val preferences = remember(selectedResolution, selectedLanguage, seasonText, episodeText, title.originalLanguage) {
        ReleaseMatchPreferences(
            selectedResolution, selectedLanguage,
            seasonText.toIntOrNull(), episodeText.toIntOrNull(), title.originalLanguage
        )
    }
    val ranked = remember(results.toList(), preferences) { ReleaseMatcher.rank(results.toList(), preferences) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 22.dp, top = 18.dp, end = 22.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item { OutlinedButton(onClick = onBack) { Text("Back to results") } }
        item { Text(title.title, style = MaterialTheme.typography.headlineMedium) }
        item {
            Text(
                "Audio priority is based on the title's original language. Untagged releases stay available for manual review but are not auto-grabbed.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Resolution", style = MaterialTheme.typography.labelMedium)
                    Box {
                        OutlinedButton(onClick = { resolutionMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(selectedResolution) }
                        DropdownMenu(expanded = resolutionMenu, onDismissRequest = { resolutionMenu = false }) {
                            resolutions.forEach { value ->
                                DropdownMenuItem(text = { Text(value) }, onClick = { selectedResolution = value; resolutionMenu = false })
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text("Audio preference", style = MaterialTheme.typography.labelMedium)
                    Box {
                        OutlinedButton(onClick = { languageMenu = true }, modifier = Modifier.fillMaxWidth()) { Text(selectedLanguage) }
                        DropdownMenu(expanded = languageMenu, onDismissRequest = { languageMenu = false }) {
                            audioLanguages.forEach { value ->
                                DropdownMenuItem(text = { Text(value) }, onClick = { selectedLanguage = value; languageMenu = false })
                            }
                        }
                    }
                }
            }
        }
        if (mediaType == ProviderMediaType.TV) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(value = seasonText, onValueChange = { seasonText = it.filter(Char::isDigit).take(2) }, label = { Text("Season") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = episodeText, onValueChange = { episodeText = it.filter(Char::isDigit).take(3) }, label = { Text("Episode") }, modifier = Modifier.weight(1f), singleLine = true)
                }
            }
        }
        item {
            Button(onClick = {
                results.clear(); statuses.clear(); onProviderStatusesChange(emptyList()); error = null; searching = true; finished = false
                scope.launch {
                    try {
                        val query = MediaQuery(title.title, title.year?.toIntOrNull(), mediaType, seasonText.toIntOrNull(), episodeText.toIntOrNull())
                        coordinator.search(query).collect { event ->
                            when (event) {
                                is ProviderSearchEvent.Results -> results.addAll(event.results)
                                is ProviderSearchEvent.Finished -> statuses.add(
                                    event.providerId + ": " + event.status.health.name.lowercase() +
                                        (event.status.lastError?.let { " — " + it } ?: "")
                                )
                            }
                        }
                    } catch (failure: Exception) {
                        error = failure.message ?: "Provider search failed."
                    } finally {
                        searching = false
                        finished = true
                        onProviderStatusesChange(statuses.toList())
                        if (autoGrabBest) ReleaseMatcher.bestOrNull(results.toList(), preferences)?.result?.let(onDownload)
                    }
                }
            }, enabled = !searching, modifier = Modifier.fillMaxWidth()) {
                if (searching) { CircularProgressIndicator(strokeWidth = 2.dp); Text("  Searching providers…") }
                else Text(if (finished) "Search again" else "Search releases")
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-grab best verified match", style = MaterialTheme.typography.titleSmall)
                    Text("One-time grab after this search; untagged audio is never auto-selected.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = autoGrabBest, onCheckedChange = { autoGrabBest = it })
            }
        }
        error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
        if (finished) {
            item { Text("${ranked.size} eligible/manual releases from ${results.size} provider results", style = MaterialTheme.typography.titleMedium) }
            if (ranked.isEmpty()) item { Text("No matching releases found. Try another resolution or audio preference.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            else {
                val best = ranked.firstOrNull { it.languageVerified }
                if (best != null) item {
                    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("Top verified match", style = MaterialTheme.typography.labelLarge)
                            Text(best.result.releaseTitle, style = MaterialTheme.typography.titleSmall)
                            Text("${best.languageReason} · ${best.result.seeders ?: 0} seeders · " +
                                (best.result.sizeBytes?.let { "%.2f GB".format(it / 1073741824.0) } ?: "Size unknown"),
                                style = MaterialTheme.typography.bodySmall)
                            Button(onClick = { onDownload(best.result) }, enabled = best.result.magnetUri != null, modifier = Modifier.fillMaxWidth()) {
                                Text(if (best.result.magnetUri != null) "Download this release" else "Torrent-file import unavailable")
                            }
                        }
                    }
                }
            }
        }
        itemsIndexed(ranked, key = { index, item ->
            "${item.result.infoHash ?: item.result.magnetUri ?: item.result.torrentUrl ?: item.result.releaseTitle}:$index"
        }) { index, item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (!item.languageVerified) "Manual review · audio tag missing" else if (item == ranked.firstOrNull { it.languageVerified }) "Best language match" else "${index + 1} · Ranked match",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(item.result.releaseTitle, style = MaterialTheme.typography.titleSmall)
                    Text(
                        listOfNotNull(item.languageReason, item.result.providerId, item.metadata.source,
                            item.result.sizeBytes?.let { "%.2f GB".format(it / 1073741824.0) },
                            item.result.seeders?.let { "↑ $it" }, item.result.leechers?.let { "↓ $it" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(onClick = { onDownload(item.result) }, enabled = item.result.magnetUri != null, modifier = Modifier.fillMaxWidth()) {
                        Text(if (item.result.magnetUri != null) "Add to downloads" else "Torrent-file import unavailable")
                    }
                }
            }
        }
    }
}
