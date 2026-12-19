package com.reelmeter

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.ceil

/** A number whose changed digits roll up like a car's odometer. */
class OdometerView(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }
    private var from = ""
    private var to = "0"
    private var progress = 1f
    private var anim: ValueAnimator? = null

    fun setColor(c: Int) { if (paint.color != c) { paint.color = c; invalidate() } }

    fun setTextSizeSp(sp: Float) {
        paint.textSize = sp * resources.displayMetrics.scaledDensity
        requestLayout()
    }

    fun setBold(b: Boolean) {
        val tf = Typeface.create("sans-serif-medium", if (b) Typeface.BOLD else Typeface.NORMAL)
        if (paint.typeface != tf) { paint.typeface = tf; requestLayout(); invalidate() }
    }

    fun setValue(v: Long, animate: Boolean) {
        val s = v.toString()
        if (s == to && progress >= 1f) return
        anim?.cancel()
        val grew = s.length != to.length
        from = if (animate) to else s
        to = s
        if (grew) requestLayout()
        if (!animate) { progress = 1f; invalidate(); return }
        progress = 0f
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            interpolator = PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
            addUpdateListener { progress = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun digitW() = paint.measureText("0")
    private fun lineH(): Float { val fm = paint.fontMetrics; return fm.descent - fm.ascent }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(ceil(digitW() * to.length).toInt(), ceil(lineH()).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = digitW()
        val h = height.toFloat()
        val n = to.length
        val old = from.padStart(n, ' ').takeLast(n)
        val fm = paint.fontMetrics
        val baseY = h / 2 - (fm.ascent + fm.descent) / 2
        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), h)
        for (i in 0 until n) {
            val x = w * i + w / 2
            val nd = to[i]; val od = old[i]
            if (od == nd || progress >= 1f) {
                canvas.drawText(nd.toString(), x, baseY, paint)
            } else {
                canvas.drawText(od.toString(), x, baseY - progress * h, paint)
                canvas.drawText(nd.toString(), x, baseY + (1 - progress) * h, paint)
            }
        }
        canvas.restore()
    }
}
