package app.mediapilot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private enum class MediaType { MOVIE, TV }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MediaPilotApp()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MediaPilotApp() {
    var selectedTab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var mediaType by remember { mutableStateOf(MediaType.MOVIE) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("MediaPilot", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Discover · Select · Download",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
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
            0 -> DiscoverScreen(
                query = query,
                onQueryChange = { query = it },
                mediaType = mediaType,
                onMediaTypeChange = { mediaType = it },
                modifier = Modifier.padding(innerPadding)
            )
            1 -> EmptyStateScreen(
                title = "Your downloads",
                message = "Downloads you add will appear here. The download engine is the next stage.",
                modifier = Modifier.padding(innerPadding)
            )
            else -> SettingsScreen(modifier = Modifier.padding(innerPadding))
        }
    }
}

@Composable
private fun DiscoverScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    mediaType: MediaType,
    onMediaTypeChange: (MediaType) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Find something to watch", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Search your library of movies and series across built-in sources.",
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
            Spacer(Modifier.height(10.dp))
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
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Search is being connected", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "This screen is the new discovery UI. TMDB title lookup and live provider results are not wired in yet, so no fake results are shown.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Next: connect TMDB search, then show matching titles and release choices.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        item {
            Text("How MediaPilot works", style = MaterialTheme.typography.titleMedium)
            StageRow("1", "Discover", "Find a movie or series.")
            StageRow("2", "Choose a release", "Compare quality, size and seeders.")
            StageRow("3", "Download", "Manage progress and organize files.")
        }
    }
}

@Composable
private fun StageRow(number: String, title: String, description: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(number, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        Column {
            Text(title, fontWeight = FontWeight.Medium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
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
private fun SettingsScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium)
        Text("Storage, download engine and Jellyfin connection settings will be added in their respective milestones.")
        Spacer(Modifier.height(4.dp))
        Text("Build " + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodyMedium)
        Text("CI build " + BuildConfig.BUILD_NUMBER, style = MaterialTheme.typography.bodySmall)
        Text("Commit " + BuildConfig.GIT_SHA, style = MaterialTheme.typography.bodySmall)
    }
}
