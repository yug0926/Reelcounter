package com.reelmeter

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView

/**
 * Watches which app is on screen. While Instagram Reels or YouTube Shorts are open,
 * adds one second per second to today's total and shows it in a small pill drawn
 * over everything, next to the front camera.
 */
class ReelService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var pill: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var lastX = Int.MIN_VALUE
    private var lastY = Int.MIN_VALUE

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { step() }
    }

    private val tick = object : Runnable {
        override fun run() {
            try { step() } catch (_: Exception) { }
            handler.postDelayed(this, 1000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        })
        addPill()
        handler.post(tick)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* polled once a second in step() */ }
    override fun onInterrupt() { }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) { }
        pill?.let { try { wm?.removeView(it) } catch (_: Exception) { } }
        pill = null
        super.onDestroy()
    }

    private fun step() {
        val p = Store.prefs(this)
        val power = getSystemService(POWER_SERVICE) as PowerManager
        val root = if (power.isInteractive) rootInActiveWindow else null
        val pkg = root?.packageName?.toString()
        val app = when (pkg) { Store.IG_PKG -> Store.IG; Store.YT_PKG -> Store.YT; else -> null }

        val watching = app != null && root != null && (Store.wholeApp(p) || isReels(root, pkg!!))
        if (watching) Store.add(p, app!!, 1)

        val show = power.isInteractive && (Store.alwaysShow(p) || app != null || pkg == packageName)
        updatePill(show, watching)
    }

    // ---- Reel / Shorts detection (view ids of the players; apps rename these sometimes) ----

    private val igIds = listOf("clips_viewer_view_pager", "clips_viewer_pager", "clips_video_container", "clips_media_component")
    private val ytIds = listOf("reel_recycler", "reel_player_page_container", "reel_watch_player", "reel_progress_bar")
    private val igHints = listOf("clips_viewer", "clips_video")
    private val ytHints = listOf("reel_player", "reel_watch", "reel_recycler", "shorts_player")

    private fun isReels(root: AccessibilityNodeInfo, pkg: String): Boolean {
        val ids = if (pkg == Store.IG_PKG) igIds else ytIds
        for (id in ids) {
            val found = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id")
            if (found.any { it.isVisibleToUser }) return true
        }
        return scan(root, if (pkg == Store.IG_PKG) igHints else ytHints, intArrayOf(600))
    }

    private fun scan(n: AccessibilityNodeInfo?, hints: List<String>, budget: IntArray): Boolean {
        if (n == null || budget[0]-- <= 0) return false
        val id = n.viewIdResourceName
        if (id != null && n.isVisibleToUser && hints.any { id.contains(it) }) return true
        for (i in 0 until n.childCount) if (scan(n.getChild(i), hints, budget)) return true
        return false
    }

    // ---- The pill next to the camera ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun addPill() {
        val tv = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 11f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            fontFeatureSettings = "tnum"
            setPadding(dp(9), dp(2), dp(9), dp(2))
            visibility = View.GONE
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        try { wm?.addView(tv, lp); pill = tv; params = lp } catch (_: Exception) { }
    }

    private fun updatePill(show: Boolean, watching: Boolean) {
        val tv = pill ?: return
        val lp = params ?: return
        val p = Store.prefs(this)

        val x = Store.x(p); val y = Store.y(p)
        if (x != lastX || y != lastY) {
            lp.x = dp(x); lp.y = dp(y); lastX = x; lastY = y
            try { wm?.updateViewLayout(tv, lp) } catch (_: Exception) { }
        }

        if (!show) { tv.visibility = View.GONE; return }
        val total = Store.today(p)
        val limit = Store.limitMin(p) * 60L
        val over = limit > 0 && total >= limit
        tv.text = (if (watching) "▶ " else "❚❚ ") + Store.clock(total)
        tv.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (over) Color.parseColor("#E53935") else Color.parseColor("#E6000000"))
        }
        tv.alpha = if (watching || over) 1f else 0.75f
        tv.visibility = View.VISIBLE
    }
}
