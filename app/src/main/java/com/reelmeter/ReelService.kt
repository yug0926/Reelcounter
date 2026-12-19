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
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Counts each new Instagram Reel / YouTube Short that comes on screen and shows the count
 * in a pill that wraps the front camera. Haptics on each count, warning pop-ups at the
 * daily limit and at twice the limit (50 and 100 by default).
 */
class ReelService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null

    private var pill: LinearLayout? = null
    private var pillBg: GradientDrawable? = null
    private var odo: OdometerView? = null
    private var word: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var lastX = Int.MIN_VALUE
    private var lastY = Int.MIN_VALUE
    private var shownCount = -1L
    private var lastApp = Store.IG

    private var popup: View? = null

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
        if (r.height() < resources.displayMetrics.heightPixels * 0.6) return   // only the full-screen pager
        scheduleCheck(250)
    }

    override fun onInterrupt() { }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) { }
        dismissPopup()
        pill?.let { try { wm?.removeView(it) } catch (_: Exception) { } }
        pill = null
        super.onDestroy()
    }

    private fun scheduleCheck(ms: Long) {
        handler.removeCallbacks(check)
        handler.postDelayed(check, ms)
    }

    private fun appOf(pkg: String?) = when (pkg) { Store.IG_PKG -> Store.IG; Store.YT_PKG -> Store.YT; else -> null }

    private fun step() {
        val p = Store.prefs(this)
        val power = getSystemService(POWER_SERVICE) as PowerManager
        val root = if (power.isInteractive) rootInActiveWindow else null
        val pkg = root?.packageName?.toString()
        val app = appOf(pkg)
        if (app != null) lastApp = app

        val nowReels = app != null && root != null && (Store.wholeApp(p) || isReels(root, pkg!!))
        if (nowReels && !inReels) scheduleCheck(250)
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
        if (!seen.add(sig)) return
        trimSeen()
        Store.add(p, app, 1)
        lastApp = app
        handler.removeCallbacks(settle)
        handler.postDelayed(settle, 1500)

        inReels = true
        updatePill(true, true)
        reactToCount(p, Store.today(p))
    }

    private fun reactToCount(p: android.content.SharedPreferences, total: Long) {
        val limit = Store.limit(p).toLong()
        if (limit > 0) {
            val day = Store.dayKey()
            if (total >= limit * 2 && !p.getBoolean("${day}_pop2", false)) {
                p.edit().putBoolean("${day}_pop2", true).putBoolean("${day}_pop1", true).apply()
                buzz(2); pulse(); showPopup(total, big = true); return
            }
            if (total >= limit && !p.getBoolean("${day}_pop1", false)) {
                p.edit().putBoolean("${day}_pop1", true).apply()
                buzz(2); pulse(); showPopup(total, big = false); return
            }
            if (total == (limit * 4 + 4) / 5) { buzz(1); pulse(); return }   // 80% of the limit
        }
        if (total % 10 == 0L) { buzz(1); pulse() } else buzz(0)
    }

    private fun settleSnapshot() {
        val root = rootInActiveWindow ?: return
        if (appOf(root.packageName?.toString()) == null) return
        val sig = signature(root)
        if (sig != 0) { lastSig = sig; seen.add(sig); trimSeen() }
    }

    private fun trimSeen() { while (seen.size > 300) seen.remove(seen.first()) }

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

    // ---- Is the Reels / Shorts player open? ----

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

    // ---- Haptics ----

    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else legacyVibrator()

    @Suppress("DEPRECATION")
    private fun legacyVibrator(): Vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator

    /** 0 = light tick, 1 = firm tap, 2 = double buzz */
    private fun buzz(kind: Int) {
        if (!Store.haptics(Store.prefs(this))) return
        try {
            val e = when (kind) {
                0 -> if (Build.VERSION.SDK_INT >= 29) VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
                     else VibrationEffect.createOneShot(12, 120)
                1 -> if (Build.VERSION.SDK_INT >= 29) VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
                     else VibrationEffect.createOneShot(30, 255)
                else -> VibrationEffect.createWaveform(longArrayOf(0, 45, 70, 45), -1)
            }
            vibrator().vibrate(e)
        } catch (_: Exception) { }
    }

    // ---- The pill around the camera ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun addPill() {
        val bg = GradientDrawable().apply { cornerRadius = dp(15).toFloat(); setColor(Color.BLACK) }
        val o = OdometerView(this).apply { setTextSizeSp(12f); setColor(Color.WHITE) }
        val w = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
        }
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            minimumHeight = dp(30)
            setPadding(dp(7), 0, dp(11), 0)
            visibility = View.GONE
            addView(View(context), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(7) })  // the camera sits here
            addView(o)
            addView(w, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4) })
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            dp(30),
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
        lp.gravity = Gravity.TOP or Gravity.START
        try { wm?.addView(l, lp); pill = l; pillBg = bg; odo = o; word = w; params = lp } catch (_: Exception) { }
    }

    private fun updatePill(show: Boolean, active: Boolean) {
        val l = pill ?: return
        val lp = params ?: return
        val p = Store.prefs(this)

        val x = Store.x(p); val y = Store.y(p)
        if (x != lastX || y != lastY) {
            // Put the camera spot (7 dp padding + 8 dp half circle) on the screen's centre line.
            lp.x = resources.displayMetrics.widthPixels / 2 - dp(15) + dp(x)
            lp.y = dp(y)
            lastX = x; lastY = y
            try { wm?.updateViewLayout(l, lp) } catch (_: Exception) { }
        }

        if (!show) { l.visibility = View.GONE; return }
        val total = Store.today(p)
        val limit = Store.limit(p)
        val over = limit > 0 && total >= limit
        val warn = limit > 0 && total * 5 >= limit * 4L

        val bg = when {
            over -> "#E24B4A"
            warn -> "#EF9F27"
            lastApp == Store.YT -> "#A32D2D"
            else -> "#993556"
        }
        val ink = if (warn && !over) Color.parseColor("#412402") else Color.WHITE
        pillBg?.setColor(Color.parseColor(bg))
        odo?.setColor(ink); odo?.setBold(over)
        word?.setTextColor(ink)
        word?.setTypeface(Typeface.create("sans-serif-medium", if (over) Typeface.BOLD else Typeface.NORMAL))
        word?.text = if (total == 1L) "reel" else "reels"
        odo?.setValue(total, animate = shownCount >= 0 && total > shownCount)
        shownCount = total
        l.alpha = if (active || warn) 1f else 0.6f
        l.visibility = View.VISIBLE
    }

    private fun pulse() {
        val l = pill ?: return
        l.animate().scaleX(1.08f).scaleY(1.08f).setDuration(110).withEndAction {
            l.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }.start()
    }

    // ---- Warning pop-up ----

    private fun showPopup(total: Long, big: Boolean) {
        if (popup != null) return
        val dim = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#8C000000")) }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(22), dp(20), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(Color.parseColor("#1F1F1F")) }
        }
        val mark = TextView(this).apply {
            text = "!"; textSize = 22f; gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (big) Color.WHITE else Color.parseColor("#412402"))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(if (big) "#E24B4A" else "#EF9F27")) }
        }
        val title = TextView(this).apply {
            text = "$total reels today"; textSize = 19f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD); setPadding(0, dp(12), 0, 0)
        }
        val body = TextView(this).apply {
            text = if (big) "That's a lot of scrolling. Your eyes and thumb deserve a break."
                   else "You've hit your daily limit. A short break?"
            textSize = 14f; setTextColor(Color.parseColor("#BBBBBB")); gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(14)); setLineSpacing(0f, 1.2f)
        }
        fun button(label: String, filled: Boolean, onTap: () -> Unit) = TextView(this).apply {
            text = label; textSize = 15f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (filled) Color.parseColor("#111111") else Color.parseColor("#BBBBBB"))
            if (filled) background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(Color.WHITE) }
            isClickable = true
            setOnClickListener { onTap() }
        }
        card.addView(mark, LinearLayout.LayoutParams(dp(44), dp(44)))
        card.addView(title)
        card.addView(body)
        card.addView(button("Take rest", true) {
            dismissPopup()
            performGlobalAction(GLOBAL_ACTION_HOME)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        card.addView(button("I don't care", false) { dismissPopup() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(4) })

        val cardW = minOf(dp(320), (resources.displayMetrics.widthPixels * 0.84).toInt())
        dim.addView(card, FrameLayout.LayoutParams(cardW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        try {
            wm?.addView(dim, lp)
            popup = dim
            card.scaleX = 0.92f; card.scaleY = 0.92f; card.alpha = 0f
            card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200).start()
        } catch (_: Exception) { }
    }

    private fun dismissPopup() {
        popup?.let { try { wm?.removeView(it) } catch (_: Exception) { } }
        popup = null
    }
}
