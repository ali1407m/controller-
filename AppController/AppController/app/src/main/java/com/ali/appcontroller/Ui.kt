package com.ali.appcontroller

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.os.UserManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun AppTheme(s: Store, content: @Composable () -> Unit) {
    themeVersion
    val dark = when (s.int("theme", 0)) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val accent = accents[s.int("accent", 0)].second
    val scheme = if (dark) darkColorScheme(primary = accent.second) else lightColorScheme(primary = accent.first)
    MaterialTheme(colorScheme = scheme) { Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding()) { content() } } }
}

@Composable
fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) =
    ElevatedCard(Modifier.fillMaxWidth().padding(vertical = 6.dp).animateContentSize(), shape = RoundedCornerShape(24.dp)) {
        Column(Modifier.padding(16.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); content() }
    }

@Composable
fun Input(label: String, value: String, secret: Boolean = false, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)

/** First run creates PIN + recovery code; later runs verify, or reset with the code. */
@Composable
fun PinGate(s: Store, done: () -> Unit) {
    val setup = remember { !s.p.contains("pin") }
    var recover by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    val newCode = remember { (1..12).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"[java.security.SecureRandom().nextInt(32)] }.joinToString("") }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text(if (setup) "Create a PIN" else "Enter PIN", style = MaterialTheme.typography.headlineMedium)
        if (setup) Text("Recovery code (write it down, shown only once): $newCode")
        if (recover) Input("Recovery code", code) { code = it.uppercase() }
        Input(if (setup || recover) "New PIN (4+ digits)" else "PIN", pin, true) { pin = it.filter(Char::isDigit) }
        Text(msg, color = MaterialTheme.colorScheme.error)
        Button({
            if (setup || recover) {
                if (pin.length < 4) msg = "PIN is too short"
                else if (recover && !s.check("code", code)) msg = "Wrong code, or locked for 1 minute"
                else { s.setSecret("pin", pin); if (setup) s.setSecret("code", newCode); done() }
            } else if (s.check("pin", pin)) done() else msg = "Wrong PIN, or locked for 1 minute"
        }) { Text("Continue") }
        if (!setup && !recover) TextButton({ recover = true; pin = "" }) { Text("Forgot PIN") }
    }
}

class MainActivity : ComponentActivity() {
    private var unlocked by mutableStateOf(false)
    val export = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let { u -> backup(this, u) } }
    val restore = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let { u -> restoreFrom(this, u) } }
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val s = Store(this)
        setContent { AppTheme(s) { if (unlocked) Main(this, s) else PinGate(s) { unlocked = true } } }
    }
    override fun onStop() { super.onStop(); unlocked = false }
}

class BlockActivity : ComponentActivity() {
    private var pkg by mutableStateOf("")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        pkg = intent.getStringExtra("pkg") ?: ""
        val s = Store(this)
        setContent { AppTheme(s) {
            var ask by remember { mutableStateOf(false) }
            BackHandler { home() }
            val mins = s.int("unlockMins", 5)
            if (ask) PinGate(s) {
                s.p.edit().putLong("until.$pkg", System.currentTimeMillis() + mins * 60_000L).apply()
                packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
                finish()
            } else Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                Text("This app is blocked", style = MaterialTheme.typography.headlineMedium)
                Text("Profile: ${s.active}")
                Button({ home() }) { Text("Go home") }
                TextButton({ ask = true }) { Text("Unlock for $mins min") }
            }
        } }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); pkg = i.getStringExtra("pkg") ?: pkg }
    private fun home() { startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }
}

@Composable
fun Main(a: ComponentActivity, s: Store) {
    var tab by remember { mutableIntStateOf(0) }
    var version by remember { mutableIntStateOf(0) }
    val pm = a.packageManager
    val apps = remember {
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }.distinctBy { it.first }
            .filter { it.first != a.packageName && it.first != "com.android.settings" }.sortedBy { it.second.lowercase() }
    }
    val tabs = listOf("Home" to Icons.Filled.Home, "Apps" to Icons.Filled.List, "Schedule" to Icons.Filled.DateRange, "Stats" to Icons.Filled.Info, "Settings" to Icons.Filled.Settings)
    Scaffold(bottomBar = { NavigationBar { tabs.forEachIndexed { i, t ->
        NavigationBarItem(tab == i, { tab = i }, { Icon(t.second, t.first) }, label = { Text(t.first) }) } } }) { pad ->
        Box(Modifier.padding(pad).padding(horizontal = 16.dp)) { key(version) {
            Crossfade(tab, label = "tab") { page -> when (page) {
                0 -> Home(s, apps.toMap(), usageToday(a)) { version++ }
                1 -> Apps(s, apps) { version++ }
                2 -> Schedule(s)
                3 -> Stats(a, apps.toMap())
                else -> Setup(a, s)
            } }
        } }
    }
}

fun mins(ms: Long) = "${ms / 3_600_000}h ${ms / 60_000 % 60}m"

