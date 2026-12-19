package com.reelmeter

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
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
 * Counts each new Instagram Reel / YouTube Short that comes on screen.
 *
 * How: when the full-screen player is swiped (a scroll event from a view that fills most
 * of the screen), wait for it to settle, then read the visible text of the reel (author,
 * caption, sound name...). If that "fingerprint" is new, it's a new reel: count +1.
 * Swiping back to a reel already seen today doesn't count it twice.
 */
class ReelService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var pill: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var lastX = Int.MIN_VALUE
    private var lastY = Int.MIN_VALUE

    private var inReels = false
    private var lastSig = 0
    private val seen = LinkedHashSet<Int>()
    private var seenDay = ""

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { step() }
    }

    private val tick = object : Runnable {
        override fun run() {
            try { step() } catch (_: Exception) { }
            handler.postDelayed(this, 1000)
        }
    }

    private val check = Runnable { try { checkReel() } catch (_: Exception) { } }
    private val settle = Runnable { try { settleSnapshot() } catch (_: Exception) { } }

    override fun onServiceConnected() {
        super.onServiceConnected()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
        })
        addPill()
        handler.post(tick)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null || e.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg != Store.IG_PKG && pkg != Store.YT_PKG) return
        val src = e.source ?: return
        val r = Rect()
        src.getBoundsInScreen(r)
        // Only the full-screen reel pager, not comment sheets or small lists.
        if (r.height() < resources.displayMetrics.heightPixels * 0.6) return
        scheduleCheck(800)
    }

    override fun onInterrupt() { }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) { }
        pill?.let { try { wm?.removeView(it) } catch (_: Exception) { } }
        pill = null
        super.onDestroy()
    }

    private fun scheduleCheck(ms: Long) {
        handler.removeCallbacks(check)
        handler.postDelayed(check, ms)
    }

    private fun appOf(pkg: String?) = when (pkg) { Store.IG_PKG -> Store.IG; Store.YT_PKG -> Store.YT; else -> null }

    /** Once a second: is a reel player open? Update the pill. */
    private fun step() {
        val p = Store.prefs(this)
        val power = getSystemService(POWER_SERVICE) as PowerManager
        val root = if (power.isInteractive) rootInActiveWindow else null
        val pkg = root?.packageName?.toString()
        val app = appOf(pkg)

        val nowReels = app != null && root != null && (Store.wholeApp(p) || isReels(root, pkg!!))
        if (nowReels && !inReels) scheduleCheck(800)   // just opened Reels: count the first one
        inReels = nowReels

        val show = power.isInteractive && (Store.alwaysShow(p) || app != null || pkg == packageName)
        updatePill(show, nowReels)
    }

    private fun checkReel() {
        val p = Store.prefs(this)
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString()
        val app = appOf(pkg) ?: return
        if (!Store.wholeApp(p) && !isReels(root, pkg!!)) return

        val day = Store.dayKey()
        if (day != seenDay) { seen.clear(); seenDay = day }

        val sig = signature(root)
        if (sig == 0 || sig == lastSig) return
        lastSig = sig
        if (!seen.add(sig)) return            // swiped back to one already counted
        trimSeen()
        Store.add(p, app, 1)
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, 1500)      // absorb text that loads a moment later
        step()
    }

    /** A moment after counting, remember the fully loaded fingerprint too. */
    private fun settleSnapshot() {
        val root = rootInActiveWindow ?: return
        if (appOf(root.packageName?.toString()) == null) return
        val sig = signature(root)
        if (sig != 0) { lastSig = sig; seen.add(sig); trimSeen() }
    }

    private fun trimSeen() {
        while (seen.size > 300) seen.remove(seen.first())
    }

    // ---- Fingerprint of the reel on screen ----

    private val countLike = Regex("^[\\d.,\\s]+[KkMmBb]?$")
    private val statLike = Regex(".*\\d.*\\b(like|likes|comment|comments|share|shares|view|views|repost|reposts|remix|second|seconds|minute|minutes)\\b.*", RegexOption.IGNORE_CASE)

    private fun signature(root: AccessibilityNodeInfo): Int {
        val parts = ArrayList<String>()
        collect(root, parts, intArrayOf(500))
        if (parts.isEmpty()) return 0
        return parts.distinct().sorted().joinToString("|").hashCode()
    }

    private fun collect(n: AccessibilityNodeInfo?, parts: MutableList<String>, budget: IntArray) {
        if (n == null || budget[0]-- <= 0) return
        if (!n.isVisibleToUser) return
        val t = (n.text ?: n.contentDescription)?.toString()?.trim()
        if (t != null && t.length in 3..300 && !countLike.matches(t) && !statLike.matches(t)) parts.add(t)
        for (i in 0 until n.childCount) collect(n.getChild(i), parts, budget)
    }

    // ---- Is the Reels / Shorts player open? (view ids; apps rename these sometimes) ----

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

    private fun updatePill(show: Boolean, active: Boolean) {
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
        val limit = Store.limit(p)
        val over = limit > 0 && total >= limit
        tv.text = if (total == 1L) "1 reel" else "$total reels"
        tv.background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (over) Color.parseColor("#E53935") else Color.parseColor("#E6000000"))
        }
        tv.alpha = if (active || over) 1f else 0.7f
        tv.visibility = View.VISIBLE
    }
}
