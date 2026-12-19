package com.reelmeter

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var p: SharedPreferences
    private lateinit var today: TextView
    private lateinit var split: TextView
    private lateinit var status: TextView
    private lateinit var turnOn: Button
    private lateinit var posLabel: TextView
    private lateinit var limitBtn: Button
    private lateinit var week: TextView
    private val h = Handler(Looper.getMainLooper())
    private val loop = object : Runnable {
        override fun run() { refresh(); h.postDelayed(this, 1000) }
    }
    private val limits = listOf(0, 20, 30, 50, 75, 100, 150, 200)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(size: Float, bold: Boolean = false, t: String = "") = TextView(this).apply {
        textSize = size
        text = t
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun btn(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p = Store.prefs(this)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(32))
        }

        col.addView(label(15f, t = "Reels and Shorts watched today"))
        today = label(48f, bold = true); col.addView(today)
        split = label(16f); col.addView(split)

        status = label(14f); col.addView(status)
        turnOn = btn("Turn on the tracker") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        col.addView(turnOn)

        col.addView(label(18f, bold = true, t = "Counter position"))
        posLabel = label(14f); col.addView(posLabel)
        col.addView(row(
            btn("◀") { nudge("cx", -2) }, btn("▶") { nudge("cx", 2) },
            btn("▲") { nudge("cy", -1) }, btn("▼") { nudge("cy", 1) },
        ))
        col.addView(btn("Put it back by the camera") { p.edit().remove("cx").remove("cy").apply() })

        col.addView(label(18f, bold = true, t = "Daily limit"))
        limitBtn = btn("") {
            val i = limits.indexOf(Store.limit(p))
            p.edit().putInt("reel_limit", limits[(i + 1) % limits.size]).apply()
        }
        col.addView(limitBtn)

        col.addView(Switch(this).apply {
            text = "Count every full-screen swipe in Instagram and YouTube (use this if Reels stop being counted)"
            isChecked = Store.wholeApp(p)
            setPadding(0, dp(10), 0, dp(10))
            setOnCheckedChangeListener { _, v -> p.edit().putBoolean("whole", v).apply() }
        })
        col.addView(Switch(this).apply {
            text = "Haptics"
            isChecked = Store.haptics(p)
            setPadding(0, dp(10), 0, dp(10))
            setOnCheckedChangeListener { _, v -> p.edit().putBoolean("haptics", v).apply() }
        })
        col.addView(Switch(this).apply {
            text = "Show the counter in every app"
            isChecked = Store.alwaysShow(p)
            setPadding(0, dp(10), 0, dp(10))
            setOnCheckedChangeListener { _, v -> p.edit().putBoolean("always", v).apply() }
        })

        col.addView(label(18f, bold = true, t = "Last 7 days"))
        week = label(15f); col.addView(week)

        col.addView(btn("Reset today") { Store.resetToday(p) })

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() { super.onResume(); h.post(loop) }
    override fun onPause() { h.removeCallbacks(loop); super.onPause() }

    private fun nudge(key: String, by: Int) {
        val cur = if (key == "cx") Store.x(p) else Store.y(p)
        val next = if (key == "cx") (cur + by).coerceIn(-200, 200) else (cur + by).coerceIn(0, 80)
        p.edit().putInt(key, next).apply()
    }

    private fun serviceOn(): Boolean {
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { it.startsWith("$packageName/") }
    }

    private fun refresh() {
        val ig = Store.get(p, Store.IG); val yt = Store.get(p, Store.YT)
        today.text = (ig + yt).toString()
        split.text = "Instagram $ig  ·  YouTube Shorts $yt"

        val on = serviceOn()
        status.text = if (on) "Tracker is on. The counter shows beside the camera in Instagram and YouTube."
        else "Tracker is off. Turn on ReelMeter under Installed apps (or Downloaded apps) in Accessibility."
        turnOn.visibility = if (on) View.GONE else View.VISIBLE

        posLabel.text = "You can see it at the top now. ${Store.x(p)} dp from centre, ${Store.y(p)} dp from top."
        val lim = Store.limit(p)
        limitBtn.text = if (lim == 0) "Off (tap to change)" else "$lim reels, the counter turns red after that (tap to change)"

        val fmt = SimpleDateFormat("EEE d MMM", Locale.getDefault())
        week.text = (0 until 7).joinToString("\n") { d ->
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -d) }
            val a = Store.get(p, Store.IG, d); val b = Store.get(p, Store.YT, d)
            val name = if (d == 0) "Today" else fmt.format(cal.time)
            "$name   ${a + b} reels   (IG $a · YT $b)"
        }
    }
}
