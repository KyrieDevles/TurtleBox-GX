package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Builds a condition (`when` / `<visible>`) from rows: a setting, is / is not / is empty / is not empty, and a value
 * (that setting's choices, or typed), joined by "all" (and) or "any" (or). The result can also be typed by hand.
 */
object ConditionDialog {
    /** Something a condition can test: a setting with its choices (label, value), or a bool ([bool]). */
    class Subject(val name: String, val label: String, val choices: List<Pair<String, String>>, val bool: Boolean = false)

    private class Row(var subject: Subject?, var op: String = "is", var value: String = "")

    /** Every setting and bool of [layout], with [extra] (settings made in the builder) first. */
    fun subjects(layout: Layout?, extra: List<TemplateBuilder.Setting>): List<Subject> {
        val out = ArrayList<Subject>()
        for (s in extra) {
            if (s.type == "menu") continue
            val ch = if (s.type == "toggle") listOf("Off" to "", "On" to "on") else s.items.toList()
            out.add(Subject(s.name, s.desc.ifBlank { s.name }, ch))
        }
        if (layout != null) {
            for ((n, d) in layout.datas) {
                if (out.any { it.name == n } || d.type == "multi_select" || d.type == "layerpanel") continue
                out.add(Subject(n, d.desc?.takeIf { it.isNotBlank() } ?: n, d.items.toList()))
            }
            for (n in layout.bools.keys) out.add(Subject(n, n, emptyList(), bool = true))
        }
        return out
    }

    private fun Activity.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun Activity.small(t: String, color: Int = Theme.muted) = TextView(this).apply {
        text = t
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
    }

    private fun Activity.pill(t: String, on: Boolean = false, click: () -> Unit) = TextView(this).apply {
        text = t
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(if (on) Theme.onPink else Theme.pink)
        typeface = Typeface.DEFAULT_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setPadding(dp(10), 0, dp(10), 0)
        background = if (on) Theme.on(cut = dp(8).toFloat()) else Theme.field(dp(8).toFloat(), dp(1).toFloat() * 1.5f)
        setOnClickListener { click() }
    }

    private fun quote(v: String) = "'" + v.replace("'", "") + "'"

    private fun rowExpr(r: Row): String? {
        val s = r.subject ?: return null
        if (s.bool) return if (r.op == "is not") "not {{${s.name}}}" else "{{${s.name}}}"
        val ref = "'{{${s.name}}}'"
        return when (r.op) {
            "is" -> "$ref == ${quote(r.value)}"
            "is not" -> "$ref != ${quote(r.value)}"
            "is empty" -> "$ref == ''"
            else -> "$ref != ''"
        }
    }

    /** Shows the builder; [done] gets the condition ("" = always). */
    fun show(activity: Activity, title: String, subjects: List<Subject>, current: String, done: (String) -> Unit) {
        val rows = ArrayList<Row>()
        var any = false
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(activity.dp(18), activity.dp(6), activity.dp(18), 0) }
        val rowsBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val typed = EditText(activity).apply {
            setText(current)
            hint = "Always (no condition)"
            setHintTextColor(Theme.muted)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            background = Theme.field(activity.dp(8).toFloat(), activity.dp(1).toFloat())
            setPadding(activity.dp(8), activity.dp(6), activity.dp(8), activity.dp(6))
        }
        val joinRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }

        fun write() {
            val parts = rows.mapNotNull { rowExpr(it) }
            typed.setText(if (parts.size <= 1) parts.firstOrNull().orEmpty() else parts.joinToString(if (any) " or " else " and ") { "($it)" })
        }

        lateinit var draw: () -> Unit
        fun choose(t: String, items: List<String>, pickIt: (Int) -> Unit) {
            ThemedBuilder(activity).setTitle(t).setItems(items.toTypedArray()) { _, i -> pickIt(i) }.setNegativeButton("Close", null).show()
        }
        draw = {
            rowsBox.removeAllViews()
            joinRow.removeAllViews()
            if (rows.size > 1) {
                joinRow.addView(activity.small("Match "), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_VERTICAL })
                joinRow.addView(activity.pill("all", !any) { any = false; write(); draw() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(34)))
                joinRow.addView(activity.pill("any", any) { any = true; write(); draw() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(34)).apply { leftMargin = activity.dp(6) })
            }
            rows.forEachIndexed { idx, r ->
                val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                line.addView(activity.pill((r.subject?.label ?: "Setting") + " ▾") {
                    choose("Setting", subjects.map { if (it.label != it.name) "${it.label}  (${it.name})" else it.label }) { i ->
                        r.subject = subjects[i]
                        r.op = "is"
                        r.value = subjects[i].choices.firstOrNull()?.second.orEmpty()
                        write(); draw()
                    }
                }, LinearLayout.LayoutParams(0, activity.dp(36), 1.3f))
                val ops = if (r.subject?.bool == true) listOf("is", "is not") else listOf("is", "is not", "is empty", "is not empty")
                line.addView(activity.pill(if (r.subject?.bool == true) (if (r.op == "is not") "is off" else "is on") else r.op) {
                    choose("Test", ops.map { if (r.subject?.bool == true) (if (it == "is not") "is off" else "is on") else it }) { i -> r.op = ops[i]; write(); draw() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(36)).apply { leftMargin = activity.dp(4) })
                line.addView(activity.pill("✕") { rows.removeAt(idx); write(); draw() }, LinearLayout.LayoutParams(activity.dp(36), activity.dp(36)).apply { leftMargin = activity.dp(4) })
                rowsBox.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(8) })
                val s = r.subject
                if (s != null && !s.bool && (r.op == "is" || r.op == "is not")) {
                    val vline = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val vf = EditText(activity).apply {
                        setText(r.value)
                        hint = "value"
                        setHintTextColor(Theme.muted)
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                        setSingleLine()
                        background = Theme.field(activity.dp(8).toFloat(), activity.dp(1).toFloat())
                        setPadding(activity.dp(8), activity.dp(4), activity.dp(8), activity.dp(4))
                        addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(q: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun onTextChanged(q: CharSequence?, a: Int, b: Int, c: Int) {}
                            override fun afterTextChanged(q: Editable?) { r.value = q?.toString().orEmpty(); write() }
                        })
                    }
                    vline.addView(vf, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (s.choices.isNotEmpty()) vline.addView(activity.pill("Choices ▾") {
                        choose(s.label, s.choices.map { (l, v) -> if (v.isEmpty()) "$l  (empty)" else if (l == v) l else "$l  ($v)" }) { i ->
                            r.value = s.choices[i].second
                            write(); draw()
                        }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(36)).apply { leftMargin = activity.dp(4) })
                    rowsBox.addView(vline, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(4) })
                }
            }
        }

        box.addView(activity.small("Add rows to write the condition, or type it below."))
        box.addView(joinRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(6) })
        box.addView(rowsBox)
        box.addView(activity.pill("+  Add a row") {
            rows.add(Row(null))
            draw()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(38)).apply { topMargin = activity.dp(10) })
        box.addView(activity.small("Condition"), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(12) })
        box.addView(typed, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(2) })
        draw()
        ThemedBuilder(activity).setTitle(title).setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton("Save") { _, _ -> done(typed.text.toString().trim()) }
            .setNeutralButton("Always") { _, _ -> done("") }
            .setNegativeButton("Close", null)
            .show()
    }
}
