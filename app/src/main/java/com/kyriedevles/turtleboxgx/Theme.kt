package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Region
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.content.Context
import android.view.View
import android.view.ViewOutlineProvider

/**
 * The "pink planes" look: charcoal planes, metallic pink fills, cut corners and slanted tabs.
 * Colours live here so the whole app can be re-skinned from one place.
 */
object Theme {
    val ground = Color.parseColor("#161616")
    val plane = Color.parseColor("#1d1d20")
    val plane2 = Color.parseColor("#242427")
    val plane3 = Color.parseColor("#2d2d31")
    val pink = Color.parseColor("#ff6bb3")
    val hot = Color.parseColor("#ff4f9d")
    val crimson = Color.parseColor("#c4165f")
    val deep = Color.parseColor("#7a0b3a")
    val text = Color.parseColor("#f4eaf0")
    val label = Color.parseColor("#c9bcc4")
    val muted = Color.parseColor("#a89aa3")
    val onPink = Color.parseColor("#2b0a1a")
    val nav = Color.parseColor("#121214")

    /** True while the wallpaper is on: planes turn partly see-through so it shows behind them. */
    var glass = false
    private const val GLASS = 0.80f

    fun glassed(c: Int, opaque: Boolean): Int =
        if (glass && !opaque && (c == plane || c == plane2 || c == plane3)) Color.argb((255 * GLASS).toInt(), Color.red(c), Color.green(c), Color.blue(c)) else c

    /** The nav bar colour, see-through when the wallpaper is on. */
    fun navColor(): Int = if (glass) Color.argb(220, 18, 18, 20) else nav
    val glow = Color.parseColor("#ff4f9d")

    /** Light pink to crimson, the metallic fill of anything switched on. */
    val metal = intArrayOf(Color.parseColor("#ff9bd0"), hot, crimson)

    /** A field or button box: dark fill, gradient hairline edge, top-right corner cut. */
    /** A control sitting inside a card: darker and flat, so it never reads as a box inside a box. */
    /** A flat bar that holds a joined group of buttons, with a thin shadow so it lifts off the card. */
    fun bar(cut: Float, edgePx: Float, shadow: Float) = CutDrawable(intArrayOf(ground), cutTR = cut, border = edgePx, shadow = shadow)

    fun inset(cut: Float, edgePx: Float) = CutDrawable(intArrayOf(ground), cutTR = cut, border = 0f, shadow = 0f)

    fun field(cut: Float, edgePx: Float, shadow: Float = 0f) = CutDrawable(intArrayOf(plane2), cutTR = cut, border = edgePx, shadow = shadow)

    /** A choice button: octagon with the pink gradient edge when off, metallic pink fill when on. */
    fun choice(on: Boolean, cut: Float, edgePx: Float, shadow: Float) =
        if (on) CutDrawable(metal, cutTR = cut, shadow = shadow) else CutDrawable(intArrayOf(plane2), cutTR = cut, border = edgePx, shadow = shadow)

    /** A segment inside a joined choice bar: octagon fill when chosen, nothing when not. */
    fun segment(on: Boolean, cut: Float): Drawable? = if (on) CutDrawable(metal, cutTR = cut) else null

    /** A selected option pill or switched-on cell: metallic pink fill. */
    fun on(cut: Float = 0f, slant: Float = 0f, shadow: Float = 0f) = CutDrawable(metal, cutTR = cut, slant = slant, shadow = shadow)

    /** An unselected option pill or switched-off cell. */
    fun off(cut: Float = 0f, slant: Float = 0f, shadow: Float = 0f) = CutDrawable(intArrayOf(plane3), cutTR = cut, slant = slant, shadow = shadow)

    /** The dialog plane: dark with the metallic strip on top and the top-right corner cut. */
    fun dialog(cut: Float, stripPx: Float, notchPx: Float = 0f) = CutDrawable(intArrayOf(plane), cutTR = cut, strip = stripPx, opaque = true, notch = notchPx)