@Composable
fun Home(s: Store, names: Map<String, String>, use: Map<String, Long>, changed: () -> Unit) {
    var name by remember { mutableStateOf("") }
    val top = use.filterKeys { it in names }.entries.sortedByDescending { it.value }.take(8)
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Panel("Screen time today") {
            Text(mins(top.sumOf { it.value }.let { use.filterKeys { k -> k in names }.values.sum() }), style = MaterialTheme.typography.displaySmall)
            Text("${s.blocked.size} blocked · ${s.active} · " + if (s.inSchedule()) "restrictions on" else "outside schedule")
        }
        Panel("Most used") {
            if (top.isEmpty()) Text("No data. Grant Usage Access in Settings.")
            top.forEach { u ->
                val lim = s.int(s.key("lim.${u.key}"), 0)
                Text("${names[u.key]}: ${mins(u.value)}" + if (lim > 0) " (${maxOf(0, lim - u.value / 60_000)}m left)" else "")
                LinearProgressIndicator(progress = { u.value.toFloat() / top.first().value.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
            }
        }
        Profiles(s, changed)
    }
}

@Composable
fun Apps(s: Store, apps: List<Pair<String, String>>, changed: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var blocked by remember { mutableStateOf(s.blocked) }
    var edit by remember { mutableStateOf<Pair<String, String>?>(null) }
    Column {
        Input("Search apps", query) { query = it }
        LazyColumn { items(apps.filter { it.second.contains(query, true) }, key = { it.first }) { app ->
            val lim = s.int(s.key("lim.${app.first}"), 0)
            ListItem(headlineContent = { Text(app.second) },
                supportingContent = { TextButton({ edit = app }) { Text(if (lim > 0) "Rules · limit $lim min/day" else "Rules") } },
                trailingContent = { Switch(app.first in blocked, { on -> blocked = if (on) blocked + app.first else blocked - app.first; s.blocked = blocked }) })
        } }
    }
    edit?.let { app ->
        var limit by remember { mutableStateOf(s.int(s.key("lim.${app.first}"), 0).toString()) }
        var hours by remember { mutableStateOf(s.p.getString(s.key("h.${app.first}"), "")!!) }
        var now by remember { mutableStateOf("") }
        var msg by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { edit = null }, title = { Text(app.second) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Input("Daily limit in minutes (0 = none)", limit) { limit = it.filter(Char::isDigit).take(4) }
                Input("Own hours, e.g. 22:00-07:00 (blank = profile)", hours) { hours = it }
                Input("Block now for minutes (optional)", now) { now = it.filter(Char::isDigit).take(4) }
                Text("Own hours apply when the app's switch is on.")
                Text(msg, color = MaterialTheme.colorScheme.error)
            } },
            confirmButton = { TextButton({
                if (hours.isNotBlank() && ranges(hours) == null) msg = "Invalid hours" else {
                    val e = s.p.edit().putInt(s.key("lim.${app.first}"), limit.toIntOrNull() ?: 0)
                    if (hours.isBlank()) e.remove(s.key("h.${app.first}")) else e.putString(s.key("h.${app.first}"), hours)
                    now.toIntOrNull()?.let {
                        e.putLong("timed.${app.first}", System.currentTimeMillis() + it * 60_000L).remove("until.${app.first}")
                    }
                    e.apply(); edit = null; changed()
                }
            }) { Text("Save") } })
    }
}

@Composable
fun Schedule(s: Store) = Column(Modifier.verticalScroll(rememberScrollState())) {
    Text("Blocking hours for ${s.active}. Separate several ranges with commas, e.g. 09:00-12:00, 18:00-22:00")
    listOf("Weekdays" to "0", "Weekends" to "1").forEach { (label, d) -> Panel(label) {
        var text by remember { mutableStateOf(s.hours(d)) }
        var msg by remember { mutableStateOf("") }
        Input("Hours", text) { text = it; msg = "" }
        Button({ msg = if (ranges(text) == null) "Invalid format" else { s.p.edit().putString(s.key("w$d"), text).apply(); "Saved" } }) { Text("Save") }
        Text(msg)
    } }
}

@Composable
fun Setup(a: ComponentActivity, s: Store) {
    val dpm = a.getSystemService(DevicePolicyManager::class.java)
    val admin = ComponentName(a, Admin::class.java)
    val owner = dpm.isDeviceOwnerApp(a.packageName)
    var protect by remember { mutableStateOf(owner && dpm.isUninstallBlocked(admin, a.packageName)) }
    var noInstall by remember { mutableStateOf(owner && dpm.getUserRestrictions(admin).getBoolean(UserManager.DISALLOW_INSTALL_APPS)) }
    var unlock by remember { mutableStateOf(s.int("unlockMins", 5).toString()) }
    var pin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Panel("Permissions") {
            Text("Accessibility: detects the open app so it can be blocked.")
            Button({ a.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Open Accessibility") }
            Text("Usage Access: needed for screen time and daily limits.")
            Button({ a.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Open Usage Access") }
        }
        Panel("Uninstall and install protection") {
            Text(if (owner) "Device Owner active." else "Needs Device Owner (see README). Without it Android lets anyone uninstall this app.")
            Text("Block uninstall of App Controller")
            Switch(protect, { dpm.setUninstallBlocked(admin, a.packageName, it); protect = it }, enabled = owner)
            Text("Block new app installs")
            Switch(noInstall, {
                if (it) dpm.addUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS)
                else dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS)
                noInstall = it
            }, enabled = owner)
            if (owner) OutlinedButton({
                dpm.setUninstallBlocked(admin, a.packageName, false)
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS)
                @Suppress("DEPRECATION") dpm.clearDeviceOwnerApp(a.packageName)
                a.recreate()
            }) { Text("Remove Device Owner") }
        }
        Panel("Temporary unlock") {
            Input("Minutes", unlock) { unlock = it.filter(Char::isDigit).take(3); s.put("unlockMins", unlock.toIntOrNull() ?: 5) }
        }
        Extras(a as MainActivity, s)
        Panel("Change PIN") {
            Input("New PIN (4+ digits)", pin, true) { pin = it.filter(Char::isDigit) }
            Button({ msg = if (pin.length < 4) "Too short" else { s.setSecret("pin", pin); pin = ""; "PIN changed" } }) { Text("Change") }
            Text(msg)
        }
    }
}
