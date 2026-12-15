package com.ravijol1.ibuprofen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.graphics.luminance
import com.ravijol1.ibuprofen.ui.theme.AppPalette
import com.ravijol1.ibuprofen.ui.theme.currentScheme
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.Role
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
    palette: AppPalette, onPaletteChange: (AppPalette) -> Unit,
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
    var invalidUrl by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val snackbar = LocalNotices.current
    LaunchedEffect(message, snackbar) { message?.let { snackbar?.showSnackbar(it); message = null } }
    BriefNotice(remindersError)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { ScreenTitle("Settings") }
        item { SectionLabel("General") }
        item {
            ExpandRow("Appearance", appearanceExpanded, if (appearanceExpanded) "" else "${palette.label} · $themeMode") {
                appearanceExpanded = !appearanceExpanded
            }
            if (appearanceExpanded) AppearanceOptions(themeMode, onThemeChange, palette, onPaletteChange)
        }
        item {
            ListItem(modifier = Modifier.toggleable(reminders, enabled = child != null || reminders,
                role = Role.Switch, onValueChange = onRemindersChange),
                headlineContent = { Text("Lesson reminders") }, supportingContent = {
                Text(when {
                    child != null -> "5 minutes before class · ${child.displayName ?: child.className ?: "Selected student"}"
                    reminders -> "Paused until you sign in and choose a student"
                    else -> "Sign in and choose a student first"
                })
            }, trailingContent = { Switch(reminders, null, enabled = child != null || reminders) })
            if (reminders && child != null && !notificationsAllowed)
                TextButton(onClick = onOpenNotificationSettings) { Text("Allow lesson notifications") }
            if (reminders && child != null && !exactAlarmsAllowed)
                TextButton(onClick = onAllowPreciseReminders) { Text("Allow precise reminders") }
        }

        item {
            ListItem(modifier = Modifier.toggleable(updates.enabled, role = Role.Switch, onValueChange = updates.setEnabled),
                headlineContent = { Text("Check for updates") }, supportingContent = {
                if (updates.enabled) Text(updates.status)
            }, trailingContent = { Switch(updates.enabled, null) })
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
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(draftEnabled, role = Role.Switch) {
                            draftEnabled = it
                            invalidUrl = false
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Text("Enable proxy", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Switch(draftEnabled, null)
                        }
                        Text("Only public timetables use the proxy. Your account connects directly to eAsistent.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (draftEnabled) OutlinedTextField(draftUrl, { draftUrl = it; invalidUrl = false },
                            label = { Text("Proxy URL") }, placeholder = { Text("https://your-server") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                            isError = invalidUrl, supportingText = if (invalidUrl) ({
                                Text("Enter a valid address starting with http:// or https://")
                            }) else null, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            val url = if (draftEnabled) draftUrl.trim() else proxyUrl
                            if (draftEnabled && NetworkProvider.getProxyApi(url) == null) {
                                invalidUrl = true
                            } else {
                                onProxySave(draftEnabled, url)
                                advanced = false
                                message = "Connection saved."
                            }
                        }, enabled = draftEnabled != proxyEnabled || (draftEnabled && draftUrl.trim() != proxyUrl),
                            modifier = Modifier.fillMaxWidth()) { Text(if (draftEnabled) "Save connection" else "Disable proxy") }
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
        text = { Text("Saved timetables, student profiles, grades and absences will need to download again. Your login, preferences and lesson reminders will stay on this device.") },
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

@Composable
private fun AppearanceOptions(mode: String, onMode: (String) -> Unit,
    palette: AppPalette, onPalette: (AppPalette) -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val modes = listOf("System", "Light", "Dark")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        modes.forEachIndexed { index, label ->
            SegmentedButton(selected = mode == label, onClick = { onMode(label) },
                shape = SegmentedButtonDefaults.itemShape(index, modes.size)) { Text(label) }
        }
    }
    ListItem(modifier = Modifier.clickable { choosing = true },
        headlineContent = { Text("Color theme") },
        supportingContent = { Text(palette.label) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaletteSample(MaterialTheme.colorScheme)
                Icon(painterResource(R.drawable.ic_next), "Choose color theme")
            }
        })
    if (choosing) {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = (palette.ordinal - 2).coerceAtLeast(0))
        AlertDialog(onDismissRequest = { choosing = false }, title = { Text("Color theme") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().selectableGroup(), state = listState) {
                    items(AppPalette.entries, key = { it.name }) { option ->
                        val selected = option == palette
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .selectable(selected, role = Role.RadioButton) { onPalette(option) },
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            RadioButton(selected, onClick = null)
                            Text(option.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            PaletteSample(option.currentScheme(dark))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text("Done") } })
    }
}

@Composable
private fun PaletteSample(scheme: ColorScheme) {
    Row(Modifier.background(scheme.surfaceContainer, CircleShape).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        listOf(scheme.primary, scheme.secondary, scheme.tertiary).forEach {
            Spacer(Modifier.size(14.dp).background(it, CircleShape))
        }
    }
}
