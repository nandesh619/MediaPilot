package app.mediapilot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            @OptIn(ExperimentalMaterial3Api::class)
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Scaffold(topBar = { TopAppBar(title = { Text("MediaPilot") }) }) { padding ->
                        Column(
                            modifier = Modifier.padding(padding).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Your media, organized.", style = MaterialTheme.typography.headlineSmall)
                            Text("Discovery, release selection and downloads will appear here.")
                            Text("Build 0.1.0 · Foundation milestone")
                        }
                    }
                }
            }
        }
    }
}
