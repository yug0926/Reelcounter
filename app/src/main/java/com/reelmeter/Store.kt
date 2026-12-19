package com.reelmeter

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Number of reels watched per day and per app, plus the few settings. Stays on the phone. */
object Store {
    const val IG = "ig"
    const val YT = "yt"
    const val IG_PKG = "com.instagram.android"
    const val YT_PKG = "com.google.android.youtube"

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("reelmeter", Context.MODE_PRIVATE)

    fun dayKey(daysAgo: Int = 0): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
    }

    private fun key(app: String, daysAgo: Int = 0) = "${dayKey(daysAgo)}_count_$app"

    fun get(p: SharedPreferences, app: String, daysAgo: Int = 0): Long = p.getLong(key(app, daysAgo), 0L)
    fun day(p: SharedPreferences, daysAgo: Int = 0): Long = get(p, IG, daysAgo) + get(p, YT, daysAgo)
    fun today(p: SharedPreferences): Long = day(p)

    fun add(p: SharedPreferences, app: String, n: Long) {
        val k = key(app)
        p.edit().putLong(k, p.getLong(k, 0L) + n).apply()
    }

    fun resetToday(p: SharedPreferences) {
        p.edit().remove(key(IG)).remove(key(YT)).apply()
    }

    // settings
    fun x(p: SharedPreferences) = p.getInt("cx", 0)          // dp the camera spot sits off screen centre
    fun y(p: SharedPreferences) = p.getInt("cy", 6)          // dp from top edge
    fun haptics(p: SharedPreferences) = p.getBoolean("haptics", true)
    fun limit(p: SharedPreferences) = p.getInt("reel_limit", 50)
    fun wholeApp(p: SharedPreferences) = p.getBoolean("whole", false)
    fun alwaysShow(p: SharedPreferences) = p.getBoolean("always", false)
}