    /** Frames a dialog like the edit menus: charcoal plane, metallic strip, cut corner, spaced-caps title, cut-corner buttons. */
    fun styleDialog(activity: android.app.Activity, dlg: android.app.AlertDialog, docked: Boolean = false) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        // A docked menu (drag to resize) has a gap in its top strip with a double chevron in it.
        dlg.window?.setBackgroundDrawable(dialog(dp(22).toFloat(), dp(4).toFloat(), if (docked) dp(52).toFloat() else 0f))
        dlg.findViewById<android.widget.TextView>(activity.resources.getIdentifier("alertTitle", "id", "android"))?.apply {
            setTextColor(hot)
            isAllCaps = true
            letterSpacing = 0.12f
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        }
        // Less room above and below the title.
        dlg.findViewById<View>(activity.resources.getIdentifier("title_template", "id", "android"))?.let { t ->
            t.setPadding(t.paddingLeft, dp(if (docked) 14 else 12), t.paddingRight, dp(4))
        }
        fun cutButton(b: android.widget.Button?, on: Boolean) {
            b ?: return
            b.stateListAnimator = null
            b.letterSpacing = 0.1f
            b.setTextColor(if (on) onPink else text)
            b.background = if (on) on(cut = dp(10).toFloat(), shadow = dp(6).toFloat()) else off(cut = dp(10).toFloat(), shadow = dp(6).toFloat())
            b.minHeight = dp(40)
            b.minimumHeight = dp(40)
            b.setPadding(dp(22), 0, dp(22), 0)
            (b.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { it.leftMargin = dp(8); it.rightMargin = dp(8) }
            var p = b.parent
            repeat(2) { (p as? android.view.ViewGroup)?.let { g -> unclip(g) }; p = p?.parent }
        }
        if (docked) {
            // Docked menus: CLOSE and SAVE sit on a slim plate beside the title; the bottom buttons go.
            val pos = dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
            val neg = dlg.getButton(android.app.AlertDialog.BUTTON_NEGATIVE)
            val tt = dlg.findViewById<android.view.ViewGroup>(activity.resources.getIdentifier("title_template", "id", "android"))
            if (pos != null && tt is android.widget.LinearLayout && tt.findViewWithTag<View>("plate") == null) {
                tt.orientation = android.widget.LinearLayout.HORIZONTAL
                tt.gravity = android.view.Gravity.CENTER_VERTICAL
                dlg.findViewById<View>(activity.resources.getIdentifier("alertTitle", "id", "android"))?.let { t ->
                    t.layoutParams = android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                val plate = actionPlate(activity, neg?.let { b -> { b.performClick(); Unit } }, { pos.performClick() })
                plate.tag = "plate"
                tt.addView(plate, android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { leftMargin = dp(8) })
                tt.setPadding(tt.paddingLeft, tt.paddingTop, dp(16), tt.paddingBottom)
                (tt.parent as? android.view.ViewGroup)?.let { unclip(it) }
                dlg.findViewById<View>(activity.resources.getIdentifier("buttonPanel", "id", "android"))?.visibility = View.GONE
                return
            }
        }
        cutButton(dlg.getButton(android.app.AlertDialog.BUTTON_POSITIVE), true)
        cutButton(dlg.getButton(android.app.AlertDialog.BUTTON_NEGATIVE), false)
        cutButton(dlg.getButton(android.app.AlertDialog.BUTTON_NEUTRAL), false)
    }

    /**
     * The slim black plate with a pink gradient line along its bottom that holds CLOSE and SAVE at the top right
     * of a panel: SAVE keeps the changes, CLOSE leaves without them. [onCancel] null leaves one button, CLOSE, for
     * panels whose changes apply as they are made (nothing to save).
     */
    fun actionPlate(ctx: android.content.Context, onCancel: (() -> Unit)?, onDone: () -> Unit): android.widget.LinearLayout {
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        fun label(t: String, c: Int, click: () -> Unit) = android.widget.TextView(ctx).apply {
            text = t
            setTextColor(c)
            letterSpacing = 0.12f
            gravity = android.view.Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { click() }
        }
        return android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            // Same plate as the template pill: dark octagon with the pink gradient edge.
            background = field(dp(10).toFloat(), dp(1).toFloat().coerceAtLeast(1f) * 1.5f, dp(5).toFloat())
            // Only the row it sits in lets the shadow out: unclipping further up would let a panel's list scroll over its header.
            post { (parent as? android.view.ViewGroup)?.let { unclip(it) } }
            val lp = { android.widget.LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)) }
            if (onCancel != null) {
                addView(label("CLOSE", muted, onCancel), lp())
                addView(View(ctx).apply { setBackgroundColor(Color.argb(110, 255, 107, 179)) }, android.widget.LinearLayout.LayoutParams(dp(1), dp(14)))
                addView(label("SAVE", hot, onDone), lp())
            } else {
                addView(label("CLOSE", hot, onDone), lp())
            }
        }
    }

    /** The top bar: the dock turned upside down, with the metallic strip along its bottom edge and a cut bottom-right corner. */
    fun header(cut: Float, stripPx: Float, shadow: Float) =
        CutDrawable(intArrayOf(plane), cutBR = cut, strip = stripPx, stripBottom = true, shadow = shadow)

    /** A slanted tab with the same pink edge as the fields. */
    fun chip(slant: Float, edgePx: Float, shadow: Float) = CutDrawable(intArrayOf(plane2), slant = slant, border = edgePx, shadow = shadow)

    /** A card plane for the Layouts and Sets pages: cut corner, bar down the left edge. `lit` marks the chosen one. */
    fun card(cut: Float, shadow: Float, bar: Float, lit: Boolean = false, opaque: Boolean = false) =
        CutDrawable(intArrayOf(if (lit) plane2 else plane), cutTR = cut, leftBar = bar, shadow = shadow, border = if (lit) 2f else 0f, opaque = opaque)

    /** The edit dock: plane with the strip on top and the top-left corner cut; its shadow falls upward. */
    fun dock(cut: Float, stripPx: Float, shadow: Float) =
        CutDrawable(intArrayOf(plane), cutTL = cut, strip = stripPx, shadow = shadow, shadowUp = true)

    /** A dock tile. Tiles added by a template get a steadier, brighter edge. */
    fun tile(cut: Float, edgePx: Float, shadow: Float, steady: Boolean) =
        CutDrawable(intArrayOf(plane2), cutTR = cut, border = edgePx, shadow = shadow, steadyEdge = steady)

    /** Turns off child clipping through a view tree so shadows can spill past a view's edge. Scroll views keep clipping. */
    /** Android only pushes the flag down to children that exist when it changes, so flip it on and off to reach every child. */
    fun unclip(g: android.view.ViewGroup) { g.clipChildren = true; g.clipChildren = false; g.clipToPadding = false }

    fun noClip(v: View) {
        if (v is android.view.ViewGroup) {
            if (v !is android.widget.ScrollView && v !is android.widget.HorizontalScrollView) unclip(v)
            for (i in 0 until v.childCount) noClip(v.getChildAt(i))
        }
    }

    /** Raises a view so it casts a shadow with a pink tint. Shapes with cut corners need Android 11 or newer; older phones just skip it. */
    fun lift(v: View, d: CutDrawable, elevationPx: Float) {
        if (Build.VERSION.SDK_INT < 30) return
        v.elevation = elevationPx
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                if (view.width > 0 && view.height > 0) outline.setConvexPath(d.pathFor(view.width.toFloat(), view.height.toFloat()))
            }
        }
        v.outlineSpotShadowColor = Color.BLACK
        v.outlineAmbientShadowColor = Color.argb(255, 255, 79, 157)
    }
}

