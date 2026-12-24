package app.mediapilot

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.mediapilot.server.MediaPilotAccount
import app.mediapilot.server.MediaPilotAccountStore
import app.mediapilot.server.MediaPilotRole
import app.mediapilot.server.MediaPilotNativeSessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AccountsScreen(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var rootExists by remember { mutableStateOf<Boolean?>(null) }
    var currentAccount by remember { mutableStateOf<MediaPilotAccount?>(null) }
    var accounts by remember { mutableStateOf(emptyList<MediaPilotAccount>()) }
    var username by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var keepSignedIn by remember { mutableStateOf(true) }
    var newUsername by remember { mutableStateOf("") }
    var newDisplayName by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var selectedRole by remember { mutableStateOf(MediaPilotRole.NORMAL_USER) }
    var newUserNsfw by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<MediaPilotAccount?>(null) }

    val sessionStore = remember(context) { MediaPilotNativeSessionStore(context) }

    suspend fun refresh(context: Context) {
        val result = withContext(Dispatchers.IO) {
            val store = MediaPilotAccountStore(context)
            try { store.hasRootAccount() to store.listAccounts() } finally { store.close() }
        }
        rootExists = result.first
        accounts = result.second
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        try {
            refresh(context)
            val token = if (keepSignedIn) withContext(Dispatchers.IO) { sessionStore.read() } else null
            if (token != null) {
                val restored = withContext(Dispatchers.IO) {
                    val store = MediaPilotAccountStore(context)
                    try { store.resolveSession(token)?.account } finally { store.close() }
                }
                if (restored != null) currentAccount = restored else withContext(Dispatchers.IO) { sessionStore.clear() }
            }
        } catch (e: Exception) {
            message = e.message ?: "Could not load account status."
        }
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Accounts", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text(
            "Local account setup and access management. Account actions are stored on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (rootExists == null) {
            Text("Loading account database…")
        } else if (currentAccount == null) {
            if (rootExists == false) {
                Text("Create the first Root account", style = MaterialTheme.typography.titleLarge)
                Text(
                    "This is a one-time setup. Choose a password of at least 4 characters. No default account or password is created.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(username, { username = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Root username") })
                OutlinedTextField(displayName, { displayName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Display name") })
                OutlinedTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password (4+ characters)") }, visualTransformation = PasswordVisualTransformation())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = keepSignedIn, onCheckedChange = { keepSignedIn = it })
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Keep me signed in on this device")
                        Text("Stay signed in until you sign out. Turn off on shared devices.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Button(
                    enabled = !busy && username.isNotBlank() && displayName.isNotBlank() && password.length >= 4,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true
                        message = null
                        val secret = password.toCharArray()
                        scope.launch {
                            try {
                                val created = withContext(Dispatchers.IO) {
                                    val store = MediaPilotAccountStore(context)
                                    try {
                                        val account = store.enrollInitialRoot(username, displayName, secret)
                                        if (keepSignedIn) {
                                            val (_, token) = store.createSession(account.id)
                                            sessionStore.save(token)
                                        } else {
                                            sessionStore.clear()
                                        }
                                        account
                                    } finally { store.close(); secret.fill('\u0000') }
                                }
                                currentAccount = created
                                password = ""
                                refresh(context)
                                message = "Root account created. Keep the password safe."
                            } catch (e: Exception) {
                                message = e.message ?: "Root enrollment failed."
                            } finally { busy = false }
                        }
                    }
                ) { Text(if (busy) "Creating…" else "Create Root account") }
            } else {
                Text("Root sign-in", style = MaterialTheme.typography.titleLarge)
                OutlinedTextField(username, { username = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Username") })
                OutlinedTextField(password, { password = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = keepSignedIn, onCheckedChange = { keepSignedIn = it })
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Keep me signed in on this device")
                        Text("Stay signed in until you sign out. Turn off on shared devices.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Button(
                    enabled = !busy && username.isNotBlank() && password.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        busy = true
                        message = null
                        val secret = password.toCharArray()
                        scope.launch {
                            try {
                                val account = withContext(Dispatchers.IO) {
                                    val store = MediaPilotAccountStore(context)
                                    try {
                                        val account = store.authenticate(username, secret)
                                        if (account != null && keepSignedIn) {
                                            val (_, token) = store.createSession(account.id)
                                            sessionStore.save(token)
                                        } else if (!keepSignedIn) {
                                            sessionStore.clear()
                                        }
                                        account
                                    } finally { store.close(); secret.fill('\u0000') }
                                }
                                if (account == null) message = "Username or password is incorrect, or the account is disabled."
                                else {
                                    currentAccount = account
                                    password = ""
                                    refresh(context)
                                    message = "Signed in as " + account.role.name.replace('_', ' ') + "."
                                }
                            } catch (e: Exception) { message = e.message ?: "Sign-in failed." }
                            finally { busy = false }
                        }
                    }
                ) { Text(if (busy) "Signing in…" else "Sign in") }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Signed in: ${currentAccount?.displayName}", fontWeight = FontWeight.SemiBold)
                    Text(currentAccount?.role?.name?.replace('_', ' ') ?: "Signed in", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                TextButton(onClick = {
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                sessionStore.read()?.let { token ->
                                    val store = MediaPilotAccountStore(context)
                                    try { store.revokeSession(token) } finally { store.close() }
                                }
                                sessionStore.clear()
                            }
                            currentAccount = null
                            accounts = emptyList()
                            message = "Signed out."
                        } catch (e: Exception) { message = e.message ?: "Could not sign out." }
                        finally { busy = false }
                    }
                }) { Text("Sign out") }
            }
            if (currentAccount?.role != MediaPilotRole.ROOT) {
                Text("Your account is active. User and server administration are available only to Root.", style = MaterialTheme.typography.bodyMedium)
            } else {
            Text("Create user", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(newUsername, { newUsername = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Username") })
            OutlinedTextField(newDisplayName, { newDisplayName = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Display name") })
            OutlinedTextField(newPassword, { newPassword = it }, modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password (12+ characters)") }, visualTransformation = PasswordVisualTransformation())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selectedRole == MediaPilotRole.NORMAL_USER, { selectedRole = MediaPilotRole.NORMAL_USER }, label = { Text("Normal") })
                FilterChip(selectedRole == MediaPilotRole.RESTRICTED_USER, { selectedRole = MediaPilotRole.RESTRICTED_USER; newUserNsfw = false }, label = { Text("Restricted") })
            }
            if (selectedRole == MediaPilotRole.NORMAL_USER) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Allow NSFW access", modifier = Modifier.weight(1f))
                    Switch(checked = newUserNsfw, onCheckedChange = { newUserNsfw = it })
                }
            } else {
                Text("Restricted users are always blocked from NSFW media.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(
                enabled = !busy && newUsername.isNotBlank() && newDisplayName.isNotBlank() && newPassword.length >= 4,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    busy = true
                    message = null
                    val secret = newPassword.toCharArray()
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                val store = MediaPilotAccountStore(context)
                                try { store.createAccount(newUsername, newDisplayName, selectedRole, secret, newUserNsfw) }
                                finally { store.close(); secret.fill('\u0000') }
                            }
                            newUsername = ""; newDisplayName = ""; newPassword = ""; newUserNsfw = false
                            refresh(context)
                            message = "User account created."
                        } catch (e: Exception) { message = e.message ?: "Could not create account." }
                        finally { busy = false }
                    }
                }
            ) { Text(if (busy) "Creating…" else "Create user") }

            Text("Existing accounts", style = MaterialTheme.typography.titleLarge)
            if (accounts.isEmpty()) Text("No accounts found.")
            accounts.forEach { account ->
                Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(account.displayName, fontWeight = FontWeight.SemiBold)
                        Text("@${account.username} · ${account.role.name.replace('_', ' ')}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (account.role == MediaPilotRole.ROOT) {
                            Text(if (account.enabled) "Root · enabled" else "Root · disabled", color = MaterialTheme.colorScheme.primary)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { pendingDelete = account }, enabled = !busy) {
                                    Text("Delete user", color = MaterialTheme.colorScheme.error)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (account.enabled) "Enabled" else "Disabled", modifier = Modifier.weight(1f))
                                Switch(
                                    checked = account.enabled,
                                    onCheckedChange = { enabled ->
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    val store = MediaPilotAccountStore(context)
                                                    try { store.updateAccountAccess(account.id, enabled, account.nsfwAllowed) } finally { store.close() }
                                                }
                                                refresh(context)
                                                message = if (enabled) "Account enabled." else "Account disabled and sessions revoked."
                                            } catch (e: Exception) { message = e.message ?: "Could not update account." }
                                        }
                                    }
                                )
                            }
                            if (account.role == MediaPilotRole.NORMAL_USER) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("NSFW access", modifier = Modifier.weight(1f))
                                    Switch(
                                        checked = account.nsfwAllowed,
                                        onCheckedChange = { allowed ->
                                            scope.launch {
                                                try {
                                                    withContext(Dispatchers.IO) {
                                                        val store = MediaPilotAccountStore(context)
                                                        try { store.updateAccountAccess(account.id, account.enabled, allowed) } finally { store.close() }
                                                    }
                                                    refresh(context)
                                                    message = if (allowed) "NSFW access enabled." else "NSFW access disabled."
                                                } catch (e: Exception) { message = e.message ?: "Could not update NSFW permission." }
                                            }
                                        }
                                    )
                                }
                            } else {
                                Text("NSFW access: always blocked", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
            }
        }
        pendingDelete?.let { account ->
            AlertDialog(
                onDismissRequest = { if (!busy) pendingDelete = null },
                title = { Text("Delete ${account.displayName}?") },
                text = { Text("This permanently deletes the account and revokes its sessions. Its ownership of shared downloads and wanted items will be removed, but files and resources owned by other users will be kept.") },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        busy = true
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    val store = MediaPilotAccountStore(context)
                                    val ownership = app.mediapilot.server.MediaPilotResourceOwnershipStore(context)
                                    try {
                                        ownership.withResourceLock {
                                            ownership.removeAllForOwnerLocked(account.id)
                                            check(store.deleteUserAccount(account.id)) { "Account could not be deleted." }
                                        }
                                    } finally {
                                        ownership.close()
                                        store.close()
                                    }
                                }
                                pendingDelete = null
                                refresh(context)
                                message = "User account deleted. Other users' shared downloads and files were preserved."
                            } catch (e: Exception) {
                                message = e.message ?: "Could not delete account."
                            } finally { busy = false }
                        }
                    }) { Text("Delete permanently", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }, enabled = !busy) { Text("Cancel") }
                }
            )
        }
        message?.let {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text(it, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { scope.launch { try { refresh(context) } catch (e: Exception) { message = e.message } } }, modifier = Modifier.fillMaxWidth()) {
            Text("Refresh accounts")
        }
    }
}
