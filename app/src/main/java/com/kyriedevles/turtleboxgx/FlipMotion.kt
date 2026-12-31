package com.kyriedevles.turtleboxgx

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.Interpolator
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The turning of a double-sided card on screen. [angle] is in degrees from the side shown when the turning began:
 * 0 is that side, 180 the other one. [done] is told whether it came to rest on the other side.
 */
class FlipMotion(private val redraw: () -> Unit, private val done: (turned: Boolean) -> Unit) {
    class Setup(val other: Bitmap, val style: String, val drag: Boolean, val free: Boolean, val random: Boolean, val swap: Boolean, val revolutions: Int, val time: Int)

    var angle = 0f
        private set
    private var anim: ValueAnimator? = null
    var spinning = false
        private set

    val moving: Boolean get() = angle != 0f || anim != null

    fun stop() {
        val a = anim ?: return
        anim = null
        spinning = false
        a.removeAllListeners()
        a.cancel()
    }

    fun reset() {
        stop()
        angle = 0f
    }

    fun dragTo(degrees: Float) {
        angle = degrees
        redraw()
    }

    /** The button: over to the next side. */
    fun flipOnce(time: Int) = run(((angle / 180f).roundToInt() + 1) * 180f, time.toLong(), AccelerateDecelerateInterpolator())

    /**
     * The finger let go, turning at [speed] degrees per ms. A flick carries the card on to the side it is heading
     * for, or with [free] keeps it spinning ([random] adds chance to where it stops); a slow release settles on the
     * nearer side. With [swap] a flick ends on the side opposite the one facing at [from], where the touch began. With [revolutions]
     * a spin makes that many full turns, however hard the flick.
     */
    fun release(speed: Float, free: Boolean, random: Boolean, swap: Boolean, revolutions: Int, from: Float, time: Int) {
        val flick = abs(speed) > FLICK
        if (flick && free) return spin(speed, random, swap, revolutions, (from / 180f).roundToInt())
        val half = angle / 180f
        val to = if (!flick) half.roundToInt() else if (speed > 0f) ceil(half).toInt() else floor(half).toInt()
        settle(to * 180f, time)
    }

    fun settle(time: Int) = settle((angle / 180f).roundToInt() * 180f, time)

    private fun settle(to: Float, time: Int) {
        val ms = (time * minOf(1f, abs(to - angle) / 180f)).toLong().coerceAtLeast(160L)
        run(to, ms, Interpolator { k -> 1f - (1f - k) * (1f - k) * (1f - k) })
    }

    private fun spin(speed: Float, random: Boolean, swap: Boolean, revolutions: Int, side: Int) {
        val v = (abs(speed) * 1.4f).coerceIn(0.6f, 3f)
        val extra = if (random) Math.random().toFloat() * 4f else 0f
        // Without chance, the harder the flick the more half turns.
        val halves = maxOf(if (random) 2 else 1, (v * (if (random) 3f else 4f) + extra).roundToInt())
        val direction = if (speed > 0f) 1 else -1
        val leaving = if (swap) side else null
        val end = if (revolutions > 0) {
            // Counted from the side flicked from; a random spin may add the half turn that changes sides.
            val half = if (random && Math.random() < 0.5) 1 else 0
            landing(side, revolutions * 2 + half, direction, leaving)
        } else {
            landing((angle / 180f).roundToInt(), halves, direction, leaving)
        }
        val to = end * 180f
        val ms = (4f * abs(to - angle) / v).toLong().coerceAtMost(if (revolutions > 3) 10000L else 6000L)
        // Starts at the finger's speed and slows to a stop.
        run(to, ms, Interpolator { k -> 1f - (1f - k) * (1f - k) * (1f - k) * (1f - k) })
        spinning = anim != null
    }

    private fun run(to: Float, ms: Long, curve: Interpolator) {
        stop()
        val a = ValueAnimator.ofFloat(angle, to)
        a.duration = ms
        a.interpolator = curve
        a.addUpdateListener {
            angle = it.animatedValue as Float
            redraw()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                anim = null
                spinning = false
                val turned = Math.floorMod((to / 180f).roundToInt(), 2) == 1
                angle = 0f
                done(turned)
                redraw()
            }
        })
        anim = a
        a.start()
    }

    internal companion object {
        /** Degrees per ms of turning that counts as a flick. */
        private const val FLICK = 0.3f

        /**
         * Where a spin ends, in half turns: [halves] on from [at] going [direction] (1 or -1). With [leaving], the
         * half turn of the side flicked from, one more is added if needed so the other side ends up facing.
         */
        fun landing(at: Int, halves: Int, direction: Int, leaving: Int?): Int {
            val to = at + direction * halves
            return if (leaving != null && Math.floorMod(to - leaving, 2) == 0) to + direction else to
        }
    }
}
