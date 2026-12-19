package com.reelmeter

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Seconds watched per day and per app, plus the few settings. Stays on the phone. */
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

    fun get(p: SharedPreferences, app: String, daysAgo: Int = 0): Long = p.getLong("${dayKey(daysAgo)}_$app", 0L)
    fun today(p: SharedPreferences): Long = get(p, IG) + get(p, YT)

    fun add(p: SharedPreferences, app: String, sec: Long) {
        val k = "${dayKey()}_$app"
        p.edit().putLong(k, p.getLong(k, 0L) + sec).apply()
    }

    fun resetToday(p: SharedPreferences) {
        p.edit().remove("${dayKey()}_$IG").remove("${dayKey()}_$YT").apply()
    }

    // settings
    fun x(p: SharedPreferences) = p.getInt("x", 52)          // dp right of screen centre (camera)
    fun y(p: SharedPreferences) = p.getInt("y", 8)           // dp from top edge
    fun limitMin(p: SharedPreferences) = p.getInt("limit", 30)
    fun wholeApp(p: SharedPreferences) = p.getBoolean("whole", false)
    fun alwaysShow(p: SharedPreferences) = p.getBoolean("always", false)

    /** 4:07, 23:14, 1:05:12 */
    fun clock(sec: Long): String {
        val h = sec / 3600; val m = (sec % 3600) / 60; val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** 45s, 23m, 1h 05m */
    fun short(sec: Long): String {
        val h = sec / 3600; val m = (sec % 3600) / 60
        return when {
            h > 0 -> String.format(Locale.US, "%dh %02dm", h, m)
            m > 0 -> "${m}m"
            else -> "${sec}s"
        }
    }
}
