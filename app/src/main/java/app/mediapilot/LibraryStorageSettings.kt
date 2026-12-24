package app.mediapilot

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.documentfile.provider.DocumentFile
import app.mediapilot.library.SafStorageAccess
import app.mediapilot.library.SafStorageState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val LIBRARY_PREFS = "mediapilot_library"
private const val LIBRARY_TREE_URI = "library_tree_uri"

@Composable
internal fun LibraryStorageSettings() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(LIBRARY_PREFS, android.content.Context.MODE_PRIVATE) }
    var selectedUri by remember { mutableStateOf(prefs.getString(LIBRARY_TREE_URI, null)) }
    var status by remember { mutableStateOf("Checking selected folder…") }
    var folderName by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, flags)
                val inspected = SafStorageAccess.inspectTree(context, uri)
                if (inspected.isAvailable) {
                    prefs.edit().putString(LIBRARY_TREE_URI, uri.toString()).apply()
                    selectedUri = uri.toString()
                    message = "Library folder saved. Access will be checked again after reconnects."
                } else {
                    runCatching { context.contentResolver.releasePersistableUriPermission(uri, flags) }
                    message = "That folder is not available for both reading and writing (" + inspected.state.name.lowercase().replace('_', ' ') + "). Choose another folder."
                }
            } catch (error: Exception) {
                message = error.message ?: "Could not keep access to that folder."
            }
        }
    }

    LaunchedEffect(selectedUri) {
        val rawUri = selectedUri
        if (rawUri == null) {
            status = "No library folder selected"
            folderName = null
            return@LaunchedEffect
        }
        while (true) {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = Uri.parse(rawUri)
                    val inspected = SafStorageAccess.inspectTree(context, uri)
                    val name = DocumentFile.fromTreeUri(context, uri)?.name
                    inspected to name
                }.getOrNull()
            }
            if (result == null) {
                status = "Unavailable — check storage connection and permissions"
                folderName = null
            } else {
                val (inspected, name) = result
                folderName = name
                status = when (inspected.state) {
                    SafStorageState.AVAILABLE -> "Available · read and write access"
                    SafStorageState.PERMISSION_MISSING -> "Permission missing · select the folder again"
                    SafStorageState.OFFLINE_OR_UNREADABLE -> "Offline or unreadable · reconnect the drive"
                    SafStorageState.NOT_A_DIRECTORY -> "Selected item is not a folder"
                    SafStorageState.READ_ONLY -> "Read-only · choose a writable folder"
                }
            }
            delay(5_000)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Text("Library storage", style = MaterialTheme.typography.titleLarge)
        Text(
            "Choose a folder on internal storage, microSD, or a USB drive. MediaPilot keeps access across restarts and checks whether removable storage is connected.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(folderName ?: if (selectedUri == null) "No folder selected" else "Selected folder")
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { folderPicker.launch(null) }) {
                Text(if (selectedUri == null) "Choose folder" else "Change folder")
            }
            if (selectedUri != null) {
                OutlinedButton(onClick = {
                    val uri = Uri.parse(selectedUri)
                    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    runCatching { context.contentResolver.releasePersistableUriPermission(uri, flags) }
                    prefs.edit().remove(LIBRARY_TREE_URI).apply()
                    selectedUri = null
                    folderName = null
                    message = "Library folder access removed."
                }) { Text("Clear") }
            }
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}
