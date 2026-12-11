package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Photoshop's Color Picker as a dialog: the colour square, hue bar, swatches and hex box of [ColorPickerView], with the
 * colours picked last shown on top. Each change goes to [onLive] at once (so the card shows it); Apply keeps it,
 * Cancel puts [initial] back. With [allowNone], "None" gives null (for example "use the box's colour").
 */
object ColorDialog {
    private const val PREFS = "colors"
    private const val KEY = "recent"
    private const val MAX = 12

    private fun recent(a: Activity): List<String> =
        a.getSharedPreferences(PREFS, 0).getString(KEY, "")!!.split(' ').filter { com.kyriedevles.turtleboxgx.text.parseHexColor(it) != null }

    private fun remember(a: Activity, hex: String) {
        val l = (listOf(hex.lowercase()) + recent(a).filter { it != hex.lowercase() }).take(MAX)
        a.getSharedPreferences(PREFS, 0).edit().putString(KEY, l.joinToString(" ")).apply()
    }

    fun show(
        activity: Activity,
        title: String,
        initial: String?,
        allowNone: Boolean = false,
        onLive: ((String) -> Unit)? = null,
        onDone: (String?) -> Unit,
    ) {
        fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()
        val start = initial?.let { com.kyriedevles.turtleboxgx.text.parseHexColor(it) } ?: Color.BLACK
        var picked = hex(start)
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(6), dp(18), dp(4)) }
        lateinit var cp: ColorPickerView
        val rec = recent(activity)
        if (rec.isNotEmpty()) {
            root.addView(TextView(activity).apply { text = "Recent"; setTextColor(Theme.label); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); setPadding(0, 0, 0, dp(4)) })
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (h in rec) {
                val c = Color.parseColor(h)
                row.addView(View(activity).apply {
                    background = GradientDrawable().apply { setColor(c); setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#3a1a2c")); cornerRadius = dp(4).toFloat() }
                    setOnClickListener { cp.setColor(c); picked = hex(c); onLive?.invoke(picked) }
                }, LinearLayout.LayoutParams(0, dp(22), 1f).apply { setMargins(2, 0, 2, 0) })
            }
            for (i in rec.size until MAX) row.addView(View(activity), LinearLayout.LayoutParams(0, dp(22), 1f).apply { setMargins(2, 0, 2, 0) })
            root.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        cp = ColorPickerView(activity, start, true) { col -> picked = hex(col); onLive?.invoke(picked) }
        root.addView(cp)
        // Old and new side by side, like Photoshop's "new / current" box.
        val cmp = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        val oldSw = TextView(activity).apply {
            text = if (initial == null) "none" else "current"
            setTextColor(if (Color.luminance(start) > 0.5f) Color.BLACK else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = android.view.Gravity.CENTER
            background = GradientDrawable().apply { setColor(start); cornerRadius = dp(6).toFloat() }
            setOnClickListener { cp.setColor(start); picked = hex(start); onLive?.invoke(picked) }
        }
        cmp.addView(oldSw, LinearLayout.LayoutParams(0, dp(26), 1f))
        root.addView(cmp)
        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setView(android.widget.ScrollView(activity).apply { addView(root) })
            .setPositiveButton("Apply") { _, _ -> remember(activity, picked); onDone(picked) }
            .setNegativeButton("Cancel") { _, _ -> onLive?.invoke(initial ?: ""); onDone(initial) }
            .apply { if (allowNone) setNeutralButton("None") { _, _ -> onLive?.invoke(""); onDone(null) } }
            .setOnCancelListener { onLive?.invoke(initial ?: ""); onDone(initial) }
            .create()
        dlg.show()
        Theme.styleDialog(activity, dlg)
    }
}