/** A flat shape with one or two cut corners, or slanted sides, filled solid or with the metallic gradient. */
class CutDrawable(
    private val colors: IntArray,
    private val cutTR: Float = 0f,
    private val cutTL: Float = 0f,
    private val slant: Float = 0f,
    private val border: Float = 0f,
    private val strip: Float = 0f,
    private val shadow: Float = 0f,
    private val leftBar: Float = 0f,
    private val shadowUp: Boolean = false,
    private val steadyEdge: Boolean = false,
    private val opaque: Boolean = false,
    private val cutBR: Float = 0f,
    private val stripBottom: Boolean = false,
    /** Width of a gap cut into the middle of the top strip, with a double up-chevron in it (0 = none). */
    private val notch: Float = 0f,
) : Drawable() {
    private var shadowBmp: Bitmap? = null
    private var shadowPad = 0

    override fun onBoundsChange(b: android.graphics.Rect) {
        shadowBmp = null
    }

    /** A black glow: soft dark blurred copies of the shape centred on it. Drawn outside the view's own bounds. */
    private fun makeShadow(w: Int, h: Int): Bitmap {
        val pad = (shadow * 3f).toInt()
        shadowPad = pad
        val bmp = Bitmap.createBitmap(w + 2 * pad, h + 2 * pad, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val path = pathFor(w.toFloat(), h.toFloat())
        // Black glow: no offset, so the dark halo sits evenly around every edge (the dock leans a little upward).
        val lean = if (shadowUp) -shadow * 0.3f else 0f
        p.color = Color.argb(190, 0, 0, 0)
        p.maskFilter = BlurMaskFilter(shadow * 2.2f, BlurMaskFilter.Blur.NORMAL)
        c.save(); c.translate(pad.toFloat(), pad + lean); c.drawPath(path, p); c.restore()
        p.color = Color.argb(235, 0, 0, 0)
        p.maskFilter = BlurMaskFilter(shadow * 0.9f, BlurMaskFilter.Blur.NORMAL)
        c.save(); c.translate(pad.toFloat(), pad + lean); c.drawPath(path, p); c.restore()
        return bmp
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    fun pathFor(w: Float, h: Float, inset: Float = 0f): Path {
        val l = inset
        val t = inset
        val r = w - inset
        val b = h - inset
        val k = inset * 0.586f
        return Path().apply {
            if (slant > 0f) {
                moveTo(l + slant, t); lineTo(r, t); lineTo(r - slant, b); lineTo(l, b)
            } else {
                // Octagon: any cut size cuts all four corners.
                val cu = maxOf(cutTL, cutTR, cutBR)
                val q = if (cu > 0f) maxOf(cu - k, 0f) else 0f
                if (q > 0f) {
                    moveTo(l, t + q); lineTo(l + q, t); lineTo(r - q, t); lineTo(r, t + q)
                    lineTo(r, b - q); lineTo(r - q, b); lineTo(l + q, b); lineTo(l, b - q)
                } else {
                    moveTo(l, t); lineTo(r, t); lineTo(r, b); lineTo(l, b)
                }
            }
            close()
        }
    }

    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        c.save()
        c.translate(bounds.left.toFloat(), bounds.top.toFloat())
        if (shadow > 0f) {
            val sb = shadowBmp ?: makeShadow(w.toInt(), h.toInt()).also { shadowBmp = it }
            c.save()
            c.clipPath(pathFor(w, h), Region.Op.DIFFERENCE)
            c.drawBitmap(sb, -shadowPad.toFloat(), -shadowPad.toFloat(), null)
            c.restore()
        }
        if (border > 0f) {
            edge.shader = if (steadyEdge) null else LinearGradient(0f, 0f, w, h, intArrayOf(
                Color.argb(235, 255, 107, 179), Color.argb(46, 255, 107, 179), Color.argb(110, 255, 107, 179),
            ), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            if (steadyEdge) edge.color = Color.argb(200, 255, 79, 157)
            c.drawPath(pathFor(w, h), edge)
        }
        val body = pathFor(w, h, border)
        fill.shader = if (colors.size > 1) LinearGradient(0f, 0f, w, h, colors, null, Shader.TileMode.CLAMP) else null
        if (colors.size == 1) fill.color = Theme.glassed(colors[0], opaque)
        c.drawPath(body, fill)
        if (strip > 0f) {
            bar.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(
                Theme.deep, Color.parseColor("#ff5fa8"), Theme.crimson, Theme.deep,
            ), floatArrayOf(0f, 0.3f, 0.6f, 1f), Shader.TileMode.CLAMP)
            c.save()
            c.clipPath(body)
            if (stripBottom) c.drawRect(0f, h - strip, w, h, bar) else c.drawRect(0f, 0f, w, strip, bar)
            c.restore()
            if (notch > 0f && !stripBottom) {
                // The strip stops for the handle: a gap in the plane's colour, the double chevron inside it.
                c.save()
                c.clipPath(body)
                fill.shader = null
                fill.color = Theme.glassed(colors[0], opaque)
                val cx = w / 2f
                c.drawRect(cx - notch / 2f, 0f, cx + notch / 2f, strip + 1f, fill)
                // Two wide, flat chevrons level with the bar.
                val cw = notch * 0.64f
                val ch = notch * 0.07f
                val gapY = notch * 0.085f
                val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = notch * 0.045f
                    strokeCap = Paint.Cap.BUTT
                    strokeJoin = Paint.Join.MITER
                    color = Color.parseColor("#ff3fa0")
                }
                var y = sp.strokeWidth * 0.6f
                repeat(2) {
                    val path = Path().apply {
                        moveTo(cx - cw / 2f, y + ch); lineTo(cx, y); lineTo(cx + cw / 2f, y + ch)
                    }
                    c.drawPath(path, sp)
                    y += gapY
                }
                c.restore()
            }
        }
        if (leftBar > 0f) {
            bar.shader = LinearGradient(0f, 0f, 0f, h, Color.parseColor("#ff5fa8"), Theme.deep, Shader.TileMode.CLAMP)
            c.save()
            c.clipPath(body)
            c.drawRect(0f, 0f, leftBar, h, bar)
            c.restore()
        }
        c.restore()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** The diagonal metallic bands in the top-right corner, drawn behind the top bar. */
class BandsView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sh = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 0, 0, 0) }

    override fun onDraw(c: Canvas) {
        c.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        val d = resources.displayMetrics.density
        // x from the right edge (dp, on a 390 dp wide screen), centre y, thickness
        val bands = arrayOf(floatArrayOf(125f, -8f, 18f), floatArrayOf(86f, -8f, 11f), floatArrayOf(48f, -6f, 6f))
        for (b in bands) {
            val x = width - b[0] * d
            val y = b[1] * d
            val th = b[2] * d
            c.save()
            c.translate(x, y)
            c.rotate(28f)
            c.drawRect(0f, -th / 2f + 2f * d, 700f * d, th / 2f + 4f * d, sh)
            p.shader = LinearGradient(0f, -th / 2f, 0f, th / 2f, intArrayOf(
                Theme.deep, Color.parseColor("#ff5fa8"), Theme.crimson, Theme.deep,
            ), floatArrayOf(0f, 0.45f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, -th / 2f, 700f * d, th / 2f, p)
            c.restore()
        }
    }
}

/** Draws a picture scaled to cover the whole area, cropping the overflow, like a wallpaper. */
class CoverDrawable(private val bmp: android.graphics.Bitmap) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val src = android.graphics.Rect()

    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val k = maxOf(w / bmp.width, h / bmp.height)
        val sw = (w / k).toInt().coerceAtMost(bmp.width)
        val sh = (h / k).toInt().coerceAtMost(bmp.height)
        val sx = (bmp.width - sw) / 2
        val sy = (bmp.height - sh) / 2
        src.set(sx, sy, sx + sw, sy + sh)
        c.drawBitmap(bmp, src, bounds, paint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/** An AlertDialog builder whose dialogs come out in the new look. */
class ThemedBuilder(private val activity: android.app.Activity) :
    android.app.AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert) {
    override fun show(): android.app.AlertDialog {
        val d = create()
        d.show()
        Theme.styleDialog(activity, d)
        return d
    }
}
