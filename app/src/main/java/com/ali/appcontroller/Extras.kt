package com.ali.appcontroller

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

var themeVersion by mutableIntStateOf(0)
val accents = listOf(
    "Indigo" to (Color(0xFF3949AB) to Color(0xFF9DB4FF)),
    "Green" to (Color(0xFF2E7D32) to Color(0xFF81C784)),
    "Orange" to (Color(0xFFBF5B00) to Color(0xFFFFB74D)))
val alertTypes = listOf("limit" to "Limit approaching", "reached" to "Limit reached",
    "schedule" to "Scheduled blocking started", "unlock" to "Temporary access ending", "profile" to "Profile activated")

fun notify(c: Context, type: String, text: String) {
    if (!Store(c).p.getBoolean("n.$type", true)) return
    val nm = c.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("alerts", "Alerts", NotificationManager.IMPORTANCE_DEFAULT))
    nm.notify((type + text).hashCode(), android.app.Notification.Builder(c, "alerts")
        .setSmallIcon(android.R.drawable.ic_lock_lock).setContentTitle("App Controller").setContentText(text).build())
}

private val sent = HashSet<String>()
private var wasOn: Boolean? = null

/** Called by the service every 15 seconds. */
fun alerts(c: Context, pkg: String) {
    val s = Store(c)
    val on = s.inSchedule() && s.blocked.isNotEmpty()
    if (on && wasOn == false) notify(c, "schedule", "Blocking is now active (${s.active})")
    wasOn = on
    if (pkg.isEmpty()) return
    val name = runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    val until = s.p.getLong("until.$pkg", 0)
    if (until - System.currentTimeMillis() in 1..60_000 && sent.add("u$until")) notify(c, "unlock", "Access to $name ends in under a minute")
    val limit = s.int(s.key("lim.$pkg"), 0)
    if (limit == 0) return
    val used = (usageToday(c)[pkg] ?: 0L) / 60_000
    val day = "${midnight(0)}.${s.active}.$pkg"
    if (used >= limit) { if (sent.add("r$day")) notify(c, "reached", "Daily limit reached for $name") }
    else if (used * 5 >= limit * 4 && sent.add("a$day")) notify(c, "limit", "${limit - used} min left for $name")
}

@Composable
fun Stats(c: Context, names: Map<String, String>) {
    val days = remember { (0..6).map { d ->
        val end = if (d == 0) System.currentTimeMillis() else midnight(d - 1)
        midnight(d) to usage(c, midnight(d), end).filterKeys { it in names }
    } }
    var selected by remember { mutableIntStateOf(0) }
    val max = days.maxOf { it.second.values.sum() }.coerceAtLeast(1)
    val format = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Panel("Last 7 days (tap a day)") {
            days.forEachIndexed { i, (start, use) ->
                TextButton({ selected = i }) { Text("${format.format(start)}  ${mins(use.values.sum())}") }
                LinearProgressIndicator(progress = { use.values.sum().toFloat() / max }, modifier = Modifier.fillMaxWidth())
            }
            Text("Weekly total: ${mins(days.sumOf { it.second.values.sum() })}")
        }
        Panel("Apps on ${format.format(days[selected].first)}") {
            days[selected].second.entries.sortedByDescending { it.value }.forEach { Text("${names[it.key]}: ${mins(it.value)}") }
        }
    }
}

@Composable
fun Profiles(s: Store, changed: () -> Unit) = Panel("Profiles") {
    var name by remember { mutableStateOf("") }
    fun copy(from: String, to: String) {
        val e = s.p.edit()
        s.p.all.filterKeys { it.startsWith("$from.") }.forEach { (k, v) ->
            val key = to + k.removePrefix(from)
            when (v) {
                is Int -> e.putInt(key, v)
                is String -> e.putString(key, v)
                is Set<*> -> e.putStringSet(key, v.map { it.toString() }.toSet())
            }
        }
        e.apply(); s.profiles = s.profiles + to
    }
    fun delete(p: String) {
        val e = s.p.edit(); s.p.all.keys.filter { it.startsWith("$p.") }.forEach { e.remove(it) }; e.apply()
        s.profiles = s.profiles - p
    }
    s.profiles.sorted().forEach { p -> Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(p == s.active, { s.active = p; notify(s.context, "profile", "$p activated"); changed() })
        Text(p, Modifier.weight(1f))
        if (p != s.active) TextButton({ delete(p); changed() }) { Text("Delete") }
    } }
    Input("Name for new, copy or rename", name) { name = it.replace(".", "") }
    val new = name.trim()
    val ok = new.isNotEmpty() && new !in s.profiles
    Row {
        TextButton({ s.profiles = s.profiles + new; s.active = new; changed() }, enabled = ok) { Text("Add") }
        TextButton({ copy(s.active, new); changed() }, enabled = ok) { Text("Duplicate") }
        TextButton({ val old = s.active; copy(old, new); s.active = new; delete(old); changed() }, enabled = ok) { Text("Rename") }
    }
}

@Composable
fun Extras(a: MainActivity, s: Store) {
    Panel("Notifications") {
        alertTypes.forEach { (type, label) ->
            var on by remember { mutableStateOf(s.p.getBoolean("n.$type", true)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f))
                Switch(on, { on = it; s.p.edit().putBoolean("n.$type", it).apply() })
            }
        }
    }
    Panel("Appearance") {
        Row { listOf("System", "Light", "Dark").forEachIndexed { i, t -> TextButton({ s.put("theme", i); themeVersion++ }) { Text(t) } } }
        Row { accents.forEachIndexed { i, t -> TextButton({ s.put("accent", i); themeVersion++ }) { Text(t.first) } } }
    }
    Panel("Backup and restore") {
        Row {
            TextButton({ a.export.launch("appcontroller-backup.json") }) { Text("Backup") }
            TextButton({ a.restore.launch(arrayOf("application/json")) }) { Text("Restore") }
        }
    }
    Panel("About") { Text("App Controller 1.0. Works offline; your data stays on this phone.") }
}

private fun secret(k: String) = k.startsWith("pin") || k.startsWith("code") || k.startsWith("until.") || k.startsWith("timed.") || k == "lock" || k == "fails"

fun backup(c: Context, uri: Uri) {
    val json = JSONObject()
    Store(c).p.all.filterKeys { !secret(it) }.forEach { (k, v) -> json.put(k, if (v is Set<*>) JSONArray(v.toList()) else v) }
    val ok = runCatching { c.contentResolver.openOutputStream(uri)!!.use { it.write(json.toString().toByteArray()) } }.isSuccess
    Toast.makeText(c, if (ok) "Backup saved" else "Backup failed", Toast.LENGTH_SHORT).show()
}

fun restoreFrom(c: Context, uri: Uri) {
    val ok = runCatching {
        val json = JSONObject(c.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
        val e = Store(c).p.edit()
        json.keys().forEach { k ->
            if (!secret(k)) when (val v = json.get(k)) {
                is Int -> e.putInt(k, v)
                is Boolean -> e.putBoolean(k, v)
                is String -> e.putString(k, v)
                is JSONArray -> e.putStringSet(k, (0 until v.length()).map { v.getString(it) }.toSet())
            }
        }
        e.apply()
    }.isSuccess
    Toast.makeText(c, if (ok) "Restored" else "Invalid backup file", Toast.LENGTH_SHORT).show()
}
