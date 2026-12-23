package com.ali.appcontroller

import android.accessibilityservice.AccessibilityService
import android.app.admin.DeviceAdminReceiver
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class Admin : DeviceAdminReceiver()

class Store(val context: Context) {
    val p = context.getSharedPreferences("store", Context.MODE_PRIVATE)
    var active: String
        get() = p.getString("active", "Study")!!
        set(v) = p.edit().putString("active", v).apply()
    var profiles: Set<String>
        get() = p.getStringSet("profiles", setOf("Study", "Work", "Sleep", "Custom"))!!.toSet()
        set(v) = p.edit().putStringSet("profiles", v).apply()
    fun key(k: String) = "$active.$k"
    var blocked: Set<String>
        get() = p.getStringSet(key("blocked"), emptySet())!!.toSet()
        set(v) = p.edit().putStringSet(key("blocked"), v).apply()
    fun int(k: String, d: Int) = p.getInt(k, d)
    fun put(k: String, v: Int) = p.edit().putInt(k, v).apply()

    private fun hash(s: String, salt: ByteArray) = Base64.encodeToString(
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(s.toCharArray(), salt, 120_000, 256)).encoded, Base64.NO_WRAP)

    fun setSecret(name: String, value: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        p.edit().putString(name, hash(value, salt))
            .putString("$name.salt", Base64.encodeToString(salt, Base64.NO_WRAP)).apply()
    }
    /** 5 wrong tries lock entry for one minute. */
    fun check(name: String, value: String): Boolean {
        if (System.currentTimeMillis() < p.getLong("lock", 0)) return false
        val salt = Base64.decode(p.getString("$name.salt", "")!!, Base64.NO_WRAP)
        val ok = salt.isNotEmpty() && hash(value, salt) == p.getString(name, null)
        val fails = if (ok) 0 else int("fails", 0) + 1
        put("fails", fails % 5)
        if (fails >= 5) p.edit().putLong("lock", System.currentTimeMillis() + 60_000).apply()
        return ok
    }

    fun hours(d: String) = p.getString(key("w$d"), "00:00-24:00")!!
    fun inSchedule(): Boolean = within(null)

    /** Null hours means the profile schedule for today. */
    fun within(custom: String?): Boolean {
        val c = Calendar.getInstance()
        val d = if (c.get(Calendar.DAY_OF_WEEK) in listOf(Calendar.SATURDAY, Calendar.SUNDAY)) "1" else "0"
        val now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return ranges(custom ?: hours(d))?.any { (s, e) -> if (s <= e) now >= s && now < e else now >= s || now < e } ?: false
    }

    fun shouldBlock(c: Context, pkg: String): Boolean {
        if (pkg == c.packageName || System.currentTimeMillis() < p.getLong("until.$pkg", 0)) return false
        if (System.currentTimeMillis() < p.getLong("timed.$pkg", 0)) return true
        if (pkg in blocked && within(p.getString(key("h.$pkg"), null))) return true
        val limit = int(key("lim.$pkg"), 0)
        return limit > 0 && (usageToday(c)[pkg] ?: 0L) >= limit * 60_000L
    }
}

/** "09:00-12:00, 18:00-22:00" to minute pairs, or null if invalid. */
fun ranges(text: String): List<Pair<Int, Int>>? {
    return text.split(",").map { part ->
    val m = Regex("\\s*(\\d{1,2}):([0-5]\\d)\\s*-\\s*(\\d{1,2}):([0-5]\\d)\\s*").matchEntire(part) ?: return null
    val (a, b, x, y) = m.destructured
    val from = a.toInt() * 60 + b.toInt(); val to = x.toInt() * 60 + y.toInt()
    if (from > 1440 || to > 1440) return null
    from to to
    }
}

fun midnight(daysAgo: Int): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, -daysAgo)
}.timeInMillis

fun usageToday(c: Context) = usage(c, midnight(0), System.currentTimeMillis())

/** Foreground milliseconds per package. Empty without Usage Access. */
fun usage(c: Context, start: Long, end: Long): Map<String, Long> {
    val events = c.getSystemService(UsageStatsManager::class.java).queryEvents(start, end)
    val open = HashMap<String, Long>(); val total = HashMap<String, Long>()
    val e = UsageEvents.Event()
    while (events.getNextEvent(e)) {
        if (e.eventType == 1) open[e.packageName] = e.timeStamp
        if (e.eventType == 2) open.remove(e.packageName)?.let { total[e.packageName] = (total[e.packageName] ?: 0) + e.timeStamp - it }
    }
    open.forEach { (k, v) -> total[k] = (total[k] ?: 0) + end - v }
    return total
}

class BlockService : AccessibilityService() {
    private var current = ""
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { alerts(this@BlockService, current); enforce(); handler.postDelayed(this, 15_000) }
    }
    override fun onServiceConnected() { handler.post(tick) }
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        val keyboards = getSystemService(InputMethodManager::class.java).enabledInputMethodList.map { it.packageName }
        if (pkg == "com.android.systemui" || pkg in keyboards) return
        current = pkg
        enforce()
    }
    private fun enforce() {
        // Settings is never blocked, so the owner can always recover.
        if (current.isEmpty() || current == "com.android.settings") return
        if (Store(this).shouldBlock(this, current)) startActivity(
            Intent(this, BlockActivity::class.java).putExtra("pkg", current).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    override fun onInterrupt() {}
    override fun onDestroy() { handler.removeCallbacks(tick); super.onDestroy() }
}
