package app.mediapilot

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import app.mediapilot.tmdb.TmdbClient
import kotlinx.coroutines.launch

private const val TMDB_PREFS = "mediapilot_tmdb"
private const val TMDB_API_KEY = "api_key"

/** Stores and validates the TMDB API v3 key locally on this device. */
@Composable
internal fun TmdbApiSettings() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(TMDB_PREFS, android.content.Context.MODE_PRIVATE) }
    // A locally saved key takes precedence; otherwise use the key injected by CI.
    var savedKey by remember {
        mutableStateOf(prefs.getString(TMDB_API_KEY, null) ?: BuildConfig.TMDB_API_KEY)
    }
    var input by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var validating by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("TMDB API v3", style = MaterialTheme.typography.titleLarge)
        Text(
            if (savedKey.isBlank()) "No API key configured. Add your TMDB API v3 key to enable metadata lookups."
            else if (prefs.contains(TMDB_API_KEY)) "A device-specific API key is saved. Enter a new key to replace it."
            else "TMDB API key supplied by the build. Enter a device-specific key to override it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = input,
            onValueChange = { input = it; message = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("TMDB API key (v3 auth)") },
            singleLine = true,
            visualTransformation = if (reveal) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
            enabled = !validating
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { reveal = !reveal }, enabled = input.isNotBlank()) {
                Text(if (reveal) "Hide key" else "Show key")
            }
            Button(
                onClick = {
                    validating = true
                    message = "Validating key with TMDB…"
                    scope.launch {
                        try {
                            TmdbClient().validateApiKey(input.trim())
                            prefs.edit().putString(TMDB_API_KEY, input.trim()).apply()
                            context.getSharedPreferences("mediapilot", android.content.Context.MODE_PRIVATE)
                                .edit().putString("tmdb_api_key", input.trim()).apply()
                            savedKey = input.trim()
                            input = ""
                            reveal = false
                            message = "TMDB API v3 key validated and saved."
                        } catch (error: Exception) {
                            message = error.message ?: "TMDB key validation failed."
                        } finally {
                            validating = false
                        }
                    }
                },
                enabled = input.isNotBlank() && !validating
            ) {
                Text(if (validating) "Validating…" else "Validate & save")
            }
            Button(
                onClick = {
                    prefs.edit().remove(TMDB_API_KEY).apply()
                    context.getSharedPreferences("mediapilot", android.content.Context.MODE_PRIVATE)
                        .edit().putString("tmdb_api_key", BuildConfig.TMDB_API_KEY).apply()
                    savedKey = BuildConfig.TMDB_API_KEY
                    input = ""
                    message = "TMDB API key cleared from this device."
                },
                enabled = savedKey.isNotBlank() && !validating
            ) { Text("Clear") }
        }
        message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (it.contains("failed", ignoreCase = true) || it.contains("rejected", ignoreCase = true))
                    MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
