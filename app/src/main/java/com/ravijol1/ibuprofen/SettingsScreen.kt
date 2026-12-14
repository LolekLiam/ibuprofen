package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.ravijol1.ibuprofen.data.ChildProfile
import com.ravijol1.ibuprofen.data.NetworkProvider
import com.ravijol1.ibuprofen.data.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun SettingsScreen(tokens: TokenStore, reminders: Boolean, remindersError: String?, child: ChildProfile?,
    proxyEnabled: Boolean, proxyUrl: String, exactAlarmsAllowed: Boolean, notificationsAllowed: Boolean,
    onAllowPreciseReminders: () -> Unit, onOpenNotificationSettings: () -> Unit,
    onRemindersChange: (Boolean) -> Unit,
    themeMode: String, onThemeChange: (String) -> Unit, updates: UpdateUi,
    onProxySave: (Boolean, String) -> Unit) {
    var appearanceExpanded by rememberSaveable { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    var admin by rememberSaveable { mutableStateOf(false) }
    var licenses by rememberSaveable { mutableStateOf(false) }
    var license by remember { mutableStateOf<Int?>(null) }
    license?.let { resource ->
        val body = remember(resource) { context.resources.openRawResource(resource).bufferedReader().use { it.readText() } }
        AlertDialog(onDismissRequest = { license = null },
            title = { Text(if (resource == R.raw.app_license) "Ibuprofen" else "Google Material Symbols") },
            text = { Text(body, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
            confirmButton = { TextButton(onClick = { license = null }) { Text("Close") } })
    }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var draftEnabled by rememberSaveable(proxyEnabled) { mutableStateOf(proxyEnabled) }
    var draftUrl by rememberSaveable(proxyUrl) { mutableStateOf(proxyUrl) }
    var message by remember { mutableStateOf<String?>(null) }
    val snackbar = LocalNotices.current
    LaunchedEffect(message, snackbar) { message?.let { snackbar?.showSnackbar(it); message = null } }
    BriefNotice(remindersError)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { ScreenTitle("Settings") }
        item { SectionLabel("General") }
        item {
            ExpandRow("Appearance", appearanceExpanded, themeMode) { appearanceExpanded = !appearanceExpanded }
            if (appearanceExpanded) listOf("System", "Light", "Dark").forEach { mode ->
                Row(Modifier.fillMaxWidth().selectable(selected = themeMode == mode, role = androidx.compose.ui.semantics.Role.RadioButton,
                    onClick = { onThemeChange(mode) }).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = themeMode == mode, onClick = null)
                    Text(mode, Modifier.padding(start = 12.dp))
                }
            }
        }
        item {
            ListItem(headlineContent = { Text("Lesson reminders") }, supportingContent = {
                Text(when {
                    child != null -> "5 minutes before class · ${child.displayName ?: child.className ?: "Selected student"}"
                    reminders -> "Paused until you sign in and choose a student"
                    else -> "Sign in and choose a student first"
                })
            }, trailingContent = { Switch(reminders, onRemindersChange, enabled = child != null || reminders) })
            if (reminders && child != null && !notificationsAllowed)
                TextButton(onClick = onOpenNotificationSettings) { Text("Allow lesson notifications") }
            if (reminders && child != null && !exactAlarmsAllowed)
                TextButton(onClick = onAllowPreciseReminders) { Text("Allow precise reminders") }
        }

        item {
            ListItem(headlineContent = { Text("Check for updates") }, supportingContent = {
                if (updates.enabled) Text(updates.status)
            }, trailingContent = { Switch(updates.enabled, updates.setEnabled) })
            if (updates.enabled) TextButton(onClick = updates.checkNow, enabled = !updates.checking) {
                Text(if (updates.checking) "Checking…" else "Check now")
            }
        }
        item { SectionLabel("Storage") }
        item { CacheCard(tokens) }
        item { SectionLabel("Advanced") }
        item { ExpandRow("Proxy connection", advanced, if (proxyEnabled) "On" else "Off") { advanced = !advanced } }
        if (advanced) {
            item {
                Card {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("Proxy connection", style = MaterialTheme.typography.titleMedium)
                        Text("Use your self-hosted server for public timetable caching. Your personal eAsistent account connects directly to eAsistent.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Enable proxy", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Switch(draftEnabled, { draftEnabled = it })
                        }
                        OutlinedTextField(draftUrl, { draftUrl = it }, label = { Text("Proxy URL") }, placeholder = { Text("https://your-server") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            if (draftEnabled && NetworkProvider.getProxyApi(draftUrl) == null) {
                                message = "Enter a valid proxy URL."
                            } else { onProxySave(draftEnabled, draftUrl.trim()); message = "Settings saved." }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Save connection") }
                    }
                }
            }
        }
        if (proxyEnabled) {
            item { ExpandRow("Server administration", admin) { admin = !admin } }
            if (admin) item { AdminServerPanel(proxyUrl, onConfigure = { advanced = true }) }
        }
        item { SectionLabel("About") }
        item { ListItem(headlineContent = { Text("Version") }, trailingContent = { Text(version) }) }
        item { SettingsLink("GitHub") { uri.openUri("https://github.com/LolekLiam/ibuprofen") } }
        item { ExpandRow("Licenses", licenses) { licenses = !licenses } }
        if (licenses) {
            item { SettingsLink("Ibuprofen · AGPL-3.0") { license = R.raw.app_license } }
            item { SettingsLink("Google Material Symbols · Apache 2.0") { license = R.raw.material_symbols_license } }
        }
    }
}

@Composable
private fun SectionLabel(label: String) {
    Text(label, Modifier.padding(start = 12.dp, top = 14.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun SettingsLink(label: String, click: () -> Unit) {
    Surface(onClick = click) {
        ListItem(headlineContent = { Text(label) }, trailingContent = { Icon(painterResource(R.drawable.ic_next), null) })
    }
}

@Composable
private fun CacheCard(tokens: TokenStore) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var bytes by remember { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf(false) }
    suspend fun measure() {
        bytes = withContext(Dispatchers.IO) { tokens.cacheBytes() + NetworkProvider.repository.diskBytes() }
    }
    LaunchedEffect(tokens) { measure() }
    Surface {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Offline data", style = MaterialTheme.typography.titleMedium)
                Text(bytes?.let { android.text.format.Formatter.formatFileSize(context, it) } ?: "Calculating…",
                    style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { confirm = true }, enabled = (bytes ?: 0L) > 0) { Text("Clear cache") }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Clear offline data?") },
        text = { Text("Saved timetables, student profiles and grades will need to download again. Your login, preferences and lesson reminders will stay on this device.") },
        confirmButton = { TextButton(onClick = {
            confirm = false
            bytes = null
            scope.launch {
                withContext(Dispatchers.IO) { tokens.clearCache(); NetworkProvider.repository.clearSaved() }
                measure()
            }
        }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}
