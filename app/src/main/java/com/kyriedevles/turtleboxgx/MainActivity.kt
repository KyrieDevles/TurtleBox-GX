package com.kyriedevles.turtleboxgx

import android.app.Activity
import com.kyriedevles.turtleboxgx.xml.MiniXml
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.DocumentsContract
import android.os.Bundle
import android.graphics.RectF
import android.os.Handler
import android.view.WindowManager
import android.os.Looper
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import java.io.File
import kotlin.concurrent.thread

/**
 * The app shell from the mockup: a title bar with icons, the card with a row of edit chips, and a bottom bar
 * with three pages (Card, Layouts, Sets). The Layouts page shows which files are in use and reloads them
 * on its own when you save the XML.
 */
class MainActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("gx", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var cardView: CardView
    private lateinit var statusLine: TextView
    private lateinit var screenRoot: LinearLayout
    private lateinit var topBar: View
    private lateinit var bottomBar: LinearLayout
    private lateinit var middle: LinearLayout
    private lateinit var sideColumn: LinearLayout
    private lateinit var dockOuter: LinearLayout
    private lateinit var dockInner: LinearLayout
    private var dockPage: LinearLayout? = null
    private var dockSig = ""
    private var dockStructSig = ""
    private lateinit var dockBody: LinearLayout
    private lateinit var dockHandle: FrameLayout
    private lateinit var dockPill: TextView
    private lateinit var dockChev: FrameLayout
    /** The `<mode>` button of a spread, left of the chevron. */
    private lateinit var modeButton: TextView
    private var dragHeight = -1
    private class TileRef(val menu: String, val status: TextView, val dot: View, val box: View, val label: String)
    private var tileRefs: List<TileRef> = emptyList()
    private var dockScroll = 0
    /** 0 = only the handle row, 1 = the row of tiles, 2 = the grid (any height). */
    private val dockMode get() = prefs.getInt("dock_mode", if (prefs.getBoolean("dock_open", false)) 2 else 1)
    private var rowH = 0
    private lateinit var layoutsBox: LinearLayout
    private lateinit var setsBox: LinearLayout
    private lateinit var pages: List<View>
    private lateinit var tabIcons: List<HotIcon>
    private lateinit var tabLabels: List<TextView>
    private var tabMarks: List<View> = emptyList()

    /** True while the layout folder has a "TurtleBox dev" folder: that turns Developer mode on by itself. */
    @Volatile private var devFolderFound = false

    /** Test-build updates (every push) instead of finished releases: only while a "TurtleBox dev" folder is there. */
    private fun devMode(): Boolean = devFolderFound

    /** Pink dot on the Layouts tab: an app update or new layout files are waiting. */
    private var layoutsDot: View? = null

    /** A newer build of the app on GitHub (null = none, or not checked yet). */
    private var appUpdate: AppUpdate.Info? = null
    private var appUpdateBusy = -1

    private fun refreshLayoutsDot() {
        val skipped = appUpdate?.sha?.let { it == prefs.getString("update_skip", null) } ?: true
        layoutsDot?.visibility = if (!skipped || updateCount > 0) View.VISIBLE else View.GONE
    }

    /** Asks GitHub for a newer build of the app, at most once an hour (forced from the Layouts page button). */
    private fun checkAppUpdate(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("update_checked", 0L) < 60 * 60 * 1000L && appUpdate == null && prefs.getString("update_last", null) == null) return
        thread {
            val info = try { AppUpdate.check(devMode()) } catch (e: Exception) { null }
            runOnUiThread {
                prefs.edit().putLong("update_checked", now).putString("update_last", info?.sha).apply()
                appUpdate = info
                refreshLayoutsDot()
                if (tab == 1) refreshLayoutsPage()
                if (force && info == null) toast("TurtleBox GX is up to date.")
            }
        }
    }

    private fun startAppUpdate(info: AppUpdate.Info) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            // Android's "Install unknown apps" for TurtleBox, once.
            ThemedBuilder(this).setTitle("Allow updates")
                .setMessage("To install updates, Android needs “Install unknown apps” turned on for TurtleBox GX. Turn it on, come back, and tap Update again.")
                .setPositiveButton("Open settings") { _, _ ->
                    try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) } catch (e: Exception) { toast("Couldn't open the setting.") }
                }
                .setNegativeButton("Cancel", null).show()
            return
        }
        appUpdateBusy = 0
        refreshLayoutsPage()
        thread {
            try {
                AppUpdate.install(this, info) { p -> runOnUiThread { appUpdateBusy = p; if (tab == 1) refreshLayoutsPage() } }
            } catch (e: Exception) {
                runOnUiThread { appUpdateBusy = -1; refreshLayoutsPage(); toast("Update failed: ${e.message}") }
            }
        }
    }

    /** Android's answer from the installer: show its confirm screen, or say what went wrong. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action != AppUpdate.ACTION_INSTALLED) return
        val status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999)
        if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            if (confirm != null) try { startActivity(confirm) } catch (e: Exception) { toast("Couldn't open the installer.") }
            return
        }
        appUpdateBusy = -1
        if (status != android.content.pm.PackageInstaller.STATUS_SUCCESS) {
            val msg = intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE)
            toast("Update not installed" + if (msg.isNullOrBlank()) "." else ": $msg")
        }
        refreshLayoutsPage()
    }
    private var tab = 0

    private var layout: Layout? = null
    private var baseXml = ""
    private var templates: Map<String, Templates.Info> = emptyMap()
    private var selectedTemplate = ""
    private var templateNotes: List<String> = emptyList()
    private var undefinedNames: List<String> = emptyList()
    private var mergedXml: String? = null
    private var templatesDoc: DocumentFile? = null

    private fun templateAssetDir(): File? = selectedTemplate.takeIf { it.isNotBlank() }?.let { File(filesDir, "tpl/$it") }

    /** The templates the selected one builds on (`base="name"`), nearest first. */
    private fun templateParents(): List<String> = selectedTemplate.takeIf { it.isNotBlank() }?.let { Templates.parents(it, templates) } ?: emptyList()

    /** Copies the pictures of template [name] and of every template it builds on. */
    private fun syncTemplateAssets(name: String) {
        if (name.isBlank()) return
        for (n in listOf(name) + Templates.parents(name, templates)) syncOneTemplateAssets(n)
    }

    /** Copies templates/<name>/ (the template's own pictures) into app storage, only what changed. */
    private fun syncOneTemplateAssets(name: String) {
        if (name.isBlank()) return
        try {
            val kids = templatesDoc?.listFiles() ?: return
            // One source only: templates/<name>/ (loose files) if it exists, else templates/<name>.zip.
            val dir = File(filesDir, "tpl/$name")
            val zf = File(filesDir, "tpl/$name.zip")
            val sf = File(filesDir, "tpl/$name.zip.stamp")
            val folder = kids.firstOrNull { it.isDirectory && it.name.equals(name, true) }
            val z = kids.firstOrNull { it.isFile && it.name.equals("$name.zip", true) }
            if (folder != null) {
                syncDevFolder(folder, dir, "tpl-$name.manifest")
                zf.delete(); sf.delete()
            } else {
                dir.deleteRecursively()
                File(filesDir, "tpl-$name.manifest").delete()
                if (z == null) {
                    zf.delete(); sf.delete()
                } else {
                    val stamp = "${z.length()}:${z.lastModified()}"
                    if (!zf.exists() || !sf.exists() || sf.readText() != stamp) {
                        zf.parentFile?.mkdirs()
                        contentResolver.openInputStream(z.uri)?.use { i -> zf.outputStream().use { it2 -> i.copyTo(it2) } }
                        sf.writeText(stamp)
                    }
                }
            }
        } catch (e: Exception) {
        }
    }

    /** The base layout with the selected template patched in (or the base alone), and the template builder's draft on top. */
    private fun buildLayout(base: String): Layout {
        // A new blank layout in the template builder: only its own parts, nothing of the layout file.
        builder?.takeIf { it.blank }?.let { b ->
            val x = b.styleXml()
            return LayoutParser.parse(x).also { undefinedNames = NameCheck.undefined(x, it) }
        }
        val t = templates[selectedTemplate]
        var xml: String
        if (t == null) {
            templateNotes = emptyList()
            mergedXml = null
            xml = base
        } else {
            val r = try {
                Templates.applyChain(base, t, templates)
            } catch (e: Exception) {
                Templates.Result(base, listOf("template ${t.name}: ${e.javaClass.simpleName}: ${e.message}"))
            }
            templateNotes = r.notes
            mergedXml = r.xml
            xml = r.xml
        }
        builder?.let { b ->
            // Editing a template: the builder's base is what that template builds on, not the template in use.
            builderPre?.let { xml = it }
            if (b.preXml != xml) b.rebuild(xml)
            if (b.hasChanges) {
                xml = try { Templates.apply(xml, b.previewInfo()).xml } catch (e: Exception) { xml }
            }
        }
        val pre = xml
        return LayoutParser.parse(pre).also { undefinedNames = NameCheck.undefined(pre, it) }
    }

    // ---- Template builder (dev mode) ----

    @Volatile private var builder: TemplateBuilder? = null
    /** The base of the template being edited (its parents applied), or null to build on the layout in use. */
    @Volatile private var builderPre: String? = null
    private var builderPanel: BuilderPanel? = null
    private var builderSaved = false
    /** The template in use before one was opened for editing (its files are put back on close). */
    private var builderPrevTemplate: String? = null
    private val builderHandler = Handler(Looper.getMainLooper())
    private var builderBusy = false
    private var builderAgain = false

    /** The draft changed: rebuild the layout with it (one rebuild at a time, the latest wins) and redraw. */
    private fun builderRefresh() {
        if (builderBusy) { builderAgain = true; return }
        builderBusy = true
        thread {
            try {
                layout = buildLayout(baseXml)
            } catch (e: Exception) {
                runOnUiThread { toast("Builder: ${e.message}") }
            }
            runOnUiThread {
                state?.let { renderState(it) }
                builderBusy = false
                if (builderAgain) { builderAgain = false; builderRefresh() }
            }
        }
    }

    private fun openBuilder() {
        if (layout == null || state == null) return toast("Choose a layout folder first.")
        if (builder == null) {
            ThemedBuilder(this).setTitle("Template builder")
                .setItems(arrayOf("Change the layout in use", "New blank layout", "Edit a template")) { _, which ->
                    when (which) {
                        0 -> {
                            builderPre = null
                            builder = TemplateBuilder(mergedXml ?: baseXml)
                            openBuilder()
                        }
                        1 -> builderAskSize()
                        else -> builderPickTemplate()
                    }
                }
                .setNegativeButton("Close", null)
                .show()
            return
        }
        val b = builder ?: return
        showTab(0)
        lateinit var panel: BuilderPanel
        panel = BuilderPanel(
            this, b,
            ctx = { layout?.let { l -> state?.let { s -> Ctx(l, s.values) } } },
            onChanged = { builderRefresh() },
            onSelect = { p -> builderShowBox(p, panel) },
            pickPicture = { cur, done -> builderPickPicture(cur, done) },
            pickFont = { cur, done -> builderPickFont(cur, done) },
            onAddPicture = { builderAddPicture(panel) },
            onAddText = { builderAddText(panel) },
            onSave = { builderSave() },
            onTop = { topY ->
                fitCardAbove(topY)
                cardView.invalidate()
            },
            onClosed = { builderClosed() },
            layout = { layout },
            xmlText = { builderXml(b) },
        )
        builderPanel = panel
        panel.show()
        builderShowBox(panel.selected, panel)
    }

    /** The selected part's size as a box on the card: drag to move, handles to resize; a tap elsewhere picks another part. */
    private fun builderShowBox(p: TemplateBuilder.Part?, panel: BuilderPanel) {
        val l = layout
        val st = state
        val b = builder
        if (p == null || l == null || st == null || b == null) {
            cardView.boxEditor = builderTapCatcher(panel)
            cardView.invalidate()
            return
        }
        val ctx = Ctx(l, st.values)
        val r = b.rect(p, ctx) ?: floatArrayOf(0f, 0f, l.width, l.height)
        val rect = android.graphics.RectF(r[0], r[1], r[0] + r[2], r[1] + r[3])
        val ed = BoxEditor(rect, l.width, l.height)
        ed.free = true
        ed.onChange = {
            b.setRect(p, ctx, rect.left, rect.top, rect.width(), rect.height())
            panel.boxMoved()
            builderRefresh()
        }
        ed.onTap = { fx, fy -> builderPickAt(fx, fy, panel) }
        cardView.boxEditor = ed
        cardView.invalidate()
    }

    /** With nothing selected, a box that is never hit: it only passes taps on the card to [builderPickAt]. */
    private fun builderTapCatcher(panel: BuilderPanel): BoxEditor? {
        val l = layout ?: return null
        val ed = BoxEditor(android.graphics.RectF(-10000f, -10000f, -9999f, -9999f), l.width, l.height)
        ed.free = true
        ed.onTap = { fx, fy -> builderPickAt(fx, fy, panel) }
        return ed
    }

    /** The topmost shown part under a tap on the card (the selected one is skipped, so taps go through it). */
    private fun builderPickAt(fx: Float, fy: Float, panel: BuilderPanel) {
        val l = layout ?: return
        val st = state ?: return
        val b = builder ?: return
        val ctx = Ctx(l, st.values)
        val x = fx * l.width
        val y = fy * l.height
        val visible = l.elements.withIndex().associate { (i, e) -> i to (e.visible == null || try { Expr.eval(e.visible!!, ctx) } catch (ex: Exception) { true }) }
        val hit = b.parts.filter { p ->
            !p.hidden && p !== panel.selected && (visible[p.no] ?: true) && b.rect(p, ctx)?.let { r -> x >= r[0] && x <= r[0] + r[2] && y >= r[1] && y <= r[1] + r[3] } == true
        }.maxWithOrNull(compareBy<TemplateBuilder.Part> { it.work.getAttribute("index").toFloatOrNull() ?: 0f }.thenBy { it.no })
        if (hit != null) panel.select(hit)
    }

    /** A new blank layout: its card size in pixels. */
    private fun builderAskSize() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val wF = EditText(this).apply { hint = "Width"; setText("813"); inputType = android.text.InputType.TYPE_CLASS_NUMBER; setSingleLine() }
        val hF = EditText(this).apply { hint = "Height"; setText("1185"); inputType = android.text.InputType.TYPE_CLASS_NUMBER; setSingleLine() }
        row.addView(wF, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(label("×", 16f, Theme.label).apply { setPadding(dp(8), 0, dp(8), 0) })
        row.addView(hF, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(label("Card size in pixels", 12f, Theme.muted))
        box.addView(row)
        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((lab, w, h) in listOf(Triple("Yu-Gi-Oh", 813, 1185), Triple("Poker 63×88", 744, 1039), Triple("16:9", 1920, 1080))) {
            presets.addView(pill(lab, false) { wF.setText(w.toString()); hF.setText(h.toString()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { rightMargin = dp(6) })
        }
        box.addView(android.widget.HorizontalScrollView(this).apply { addView(presets) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        ThemedBuilder(this).setTitle("New blank layout").setView(box)
            .setPositiveButton("Start") { _, _ ->
                val w = wF.text.toString().toFloatOrNull()?.takeIf { it >= 16f }
                val h = hF.text.toString().toFloatOrNull()?.takeIf { it >= 16f }
                if (w == null || h == null) return@setPositiveButton toast("Give a width and height of at least 16 px.")
                builder = TemplateBuilder.blank(w, h)
                builderRefresh()
                openBuilder()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun builderPickFont(current: String, done: (String) -> Unit) {
        val st = state ?: return
        val a = try { Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents()) } catch (e: Exception) { null } ?: return
        val fonts = try { a.fontFiles() } finally { a.close() }
        if (fonts.isEmpty()) return toast("No font files (.ttf / .otf) in the layout's zip or folder.")
        val names = fonts.toTypedArray()
        ThemedBuilder(this).setTitle("Choose a font")
            .setSingleChoiceItems(names, names.indexOfFirst { it.equals(current, true) }) { d, i -> done(names[i]); d.dismiss() }
            .setNegativeButton("Close", null)
            .show()
    }

    /** A new picture part: chosen from the layout's pictures, placed in the middle at its own shape. */
    private fun builderAddPicture(panel: BuilderPanel) {
        val b = builder ?: return
        builderPickPicture("") { path ->
            val st = state ?: return@builderPickPicture
            var pw = 0
            var ph = 0
            try {
                val a = Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
                try {
                    a.bytes(path)?.let { bytes ->
                        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                        pw = o.outWidth; ph = o.outHeight
                    }
                } finally { a.close() }
            } catch (e: Exception) {}
            val cw = b.width
            val ch = b.height
            // A picture as big as the card (a frame piece) fills it; a smaller one is shown at half the card's width.
            val full = pw > 0 && ph > 0 && Math.abs(pw.toFloat() / ph - cw / ch) < 0.02f
            val w = if (full) cw else cw * 0.5f
            val h = if (full) ch else if (pw > 0 && ph > 0) w * ph / pw else w
            val title = path.substringAfterLast('/').substringBeforeLast('.')
            val p = b.addPicture(title, path, (cw - w) / 2f, (ch - h) / 2f, w, h)
            builderRefresh()
            panel.select(p)
        }
    }

    private fun builderAddText(panel: BuilderPanel) {
        val b = builder ?: return
        val st = state ?: return
        val font = try {
            val a = Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
            try { a.fontFiles().firstOrNull().orEmpty() } finally { a.close() }
        } catch (e: Exception) { "" }
        val size = 24f * b.width / 421f
        val w = b.width * 0.5f
        val h = size * 1.6f
        val p = b.addText("Text " + (b.parts.count { it.isNew && it.kind == "text" } + 1), font, size, (b.width - w) / 2f, (b.height - h) / 2f, w, h, "Text")
        builderRefresh()
        panel.select(p)
    }

    private fun builderPickPicture(current: String, done: (String) -> Unit) {
        val st = state ?: return
        val a = try { Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents()) } catch (e: Exception) { null } ?: return
        val all = try { a.imageFiles() } finally { a.close() }
        if (all.isEmpty()) return toast("No pictures found in the layout's zip or folder.")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), 0) }
        val search = EditText(this).apply {
            hint = "Search"
            setText(current.substringBeforeLast('/', "").let { if (it.isNotBlank()) "$it/" else "" })
            setSingleLine()
        }
        box.addView(search)
        val lv = android.widget.ListView(this)
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, ArrayList(all))
        lv.adapter = adapter
        box.addView(lv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360)))
        fun filterList(q: String) {
            adapter.clear()
            adapter.addAll(all.filter { q.isBlank() || it.contains(q.trim(), ignoreCase = true) })
        }
        filterList(search.text.toString())
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = filterList(s?.toString().orEmpty())
        })
        val dlg = ThemedBuilder(this).setTitle("Choose a picture").setView(box).setNegativeButton("Cancel", null).create()
        lv.setOnItemClickListener { _, _, i, _ -> adapter.getItem(i)?.let { done(it) }; dlg.dismiss() }
        dlg.show()
    }

    /** The template the draft saves on top of: the edited template's own base, or the template in use. */
    private fun builderBase(b: TemplateBuilder): String? = when {
        b.blank -> null
        b.editing != null -> b.baseName
        else -> selectedTemplate.takeIf { it.isNotBlank() }
    }

    private fun builderXml(b: TemplateBuilder): String {
        val name = b.editing ?: "new-template"
        return b.templateXml(name, b.label.ifBlank { name }, base = builderBase(b))
    }

    /** Opens a template of the layout folder in the builder. */
    private fun builderPickTemplate() {
        val names = templates.keys.sortedBy { it.lowercase() }
        if (names.isEmpty()) return toast("This layout has no templates.")
        ThemedBuilder(this).setTitle("Edit a template")
            .setItems(names.map { n -> templates[n]?.label?.takeIf { it.isNotBlank() && it != n }?.let { "$it  ($n)" } ?: n }.toTypedArray()) { _, i ->
                val t = templates[names[i]] ?: return@setItems
                thread {
                    val msg = try {
                        val root = MiniXml.parse(t.xml)
                        val nb: TemplateBuilder
                        var pre: String? = null
                        if (root.tagName == "style") throw IllegalStateException("A <style> layout can't be opened here; edit its file.")
                        if (root.getAttribute("base").equals("none", true)) {
                            val bx = MiniXml.parse(baseXml)
                            fun f(a: String) = root.getAttribute(a).toFloatOrNull() ?: bx.getAttribute(a).toFloatOrNull() ?: 0f
                            nb = TemplateBuilder.blank(f("width"), f("height"))
                        } else {
                            val baseName = root.getAttribute("base").trim()
                            val parent = templates.entries.firstOrNull { it.key.equals(baseName, true) }?.value
                            pre = if (baseName.isBlank() || parent == null) baseXml else Templates.applyChain(baseXml, parent, templates).xml
                            nb = TemplateBuilder(pre)
                        }
                        nb.load(t.name, t.xml)
                        builderPre = pre
                        builder = nb
                        null
                    } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
                    runOnUiThread {
                        if (msg != null) return@runOnUiThread toast("Could not open it: $msg")
                        // Its pictures and fonts: the files of the template being edited.
                        // In memory only (not saved as the choice): the asset lookups follow the selected template.
                        builderPrevTemplate = selectedTemplate
                        selectedTemplate = t.name
                        thread { syncTemplateAssets(t.name); runOnUiThread { builderRefresh() } }
                        openBuilder()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    /** Writes the draft as templates/<name>.xml in the layout folder. */
    private fun builderSave() {
        val b = builder ?: return
        if (!b.hasChanges) return toast("Nothing changed yet.")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        val nameF = EditText(this).apply { hint = "File name (letters, numbers, - and _)"; setSingleLine(); setText(b.editing.orEmpty()) }
        val labelF = EditText(this).apply { hint = "Name shown in the app"; setSingleLine(); setText(b.label) }
        box.addView(nameF)
        box.addView(labelF)
        val on = builderBase(b)
        if (b.blank) box.addView(label("A whole layout of its own, ${LayoutUnits.num(b.width)} × ${LayoutUnits.num(b.height)} px.", 12f, Theme.muted).apply { setPadding(0, dp(8), 0, 0) })
        else if (on != null) box.addView(label("Builds on the template: $on", 12f, Theme.muted).apply { setPadding(0, dp(8), 0, 0) })
        if (b.editing != null) box.addView(label("Same file name replaces ${b.editing}.xml.", 12f, Theme.muted).apply { setPadding(0, dp(4), 0, 0) })
        ThemedBuilder(this).setTitle("Save as template").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = nameF.text.toString().trim().replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-')
                if (name.isBlank()) return@setPositiveButton toast("Give it a file name.")
                val lab = labelF.text.toString().trim().ifBlank { name }
                b.label = lab
                val xml = b.templateXml(name, lab, base = on)
                thread {
                    val ok = try {
                        val root = folderUri?.let { DocumentFile.fromTreeUri(this, it) }
                        val dir = templatesDoc ?: root?.findFile("templates")?.takeIf { it.isDirectory } ?: root?.createDirectory("templates")
                        val f = dir?.findFile("$name.xml") ?: dir?.createFile("text/xml", "$name.xml")
                        f?.let { doc -> contentResolver.openOutputStream(doc.uri, "wt")?.use { it.write(xml.toByteArray(Charsets.UTF_8)) } } != null
                    } catch (e: Exception) { false }
                    runOnUiThread {
                        if (ok) { builderSaved = true; toast("Saved templates/$name.xml") } else toast("Could not save the template.")
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun builderClosed() {
        builderPanel = null
        cardView.boxEditor = null
        cardView.invalidate()
        val b = builder ?: return
        fun finish() {
            builder = null
            builderPre = null
            builderPrevTemplate?.let { prev ->
                builderPrevTemplate = null
                selectedTemplate = prev
                thread { syncTemplateAssets(prev); runOnUiThread { builderRefresh() } }
            }
            if (builderSaved) { builderSaved = false; folderUri?.let { scan(it) } } else builderRefresh()
        }
        if (b.hasChanges && !builderSaved) {
            ThemedBuilder(this).setTitle("Close the builder?")
                .setMessage("The changes haven't been saved as a template. They stay in the draft if you keep editing.")
                .setPositiveButton("Discard") { _, _ -> finish() }
                .setNegativeButton("Keep editing") { _, _ -> openBuilder() }
                .setCancelable(false)
                .show()
        } else finish()
    }

    private fun selectTemplate(name: String) {
        selectedTemplate = name
        prefs.edit().putString("template", name).apply()
        state?.let { if (name.isBlank()) it.values.remove("template") else it.values["template"] = name }
        thread {
            syncTemplateAssets(name)
            try {
                layout = buildLayout(baseXml)
            } catch (e: LayoutParser.ParseError) {
                runOnUiThread { toast("Template problem: ${e.message}") }
            }
            runOnUiThread {
                refreshLayoutsPage()
                state?.let { renderState(it) }
            }
        }
    }
    private var zipFile: File? = null
    private var state: CardState? = null
    private var hits: List<Hit> = emptyList()
    /** Tap targets of each card by position while a spread is shown, each in its own card's units. */
    private var spreadHits: Map<Pair<Int, Int>, List<Hit>> = emptyMap()
    /** The card of a spread being edited, by position (0,0 is the main card). */
    private var cardPos = 0 to 0
    /** A text layer's box is being moved on the card (layers are placed on the main card). */
    private var layerBoxing = false
    private lateinit var cardSwitch: LinearLayout
    private var switchSig = ""
    private var pendingImageKey: String? = null
    private var layersPanel: LayersPanel? = null
    private var editWindow: LayerEditWindow? = null
    private var editingLayerId: String? = null
    @Volatile private var editAbove: Bitmap? = null
    private var pendingLayerReplace: String? = null
    private var lastBmp: Bitmap? = null
    /** The shown picture has side cards (a `<spread>`): the middle card is then its middle third. */
    /** The spread the Card page's picture shows, or null when it shows one card. */
    private var shownSpread: Spread? = null
    /** The card positions last shown together, so they slide together only when they newly appear. */
    private var gathered = ""
    private var fullStatus = ""

    // What the Layouts page shows.
    private var folderUri: Uri? = null
    private var folderName = ""
    private var xmlUri: Uri? = null
    private var xmlName = ""
    private var xmlModified = 0L
    private var xmlLoadedAt = 0L
    private var xmlNote = ""
    private var xmlError: ParseInfo? = null
    private var zipName = ""
    private var zipInfo = ""
    private var zipOk = false
    private var scanning = false
    private var setsFolderName = ""
    private var setFiles: List<SetFile> = emptyList()
    private var setRoot: SetNode? = null
    private val openSetFolders = HashSet<String>()

    /** A folder inside the sets folder: its own sets and the folders below it. */
    private class SetFile(val uri: Uri, val name: String)

    private class SetNode(val name: String, val path: String, val files: List<SetFile>, val children: List<SetNode>) {
        val total: Int get() = files.size + children.sumOf { it.total }
    }

    /** One query per folder (id, name, type together) instead of one per file, which is far faster on Android's file provider. */
    private fun scanFast(tree: Uri, docId: String, name: String, path: String, depth: Int): SetNode {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val files = ArrayList<SetFile>()
        val dirs = ArrayList<Pair<String, String>>()
        val cur = contentResolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null,
        ) ?: throw IllegalStateException("no cursor")
        cur.use {
            while (it.moveToNext()) {
                val id = it.getString(0) ?: continue
                val n = it.getString(1) ?: continue
                if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) dirs.add(id to n)
                else if (n.endsWith(".msoe-set", true)) files.add(SetFile(DocumentsContract.buildDocumentUriUsingTree(tree, id), n))
            }
        }
        files.sortBy { it.name.lowercase() }
        val kids = if (depth >= 5) emptyList() else dirs.sortedBy { it.second.lowercase() }
            .map { scanFast(tree, it.first, it.second, path + "/" + it.second, depth + 1) }.filter { it.total > 0 }
        return SetNode(name, path, files, kids)
    }

    /** Slow but universal fallback through DocumentFile. */
    private fun scanNode(dir: DocumentFile, path: String, depth: Int): SetNode {
        val all = dir.listFiles()
        val files = all.filter { it.isFile && it.name?.endsWith(".msoe-set", true) == true }.map { SetFile(it.uri, it.name ?: "set") }.sortedBy { it.name.lowercase() }
        val kids = if (depth >= 5) emptyList() else all.filter { it.isDirectory }.sortedBy { (it.name ?: "").lowercase() }
            .map { scanNode(it, path + "/" + (it.name ?: ""), depth + 1) }.filter { it.total > 0 }
        return SetNode(dir.name ?: "", path, files, kids)
    }
    private var setsScanning = false

    private class ParseInfo(val line: Int, val message: String, val context: String)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun label(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun pill(text: String, filled: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        isAllCaps = true
        letterSpacing = 0.1f
        gravity = Gravity.CENTER
        setPadding(dp(18), 0, dp(18), 0)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.DEFAULT_BOLD
        if (filled) {
            setTextColor(Theme.onPink)
            background = Theme.on(cut = dp(7).toFloat(), shadow = dp(4).toFloat())
        } else {
            setTextColor(Theme.pink)
            background = Theme.field(dp(7).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
        }
        setOnClickListener { onClick() }
    }

    /** Low on memory: drop the cached smaller copies of pictures (they are made again when needed). */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) Mip.clear()
    }

    /** The app's text ignores the phone's font size setting: sizes stay as designed (fontScale fixed at 1). */
    override fun attachBaseContext(base: android.content.Context) {
        // Override the font size only. A copy of the whole configuration would also pin the orientation and screen size,
        // and the app would go on thinking the phone is upright after it is turned.
        val c = android.content.res.Configuration().apply { fontScale = 1f }
        super.attachBaseContext(base.createConfigurationContext(c))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GitHubApi.init(this)
        Theme.glass = prefs.getBoolean("bg_image", true)
        val crashFile = File(filesDir, "crash.txt")
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                crashFile.writeText("Thread ${t.name}\n" + android.util.Log.getStackTraceString(e).take(6000))
            } catch (x: Throwable) {
            }
            prevHandler?.uncaughtException(t, e)
        }
        curSet = prefs.getString("curset", null)?.let { Uri.parse(it) }
        selectedTemplate = prefs.getString("template", "") ?: ""
        curSetName = prefs.getString("cursetname", "") ?: ""
        window.statusBarColor = Theme.ground
        window.navigationBarColor = Theme.nav

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (Theme.glass) {
                background = CoverDrawable(android.graphics.BitmapFactory.decodeResource(resources, R.drawable.bg_wallpaper))
            } else {
                setBackgroundColor(Theme.ground)
            }
        }
        topBar = buildTopBar().apply { outlineProvider = null; z = dp(12).toFloat() }

        val content = FrameLayout(this)
        val cardPage = buildCardPage()
        layoutsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        setsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val layoutsPage = ScrollView(this).apply { clipChildren = false; clipToPadding = false; setPadding(0, dp(6), 0, dp(10)); addView(layoutsBox); Theme.unclip(this) }
        val setsPage = ScrollView(this).apply { clipChildren = false; clipToPadding = false; setPadding(0, dp(6), 0, dp(10)); addView(setsBox); Theme.unclip(this) }
        content.addView(cardPage)
        content.addView(layoutsPage)
        content.addView(setsPage)
        val deckBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(16)) }
        val deckView = ScrollView(this).apply { setPadding(0, dp(6), 0, dp(10)); clipToPadding = false; addView(deckBox) }
        content.addView(deckView)
        deckPage = DeckPage(this, deckBox, prefs, deckStore, { addToDeck(it) }, { testDeck(it) }, { editField(it) })
        pages = listOf(cardPage, layoutsPage, setsPage, deckView)
        screenRoot = root
        middle = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; addView(content) }
        sideColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        bottomBar = buildBottomBar() as LinearLayout
        arrange()
        Theme.noClip(root)
        setContentView(root)

        showTab(savedInstanceState?.getInt("tab") ?: 0)
        refreshLayoutsPage()
        refreshSetsPage()
        handler.postDelayed({ checkAppUpdate(); checkUpdates() }, 1500)

        if (crashFile.exists()) {
            val report = try { crashFile.readText() } catch (e: Exception) { "" }
            crashFile.delete()
            if (report.isNotBlank()) {
                val tv = label(report, 11f, Color.WHITE).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(dp(16), dp(12), dp(16), dp(12)) }
                ThemedBuilder(this).setTitle("The app crashed last time")
                    .setView(ScrollView(this).apply { addView(tv) }).setPositiveButton("Close", null).show()
            }
        }
        val saved = prefs.getString("tree", null)
        if (saved != null) {
            val uri = Uri.parse(saved)
            val stillAllowed = contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            if (stillAllowed) scan(uri)
        } else if (!prefs.getBoolean("setupAsked", false)) {
            prefs.edit().putBoolean("setupAsked", true).apply()
            handler.post {
                ThemedBuilder(this).setTitle("Set up TurtleBox GX")
                    .setMessage(if (bundledFiles().isNotEmpty()) "Choose or create a folder (for example “Turtlebox GX”). The app puts its layout files and an empty templates folder there; you can add your own templates later."
                        else "Choose or create a folder (for example “Turtlebox GX”). The app then offers to download the layout files from GitHub into it. Already have the files? Choose the folder that holds them.")
                    .setPositiveButton("Set up") { _, _ -> setupFolder() }
                    .setNegativeButton("Later", null).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        handler.postDelayed(poll, 300)
    }

    /**
     * Back closes what is open on the card before it leaves the app: the Move / Eraser window (as Done), then the
     * magnifier, then another tab goes back to the Card tab. Dialogs (menus, Layers, text box) close themselves.
     */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        editWindow?.let { it.done(); return }
        if (::cardView.isInitialized && cardView.magnify) { setMagnify(false); return }
        if (tab != 0) { showTab(0); return }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    /** Turning the phone keeps the screen as it is and only moves its parts (see the manifest's configChanges). */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::screenRoot.isInitialized) return
        setMagnify(false)
        arrange()
        cardView.insetBottom = 0
        refreshDock(true)
        Side.turned()
    }

    private fun View.detach() { (parent as? ViewGroup)?.removeView(this) }

    /**
     * Upright: header, page, tabs from top to bottom. Landscape: the tabs run down the left, and on the Card page the
     * card takes the full height with the header and the edit tiles in a column on the right.
     */
    private fun arrange() {
        val land = Side.land(this)
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val page = dockPage ?: return
        val cardArea = cardView.parent as View
        listOf(topBar, middle, bottomBar, cardSwitch, cardArea, dockOuter, sideColumn).forEach { it.detach() }

        screenRoot.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        bottomBar.orientation = if (land) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for (i in 0 until bottomBar.childCount) {
            bottomBar.getChildAt(i).layoutParams = if (land) LinearLayout.LayoutParams(match, 0, 1f) else LinearLayout.LayoutParams(0, match, 1f)
        }
        val content = middle.getChildAt(middle.childCount - 1)
        content.layoutParams = LinearLayout.LayoutParams(match, 0, 1f)
        if (land) {
            screenRoot.addView(bottomBar, LinearLayout.LayoutParams(dp(64), match))
            screenRoot.addView(middle, LinearLayout.LayoutParams(0, match, 1f))
        } else {
            screenRoot.addView(middle, LinearLayout.LayoutParams(match, 0, 1f))
            screenRoot.addView(bottomBar, LinearLayout.LayoutParams(match, dp(60)))
        }

        // A little over half of what is left of the tabs goes to the column; the card only needs its own shape.
        Side.width = if (land) ((dp(resources.configuration.screenWidthDp) - dp(64)) * 0.55f).toInt() else 0
        page.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        if (land) {
            page.addView(cardArea, LinearLayout.LayoutParams(0, match, 1f))
            page.addView(sideColumn, LinearLayout.LayoutParams(Side.width, match))
            sideColumn.addView(cardSwitch, LinearLayout.LayoutParams(match, wrap))
            sideColumn.addView(dockOuter, LinearLayout.LayoutParams(match, 0, 1f))
        } else {
            page.addView(cardSwitch, LinearLayout.LayoutParams(match, wrap))
            page.addView(cardArea, LinearLayout.LayoutParams(match, 0, 1f))
            page.addView(dockOuter, LinearLayout.LayoutParams(match, wrap))
        }
        dockChev.visibility = if (land) View.GONE else View.VISIBLE
        (modeButton.layoutParams as FrameLayout.LayoutParams).rightMargin = dp(if (land) 12 else 56)
        placeTopBar()
        applyDockSize(dockMode)
    }

    /** The header sits over the whole screen, except on the Card page in landscape, where it heads the side column. */
    private fun placeTopBar() {
        val land = Side.land(this)
        val home = when {
            !land -> screenRoot
            tab == 0 -> sideColumn
            else -> middle
        }
        if (topBar.parent === home) return
        topBar.detach()
        home.addView(topBar, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (land) 56 else 64)))
    }

    override fun onPause() {
        setMagnify(false)
        super.onPause()
        handler.removeCallbacks(poll)
        autosave()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
        autosave()
    }

    private val autoFile by lazy { File(filesDir, "autosave.msoe-set") }
    private val autoLock = Any()

    /** Keeps the card being edited on disk so rotating or closing the app never loses it. */
    private fun autosave() {
        val l = layout ?: return
        val st = state ?: return
        try {
            synchronized(autoLock) {
                val bytes = SetWriter.build(l, st)
                val tmp = File(filesDir, "autosave.tmp")
                tmp.writeBytes(bytes)
                tmp.renameTo(autoFile)
            }
        } catch (e: Throwable) {
        }
    }

    /** Restores the autosaved card. If the app died while doing this last time, the autosave is dropped instead. */
    private fun readAutosave(): CardSet? {
        if (prefs.getBoolean("restoring", false)) {
            prefs.edit().putBoolean("restoring", false).commit()
            autoFile.delete()
            return null
        }
        if (!autoFile.exists()) return null
        prefs.edit().putBoolean("restoring", true).commit()
        return try {
            CardSet.read(autoFile.readBytes())
        } catch (e: Throwable) {
            autoFile.delete()
            prefs.edit().putBoolean("restoring", false).commit()
            null
        }
    }

    private var watchedStamp: String? = null

    /** Size and edit time of the layout XML and of every template file, so any edit is noticed. */
    private fun watchStamp(x: Uri): String? = try {
        val d = DocumentFile.fromSingleUri(this, x)
        val sb = StringBuilder("${d?.lastModified()}:${d?.length()}")
        templatesDoc?.listFiles()?.forEach { t -> if (t.isFile) sb.append('|').append(t.name).append(':').append(t.lastModified()).append(':').append(t.length()) }
        if ((d?.lastModified() ?: 0L) == 0L) null else sb.toString()
    } catch (e: Exception) {
        null
    }

    /** Every few seconds: did the XML change? Reload it. Otherwise just refresh the "edited … ago" text. */
    private val poll = object : Runnable {
        override fun run() {
            val x = xmlUri
            val f = folderUri
            if (x != null && f != null && !scanning) {
                val stamp = watchStamp(x)
                if (stamp != null && stamp != watchedStamp) scan(f) else if (tab == 1) refreshLayoutsPage()
            }
            handler.postDelayed(this, 2500)
        }
    }

    // ---- shell ----

    private fun buildTopBar(): View = FrameLayout(this).apply {
        background = Theme.header(dp(16).toFloat(), dp(4).toFloat(), dp(10).toFloat())
        val row = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(18), dp(4))
        }
        val title = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        val name = label("TurtleBox", 18f, Theme.pink, bold = true).apply {
            includeFontPadding = false
            // Never wraps: with four header buttons the title gets less room.
            setSingleLine(true)
            maxLines = 1
            isAllCaps = true
            letterSpacing = 0.16f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        fun shade() {
            name.paint.shader = LinearGradient(0f, 0f, name.width.toFloat().coerceAtLeast(1f), 0f, Color.parseColor("#ff9bd0"), Theme.hot, Shader.TileMode.CLAMP)
            name.invalidate()
        }
        name.post { shade() }
        // Shrinks to fit beside the header buttons (big Display size, narrow phones) instead of being cut off.
        val fullPx = name.textSize
        title.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ ->
            if (r - l == or_ - ol) return@addOnLayoutChangeListener
            val avail = (r - l).toFloat()
            if (avail <= 0f) return@addOnLayoutChangeListener
            val probe = android.text.TextPaint(name.paint).apply { textSize = fullPx; shader = null }
            val need = probe.measureText(name.text.toString().uppercase()) + dp(2)
            val px = if (need <= avail) fullPx else (fullPx * avail / need).coerceAtLeast(fullPx * 0.5f)
            if (kotlin.math.abs(px - name.textSize) > 0.5f) {
                name.post { name.setTextSize(TypedValue.COMPLEX_UNIT_PX, px); name.post { shade() } }
            }
        }
        title.addView(name)
        title.addView(label("v${versionName()}", 11f, Theme.muted).apply { includeFontPadding = false; setPadding(0, dp(3), 0, 0) })
        row.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun action(kind: String, name: String, act: () -> Unit): FrameLayout {
            val b = headerButton(kind, name, act = act)
            row.addView(b, LinearLayout.LayoutParams(dp(42), dp(36)).apply { leftMargin = dp(7) })
            return b
        }
        action("clear", "Clear") { clearCard() }
        action("save", "Save") { saveMenu() }
        action("eye", "Preview") { showPreview() }
        magnifyBtn = action("zoom", "Magnifier") { setMagnify(!(cardView.magnify)) }
        addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** A header button: the slanted box with an icon. */
    private fun headerButton(kind: String, name: String, shadow: Boolean = true, act: () -> Unit) = FrameLayout(this).apply {
        background = Theme.field(dp(8).toFloat(), dp(1).toFloat() * 1.5f, if (shadow) dp(4).toFloat() else 0f)
        isClickable = true
        contentDescription = name
        setOnClickListener { act() }
        addView(HotIcon(this@MainActivity, kind), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
    }

    private var magnifyBtn: FrameLayout? = null
    private var magnifyPop: android.widget.PopupWindow? = null

    /**
     * The magnifier: while on, the card only zooms and moves (drag, pinch, double-tap), and a dropdown under the
     * button offers Fit, zoom in and zoom out. Layer editing, the eraser and text boxes get no touches meanwhile.
     */
    private fun setMagnify(on: Boolean) {
        if (!::cardView.isInitialized) return
        cardView.magnify = on
        val b = magnifyBtn ?: return
        b.background = if (on) Theme.on(cut = dp(8).toFloat()) else Theme.field(dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
        magnifyPop?.dismiss()
        magnifyPop = null
        if (!on) return
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun item(kind: String, name: String, act: () -> Unit) {
            col.addView(headerButton(kind, name, shadow = false, act = act), LinearLayout.LayoutParams(dp(42), dp(36)).apply { topMargin = dp(6) })
        }
        item("fit", "Fit") { cardView.resetZoom() }
        item("zoomin", "Zoom in") { cardView.zoomIn() }
        item("zoomout", "Zoom out") { cardView.zoomOut() }
        // Not focusable and not closed by outside touches: the card stays usable for moving and pinching.
        val pop = android.widget.PopupWindow(col, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        pop.isOutsideTouchable = false
        pop.isClippingEnabled = true
        pop.elevation = 0f
        pop.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        b.post { if (cardView.magnify && !isFinishing) pop.showAsDropDown(b, 0, dp(2)) }
        magnifyPop = pop
    }

    /** The Save button: one menu for the two ways to save the card. */
    private fun saveMenu() {
        ThemedBuilder(this).setTitle("Save")
            .setItems(arrayOf("Save as set", "Save as image")) { _, i -> if (i == 0) saveSet() else saveImage() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun clearCard() {
        if (layout == null) return toast("Choose a layout folder first.")
        ThemedBuilder(this).setTitle("Clear card?")
            .setMessage("This resets the card to the layout's defaults. Anything not saved to a set is lost.")
            .setPositiveButton("Clear") { _, _ -> renderCard(null, true) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun buildBottomBar(): View {
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Theme.navColor()) }
        val icons = ArrayList<HotIcon>()
        val labels = ArrayList<TextView>()
        val marks = ArrayList<View>()
        listOf("card" to "Card", "layouts" to "Layouts", "sets" to "Sets", "deck" to "Deck").forEachIndexed { i, (kind, name) ->
            val wrap = FrameLayout(this)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setOnClickListener { showTab(i) }
            }
            val ic = HotIcon(this, kind)
            val tx = label(name, 12f, Theme.muted).apply { gravity = Gravity.CENTER; includeFontPadding = false }
            col.addView(ic, LinearLayout.LayoutParams(dp(22), dp(22)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(2) })
            col.addView(tx, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            wrap.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val mark = View(this).apply { background = Theme.on(slant = dp(3).toFloat()) }
            if (kind == "layouts") {
                // The update dot, at the top right of the icon.
                val dot = View(this).apply {
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Theme.pink) }
                    visibility = View.GONE
                }
                wrap.addView(dot, FrameLayout.LayoutParams(dp(9), dp(9), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dp(8); leftMargin = dp(16) })
                layoutsDot = dot
            }
            icons.add(ic)
            labels.add(tx)
            marks.add(mark)
            bar.addView(wrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        tabIcons = icons
        tabLabels = labels
        tabMarks = marks
        return bar
    }

    private fun showTab(i: Int) {
        if (i != 0) setMagnify(false)
        tab = i
        placeTopBar()
        pages.forEachIndexed { n, p -> p.visibility = if (n == i) View.VISIBLE else View.GONE }
        tabIcons.forEachIndexed { n, ic -> ic.gradient = n == i }
        tabMarks.forEachIndexed { n, m -> m.visibility = if (n == i) View.VISIBLE else View.INVISIBLE }
        tabLabels.forEachIndexed { n, t ->
            t.setTextColor(if (n == i) Theme.pink else Theme.muted)
            t.typeface = if (n == i) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        if (i == 1) { refreshLayoutsPage(); checkUpdates() }
        if (i == 2) { refreshSetsPage(); scanSetsFolder() }
        if (i == 3) deckPage.refresh()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    // ---- Card page ----

    private fun buildCardPage(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (Theme.glass) Color.TRANSPARENT else Theme.ground)
        }
        cardView = CardView(this).apply {
            hint = "Open the Layouts tab and choose\nthe folder with your layout files."
            onTapCard = { fx, fy -> onTap(fx, fy) }
            onFlipped = { showOtherSide() }
        }
        cardSwitch = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(2))
            visibility = View.GONE
        }
        page.addView(cardSwitch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Undo and redo float in the card area's top left corner.
        val cardArea = FrameLayout(this)
        cardArea.addView(cardView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        undoBtn = headerButton("undo", "Undo") { undoRedo(false) }
        redoBtn = headerButton("redo", "Redo") { undoRedo(true) }
        steps.addView(undoBtn, LinearLayout.LayoutParams(dp(40), dp(36)))
        steps.addView(redoBtn, LinearLayout.LayoutParams(dp(40), dp(36)).apply { topMargin = dp(8) })
        cardArea.addView(steps, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(8), dp(8), 0, 0) })
        refreshSteps()
        page.addView(cardArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        statusLine = label("", 11f, Theme.muted).apply {
            setPadding(dp(16), dp(6), dp(16), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setOnClickListener { showDetails() }
        }
        // The edit dock: a row of tiles that opens into a grid.
        dockOuter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        dockInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Theme.dock(dp(16).toFloat(), dp(4).toFloat(), dp(10).toFloat())
            setPadding(0, dp(4), 0, 0)
        }
        // The handle stays put while the body is rebuilt, so a drag is never interrupted.
        val handle = FrameLayout(this)
        dockPill = TextView(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), 0, dp(16), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = true
            letterSpacing = 0.1f
            setTextColor(Theme.pink)
            maxLines = 1
            maxWidth = dp(230)
            ellipsize = android.text.TextUtils.TruncateAt.END
            background = Theme.choice(false, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
            setOnClickListener { showTemplateDialog() }
        }
        handle.addView(dockPill, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28), Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = dp(12) })
        dockChev = FrameLayout(this).apply {
            background = Theme.field(dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
            isClickable = true
        }
        handle.addView(dockChev, FrameLayout.LayoutParams(dp(36), dp(28), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = dp(12) })
        modeButton = TextView(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = true
            maxLines = 1
            maxWidth = dp(112)
            ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE
            setOnClickListener { tapModeButton() }
            setOnLongClickListener { holdModeButton() }
        }
        handle.addView(modeButton, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = dp(56) })
        var downY = 0f
        var startH = 0
        var moving = false
        var lastH = 0
        var lastM = 1
        dockChev.setOnTouchListener { v, e ->
            val pageH = (dockPage?.height ?: 0).let { if (it > 0) it else (resources.displayMetrics.heightPixels * 0.8f).toInt() }
            val maxH = (pageH * 0.62f).toInt()
            val miniH = dp(44)
            val row = if (rowH > 0) rowH else dp(160)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY; moving = false
                    startH = dockOuter.height
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - downY
                    if (Math.abs(dy) > dp(6)) moving = true
                    if (moving) {
                        val h = (startH - dy).toInt().coerceIn(miniH, maxOf(miniH, maxH))
                        val m = when {
                            h < (miniH + row) / 2 -> 0
                            h < row + dp(60) -> 1
                            else -> 2
                        }
                        lastH = h
                        lastM = m
                        dragHeight = h
                        applyDockSize(m, h)
                        refreshDock(false, m)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (moving) {
                        if (lastM == 2) prefs.edit().putFloat("dock_frac", (lastH.toFloat() / pageH).coerceIn(0.2f, 0.62f)).apply()
                        setDockMode(lastM)
                    } else if (e.actionMasked == MotionEvent.ACTION_UP) {
                        flipDock()
                    }
                    moving = false
                }
            }
            true
        }
        dockHandle = handle
        dockBody = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dockInner.addView(handle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
        dockInner.addView(dockBody, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dockOuter.addView(dockInner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page.addView(dockOuter, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dockPage = page
        refreshDock(true)
        return page
    }

    // ---- the cards of a spread ----

    /** The spread the card is drawn as right now (Rush Maximum, say), or null. */
    private fun spreadNow(): Spread? {
        val l = layout ?: return null
        val st = state ?: return null
        return if (builder != null) null else l.spreadFor(Ctx(l, st.values))
    }

    /** Shows the mode button while a spread with `<mode>` entries holds, whichever mode it is in. */
    private fun refreshModeButton() {
        if (!::modeButton.isInitialized) return
        val l = layout
        val st = state
        val rule = if (l == null || st == null || builder != null) null else l.spreadRuleFor(Ctx(l, st.values))
        val mode = rule?.modeFor(st?.values?.get(Spread.MODE_KEY))
        // A double-sided card uses the same spot for its flip button, naming the side shown.
        if (rule != null && rule.flip != null) {
            val now = rule.inMode(st?.values?.get(Spread.MODE_KEY))
            val side = if (now.flat) "Both" else selectedCard(now).label
            modeButton.visibility = View.VISIBLE
            dockPill.maxWidth = dp(165)
            modeButton.text = "\u27F2  $side"
            modeButton.setTextColor(if (now.flat) Theme.onPink else Color.WHITE)
            modeButton.background = Theme.choice(now.flat, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
            modeButton.contentDescription = if (now.flat) "Showing both sides. Tap to show one." else "Flip card, now showing $side. Hold to show both."
            return
        }
        modeButton.visibility = if (mode == null) View.GONE else View.VISIBLE
        // The template pill gives up some width so the two do not overlap on a narrow phone.
        dockPill.maxWidth = dp(if (mode == null) 230 else 165)
        if (rule == null || mode == null) return
        // Unfilled only when the mode is the plain single card.
        val on = rule.inMode(mode.label).cards.let { it.size > 1 || !it.first().isMain }
        modeButton.text = if (rule.listOnTap || rule.listOnHold) "${mode.label}  ▴" else mode.label
        modeButton.setTextColor(if (on) Theme.onPink else Color.WHITE)
        modeButton.background = Theme.choice(on, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
        modeButton.contentDescription = "Card layout: ${mode.label}. " + when {
            rule.listOnTap -> "Tap to choose."
            rule.listOnHold -> "Tap to change, hold to choose."
            else -> "Tap to change."
        }
    }

    /** Goes to the next mode, or with `button="dropdown"` lists them all. */
    private fun tapModeButton() {
        val l = layout ?: return
        val st = state ?: return
        val rule = l.spreadRuleFor(Ctx(l, st.values)) ?: return
        if (rule.flip != null) {
            // The turning needs both sides drawn; without them just change sides.
            val now = rule.inMode(st.values[Spread.MODE_KEY])
            if (now.flat) showBothSides(false)
            else if (cardView.flip != null) cardView.flipOver() else selectCard(otherSide(now))
            return
        }
        if (rule.listOnTap) showModeList(rule) else setSpreadMode(rule.nextMode(st.values[Spread.MODE_KEY]) ?: return)
    }

    /** `button="hybrid"`: holding the button lists the modes. False leaves the hold to count as a tap. */
    private fun holdModeButton(): Boolean {
        val l = layout ?: return false
        val st = state ?: return false
        val rule = l.spreadRuleFor(Ctx(l, st.values)) ?: return false
        if (rule.flip != null) {
            showBothSides(!rule.inMode(st.values[Spread.MODE_KEY]).flat)
            return true
        }
        if (!rule.listOnHold) return false
        showModeList(rule)
        return true
    }

    private fun showModeList(rule: Spread) {
        val current = rule.modeFor(state?.values?.get(Spread.MODE_KEY))
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val scroll = ScrollView(this).apply {
            background = Theme.dock(dp(12).toFloat(), dp(4).toFloat(), dp(10).toFloat())
            addView(list)
        }
        val pop = android.widget.PopupWindow(scroll, dp(180), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pop.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        pop.isOutsideTouchable = true
        for (mode in rule.modes) {
            val on = mode === current
            val row = TextView(this).apply {
                text = mode.label
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, dp(10), 0)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(if (on) Theme.onPink else Color.WHITE)
                background = Theme.choice(on, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(3).toFloat())
                isSelected = on
                setOnClickListener {
                    pop.dismiss()
                    setSpreadMode(mode.label)
                }
            }
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        // The button sits low on the screen, so the list always opens upwards; a long one scrolls in the room there is.
        val at = IntArray(2)
        modeButton.getLocationInWindow(at)
        scroll.measure(
            View.MeasureSpec.makeMeasureSpec(dp(180), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        pop.height = minOf(scroll.measuredHeight, (at[1] - dp(32)).coerceAtLeast(dp(92)))
        pop.showAtLocation(modeButton, Gravity.TOP or Gravity.START, (at[0] + modeButton.width - dp(180)).coerceAtLeast(dp(8)), at[1] - pop.height - dp(4))
    }

    private fun setSpreadMode(label: String) {
        val st = state ?: return
        st.values[Spread.MODE_KEY] = label
        if (spreadNow()?.cardAt(cardPos.first, cardPos.second) == null) cardPos = 0 to 0
        refreshSwitch(spreadNow())
        refreshDock(true)
        renderState(st)
    }

    /** A double-sided card laid out like a spread ([both]), or back to one side at a time. */
    private fun showBothSides(both: Boolean) {
        val st = state ?: return
        // The side being edited stays the one being edited, wherever it now sits.
        val back = spreadNow()?.let { selectedCard(it).isBack } ?: false
        st.values[Spread.MODE_KEY] = if (both) Spread.FLAT else ""
        cardPos = spreadNow()?.cards?.firstOrNull { it.isBack == back }?.let { it.x to it.y } ?: (0 to 0)
        cardView.flip = null
        cardView.resetZoom()
        refreshSwitch(spreadNow())
        refreshDock(true)
        renderState(st)
    }

    private fun otherSide(s: Spread): Spread.Card = s.cards.first { it !== selectedCard(s) }

    /** The card was turned over: the menus and tiles now edit the side that shows. */
    private fun showOtherSide() {
        val s = spreadNow() ?: return
        if (s.stacked) selectCard(otherSide(s))
    }

    private fun selectedCard(s: Spread): Spread.Card = s.cardAt(cardPos.first, cardPos.second) ?: s.cards.first()

    /** The settings the menus edit: the selected card's own (with the shared ones), or simply the card's. */
    private fun editing(): CardState? {
        val st = state ?: return null
        val l = layout ?: return st
        val s = spreadNow() ?: return st
        val c = selectedCard(s)
        return if (c.isMain) st else CardState(s.view(l, c, st.values), st.files)
    }

    private fun selectCard(card: Spread.Card, flash: Boolean = true) {
        val s = spreadNow() ?: return
        cardPos = card.x to card.y
        if (flash && !s.stacked) cardView.flash(
            RectF(
                (card.x - s.minX).toFloat() / s.cols, (card.y - s.minY).toFloat() / s.rows,
                (card.x - s.minX + 1f) / s.cols, (card.y - s.minY + 1f) / s.rows,
            ),
        )
        refreshSwitch(s)
        refreshDock(true)
        state?.let { renderState(it) }
    }

    /** The switch above the card: one button per card, the selected one filled. Up to three in a row, else by rows. */
    private fun refreshSwitch(s: Spread?) {
        if (!::cardSwitch.isInitialized) return
        val sel = s?.let { selectedCard(it) }
        val sig = if (s == null) "" else s.cards.joinToString("|") { "${it.x},${it.y},${it.label}" } + "#${sel?.x},${sel?.y}"
        // A mode with no side cards has nothing to switch between.
        val show = s != null && !s.stacked && s.cards.size > 1
        cardSwitch.visibility = if (show) View.VISIBLE else View.GONE
        if (s == null || !show || sig == switchSig) return
        switchSig = sig
        cardSwitch.removeAllViews()
        val rows = if (s.cards.size <= 3) listOf(s.cards) else s.cards.groupBy { it.y }.toSortedMap().values.toList()
        for (cards in rows) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (card in cards) {
                val on = card.x == sel?.x && card.y == sel?.y
                val b = TextView(this).apply {
                    text = card.label
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(if (on) Theme.onPink else Color.WHITE)
                    background = Theme.choice(on, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(3).toFloat())
                    contentDescription = if (on) "${card.label} card, selected" else "Edit the ${card.label} card"
                    isSelected = on
                    setOnClickListener { selectCard(card) }
                }
                row.addView(b, LinearLayout.LayoutParams(0, dp(34), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            cardSwitch.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    // ---- edit dock ----

    private fun dockTiles(): List<Tile> {
        val t = layout?.tiles ?: emptyList()
        val base = if (t.isEmpty()) {
            // The default tiles, only for menus this layout has (a blank-slate template may have none: then only Layers).
            listOf(
                Tile("cardtextmenu", "Effect text", "text", null, false), Tile("namemenu", "Name", "name", null, false),
                Tile("atkdef", "Stats", "stats", null, false), Tile("cardbg", "Frame", "frame", null, false),
            ).filter { layout?.datas?.containsKey(it.menu) == true }
        } else {
            // <tile when="..."> shows only on cards where the condition is true.
            val l = layout
            val st = editing()
            t.filter { tile ->
                val w = tile.whenExpr ?: return@filter true
                if (l == null || st == null) true else Expr.eval(w, Ctx(l, st.values))
            }
        }
        return if (base.none { it.menu == "@layers" }) base + Tile("@layers", "Layers", "layers", null, false) else base
    }

    /** True when something in the menu differs from its default (shown as a dot on the tile). */
    private fun menuChanged(menu: String, seen: MutableSet<String> = HashSet()): Boolean {
        val l = layout ?: return false
        val st = editing() ?: return false
        if (menu == "@layers") return ImageLayers.read(st.values).isNotEmpty()
        if (!seen.add(menu)) return false
        val d = l.datas[menu] ?: return false
        if (d.type == "multi_select" || d.type == "togglegrid") return d.items.any { (_, v) -> v.isNotEmpty() && menuChanged(v, seen) }
        val cur = st.values[menu] ?: return false
        return cur != (d.default ?: "")
    }

    private fun tileStatus(t: Tile): String? {
        val l = layout
        val st = editing()
        if (t.menu == "@layers") {
            if (st == null) return null
            val n = ImageLayers.read(st.values).size
            return if (n == 0) "none" else if (n == 1) "1 image" else "$n images"
        }
        if (l == null || st == null) return null
        val g = l.datas[t.menu]
        if (t.status == null && g != null && g.type == "togglegrid") {
            val cells = g.items.map { it.second }.filter { it.isNotEmpty() && it != g.master }.mapNotNull { l.datas[it] }
            val on = cells.count { c ->
                val oo = c.offOn()
                oo != null && (st.values.inherited(c.name) ?: c.default ?: "") == oo.second
            }
            return "$on of ${cells.size} on"
        }
        val raw = t.status ?: return null
        // A status that is just one dropdown field shows the choice's name rather than its stored value.
        Regex("^\\{\\{([^{}]+)\\}\\}$").find(raw.trim())?.let { m ->
            val d = l.datas[m.groupValues[1]]
            if (d != null && d.items.isNotEmpty() && d.type != "multi_select" && d.type != "togglegrid") {
                val v = st.values[d.name] ?: Ctx(l, st.values).value(d.name)
                val shown = d.items.firstOrNull { it.second == v }?.first ?: v
                return shown.trim().ifBlank { null }
            }
        }
        val out = Ctx(l, st.values).sub(raw).trim()
        return if (out.isBlank() || out.contains("{{")) null else out
    }

    private fun setDockMode(m: Int) {
        val e = prefs.edit().putInt("dock_mode", m)
        if (m > 0) e.putInt("dock_last", m)
        e.apply()
        dragHeight = -1
        applyDockSize(m)
        refreshDock(true)
    }

    /** Chevron tap: closed, then the tile row, then the grid, then closed again. */
    private fun flipDock() {
        setDockMode((dockMode + 1) % 3)
    }

    private fun showTemplateDialog() {
        val names = listOf("") + templates.keys
        val labels = (listOf(layout?.styleInfo?.get("label")?.ifBlank { null } ?: "Default (base layout)") + templates.values.map { it.label }).toTypedArray()
        ThemedBuilder(this).setTitle("Template")
            .setSingleChoiceItems(labels, names.indexOf(selectedTemplate).coerceAtLeast(0)) { d, i -> d.dismiss(); selectTemplate(names[i]) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun tileView(t: Tile, status: String?, changed: Boolean, icons: Assets?, refs: MutableList<TileRef>): View {
        val box = FrameLayout(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = Theme.tile(dp(16).toFloat(), dp(1).toFloat() * 1.5f, dp(5).toFloat(), t.fromTemplate)
        }
        val icon = HotIcon(this, t.icon)
        // An icon with a dot in its name is a picture file (png, webp, jpg) from the card, template or layout assets.
        if (t.icon.contains('.')) icon.bitmap = try { icons?.bitmap(t.icon) } catch (e: Exception) { null }
        col.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        col.addView(label(t.label, 13f, Color.WHITE, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        val st = label(status ?: "", 11f, Theme.muted).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = -1; isSelected = true; visibility = if (status == null) View.GONE else View.VISIBLE }
        col.addView(st)
        box.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val dot = View(this).apply {
            setBackgroundColor(Theme.pink)
            rotation = 45f
            visibility = if (changed) View.VISIBLE else View.GONE
        }
        box.addView(dot, FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(10), dp(24), 0) })
        box.isClickable = true
        box.setOnClickListener { if (t.menu == "@layers") openLayers() else openEditor(t.menu) }
        refs.add(TileRef(t.menu, st, dot, box, t.label))
        applyTileText(refs.last(), status, changed)
        return box
    }

    private fun applyTileText(r: TileRef, status: String?, changed: Boolean) {
        if (status == null) r.status.visibility = View.GONE else { r.status.text = status; r.status.visibility = View.VISIBLE }
        r.dot.visibility = if (changed) View.VISIBLE else View.GONE
        r.box.contentDescription = r.label + (if (status != null) ", $status" else "") + if (changed) ", changed" else ""
    }

    /** Sizes the dock: the handle row only (mode 0), as tall as its tile row (1), or a free height up to most of the screen (2). */
    private fun applyDockSize(m: Int, liveH: Int = -1) {
        if (!::dockInner.isInitialized) return
        val outer = dockOuter.layoutParams as LinearLayout.LayoutParams
        val cardArea = cardView.parent as View
        val cardLp = cardArea.layoutParams as LinearLayout.LayoutParams
        val inner = dockInner.layoutParams as LinearLayout.LayoutParams
        val body = dockBody.layoutParams as LinearLayout.LayoutParams
        // Landscape: the tiles are always the grid, filling the side column.
        val land = Side.land(this)
        val grid = land || m == 2
        if (land) {
            outer.height = 0
            outer.weight = 1f
        } else if (grid) {
            val pageH = (dockPage?.height ?: 0).let { if (it > 0) it else (resources.displayMetrics.heightPixels * 0.8f).toInt() }
            outer.height = if (liveH > 0) liveH else (pageH * prefs.getFloat("dock_frac", 0.5f)).toInt()
            outer.weight = 0f
        } else {
            outer.height = ViewGroup.LayoutParams.WRAP_CONTENT
            outer.weight = 0f
        }
        cardLp.weight = 1f
        inner.height = if (grid) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        body.height = if (grid) 0 else ViewGroup.LayoutParams.WRAP_CONTENT
        body.weight = if (grid) 1f else 0f
        dockBody.visibility = if (m == 0 && !land) View.GONE else View.VISIBLE
        dockOuter.layoutParams = outer
        cardArea.layoutParams = cardLp
        dockInner.layoutParams = inner
        dockBody.layoutParams = body
    }

    private fun refreshDock(force: Boolean = false, mode: Int? = null) {
        if (!::dockInner.isInitialized) return
        refreshModeButton()
        val tiles = dockTiles()
        val m = if (Side.land(this)) 2 else mode ?: dockMode
        val info = tiles.map { Triple(it, tileStatus(it), menuChanged(it.menu)) }
        val tlabel = templates[selectedTemplate]?.label ?: layout?.styleInfo?.get("label")?.ifBlank { null } ?: "Default"
        val struct = m.toString() + "|" + tlabel + "|" + selectedTemplate + "|" + info.joinToString(";") { "${it.first.menu}/${it.first.label}/${it.first.icon}/${it.first.fromTemplate}" }
        val sig = struct + "#" + info.joinToString(";") { "${it.second}/${it.third}" }
        if (!force && sig == dockSig) return
        dockSig = sig
        // Only text or dots changed: update the tiles where they are, so nothing blinks.
        if (!force && struct == dockStructSig && tileRefs.size == info.size) {
            for ((k, r) in tileRefs.withIndex()) applyTileText(r, info[k].second, info[k].third)
            return
        }
        dockStructSig = struct
        val refs = ArrayList<TileRef>()
        val icons: Assets? = if (info.any { it.first.icon.contains('.') }) {
            try { Assets(zipFile, state?.files ?: emptyMap(), cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents()) } catch (e: Exception) { null }
        } else {
            null
        }
        val keepScroll = dockScroll
        (statusLine.parent as? ViewGroup)?.removeView(statusLine)
        dockBody.removeAllViews()
        if (mode == null) applyDockSize(m)
        dockHandle.contentDescription = "Edit tiles"

        // Template pill (left) and two-state chevron (right) live in the handle row.
        dockPill.text = "Template  ›  $tlabel"
        dockPill.visibility = View.VISIBLE
        dockChev.removeAllViews()
        dockChev.contentDescription = when (m) { 0 -> "Show the edit tiles in a row"; 1 -> "Show the edit tiles in a grid"; else -> "Close the edit tiles" } + ". Drag to resize."
        dockChev.addView(HotIcon(this, when (m) { 0 -> "up"; 1 -> "right"; else -> "down" }), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))

        if (m == 0) {
            tileRefs = emptyList()
        } else if (m == 2) {
            val wide = if (Side.land(this)) Side.width else resources.displayMetrics.widthPixels
            val cols = maxOf(3, (wide / resources.displayMetrics.density / 130f).toInt())
            val grid = android.widget.GridLayout(this).apply {
                columnCount = cols
                setPadding(dp(10), dp(6), dp(10), dp(10))
            }
            for ((t, status, changed) in info) {
                val lp = android.widget.GridLayout.LayoutParams(
                    android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                    android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f),
                ).apply { width = 0; height = dp(88); setMargins(dp(4), dp(4), dp(4), dp(4)) }
                grid.addView(tileView(t, status, changed, icons, refs), lp)
            }
            val sv = object : ScrollView(this) {
                // Tiles may glow sideways but must not scroll out over the card or the template button.
                override fun dispatchDraw(canvas: android.graphics.Canvas) {
                    canvas.save()
                    canvas.clipRect(-dp(16), scrollY, width + dp(16), scrollY + height)
                    super.dispatchDraw(canvas)
                    canvas.restore()
                }
                override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); dockScroll = t }
            }
            sv.addView(grid)
            dockBody.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            sv.post { sv.scrollTo(0, keepScroll) }
        } else {
            dockOuter.post { rowH = dockOuter.height }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(14), dp(2), dp(14), dp(12))
            }
            for ((t, status, changed) in info) {
                row.addView(tileView(t, status, changed, icons, refs), LinearLayout.LayoutParams(dp(92), dp(76)).apply { rightMargin = dp(8) })
            }
            val hs = object : HorizontalScrollView(this) {
                override fun dispatchDraw(canvas: android.graphics.Canvas) {
                    canvas.save()
                    canvas.clipRect(scrollX, -dp(16), scrollX + width, height + dp(16))
                    super.dispatchDraw(canvas)
                    canvas.restore()
                }
                override fun onScrollChanged(l: Int, t: Int, ol: Int, ot: Int) { super.onScrollChanged(l, t, ol, ot); dockScroll = l }
            }
            hs.isHorizontalScrollBarEnabled = false
            hs.addView(row)
            dockBody.addView(hs, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            hs.post { hs.scrollTo(keepScroll, 0) }
        }
        if (m != 0) tileRefs = refs
        try { icons?.close() } catch (e: Exception) { }
        Theme.noClip(dockBody)
        statusLine.setPadding(dp(16), dp(6), dp(16), dp(8))
        if (m != 0) dockBody.addView(statusLine, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun setStatus(s: String) {
        fullStatus = s
        statusLine.text = s.lineSequence().firstOrNull { it.isNotBlank() } ?: ""
    }

    private fun showDetails() {
        val tv = label(fullStatus.ifBlank { "Nothing yet." }, 13f, Color.WHITE).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        ThemedBuilder(this).setTitle("Details").setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Close", null).show()
    }

    private fun showPreview() {
        val b = lastBmp ?: return toast("Nothing to preview yet.")
        val d = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        d.setContentView(
            ImageView(this).apply {
                setBackgroundColor(Theme.ground)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(b)
                setOnClickListener { d.dismiss() }
            },
        )
        d.show()
    }

    // ---- image layers ----

    private fun openLayers() {
        val l = layout
        val st = state
        if (l == null || st == null) return toast("Choose a layout folder first.")
        val panel = LayersPanel(
            this, l, st,
            onChanged = { renderState(st) },
            pickImage = { replaceId ->
                pendingLayerReplace = replaceId
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_LAYER)
            },
            startEdit = { layer, all -> beginLayerEdit(layer, all) },
            startErase = { layer, all -> beginLayerEdit(layer, all, erase = true) },
            addText = { addTextLayer() },
            addFrame = { chooseFrameKind() },
            addTextIn = { id -> addTextLayer(id) },
            onTop = { topY ->
                // Opened or closed: frame outlines show only while it is open (posted, so isOpen is up to date).
                cardView.post { layout?.let { lo -> state?.let { s -> updateFrameOutlines(lo, s) } } }
                fitCardAbove(topY)
                cardView.invalidate()
            },
            editEffects = { layer -> editLayerEffects(layer) { openLayers() } },
            editText = { layer ->
                layersPanel?.close()
                openEditor("layermenu_" + TextLayers.tm(layer.id))
            },
        )
        layersPanel = panel
        panel.show()
    }

    /** Draws the card above a bottom panel whose top is at [topY] on screen; -1 gives it the whole area again. */
    private fun fitCardAbove(topY: Int) {
        // In landscape the menus are beside the card, so it keeps its whole area.
        if (topY < 0 || Side.land(this)) {
            cardView.insetBottom = 0
        } else {
            val loc = IntArray(2)
            cardView.getLocationOnScreen(loc)
            cardView.insetBottom = (loc[1] + cardView.height - topY).coerceIn(0, maxOf(0, cardView.height - dp(60)))
        }
    }

    /** Layer Effects for a picture layer (around its shape) or a text layer; [back] runs when it is closed. */
    private fun editLayerEffects(layer: Layer, back: () -> Unit) {
        val l = layout ?: return
        val st = state ?: return
        // One Layer Effects editor: around a picture's shape, or a text layer's own letters.
        if (layer.isText) syncText(l, st)
        val key = if (layer.isText) "style_${TextLayers.tm(layer.id)}" else "style_il${layer.id}"
        NameStyleEditor(
            this, l, st, key, { renderState(st) },
            { maps ->
                val a = Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
                try {
                    val r = Renderer(l, Ctx(l, st.values), a, st.values)
                    if (layer.isText) textStylePreview(r, l, st, layer.id, maps) else r.previewImage(maps, layer, 360, 110)
                } finally {
                    a.close()
                }
            },
            { kind, done -> importForEffects(kind, done) },
            { topY -> fitCardAbove(topY) },
        ) { back() }.show()
    }

    /** The Artwork menu's editor: an Overframe Move, Eraser or Layer Effects closes it and reopens it afterwards. */
    private var currentEditor: Editor? = null

    private fun hideArtworkMenu() {
        currentEditor?.menuDialog?.dismiss()
    }

    private fun reopenArtworkMenu() = openEditor("artwork")

    /** The Overframe row inside the open Artwork menu, kept so it can refresh when the picture changes. */
    private var overframeRow: LayersPanel? = null

    /** The Overframe picture's row inside the Artwork menu: the same row as on the Layers page, minus its index and duplicate/delete. */
    private fun overframePanel(box: LinearLayout) {
        val l = layout ?: return
        val st = state ?: return
        overframeRow = LayersPanel(
            this, l, st,
            onChanged = { renderState(st) },
            pickImage = { replaceId ->
                pendingLayerReplace = replaceId
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_LAYER)
            },
            startEdit = { layer, all -> hideArtworkMenu(); beginLayerEdit(layer, all, onFinish = { reopenArtworkMenu() }) },
            startErase = { layer, all -> hideArtworkMenu(); beginLayerEdit(layer, all, erase = true, onFinish = { reopenArtworkMenu() }) },
            editEffects = { layer -> hideArtworkMenu(); editLayerEffects(layer) { reopenArtworkMenu() } },
        )
        overframeRow?.embedOverframe(box)
    }

    /** Adds a point text layer in the middle of the card, in front of everything, and opens its settings. */
    private fun addTextLayer(parent: String = "") {
        val l = layout ?: return
        val st = state ?: return
        val all = ImageLayers.read(st.values)
        val id = ImageLayers.newId()
        val top = maxOf(l.elements.maxOfOrNull { it.index } ?: 0f, all.maxOfOrNull { it.z } ?: 0f)
        val n = all.count { it.isText } + 1
        val canvas = all.firstOrNull { it.id == parent && it.isCanvas }
        val layer = Layer(id, "Text $n", if (canvas != null) (ImageLayers.childrenOf(canvas, all).maxOfOrNull { it.z } ?: 0f) + 1f else top + 1f, kind = "text")
        layer.cx = if (canvas != null) 0f else l.width / 2f
        layer.cy = if (canvas != null) 0f else l.height / 2f
        if (canvas != null) layer.parent = canvas.id
        layer.w = 120f * l.unit
        layer.h = 30f * l.unit
        all.add(layer)
        ImageLayers.write(st.values, all)
        TextLayers.newValues(st.values, l, id, "Text")
        syncText(l, st)
        renderState(st)
        layersPanel?.close()
        openEditor("layermenu_" + TextLayers.tm(id))
    }

    /** "+ Frame": an Image frame (one picture that fits into it) or a Canvas (layers inside it). */
    private fun chooseFrameKind() {
        ThemedBuilder(this).setTitle("Add a frame")
            .setItems(arrayOf(
                "Image frame\nHolds one picture: Fit, Fill or Stretch",
                "Canvas\nHolds layers: they move inside it and are trimmed at its edge",
            )) { _, i -> addFrameLayer(if (i == 0) "frame" else "canvas") }
            .setNegativeButton("Cancel", null).show()
    }

    /** Adds an empty frame or canvas in the middle of the card, in front of everything. */
    private fun addFrameLayer(kind: String = "frame") {
        val l = layout ?: return
        val st = state ?: return
        val all = ImageLayers.read(st.values)
        val top = maxOf(l.elements.maxOfOrNull { it.index } ?: 0f, all.maxOfOrNull { it.z } ?: 0f)
        val n = all.count { it.kind == kind } + 1
        val layer = Layer(ImageLayers.newId(), (if (kind == "canvas") "Canvas " else "Frame ") + n, top + 1f, kind = kind)
        layer.cx = l.width / 2f
        layer.cy = l.height / 2f
        layer.w = l.width * (if (kind == "canvas") 0.6f else 0.45f)
        layer.h = l.width * (if (kind == "canvas") 0.6f else 0.45f)
        all.add(layer)
        ImageLayers.write(st.values, all)
        renderState(st)
        layersPanel?.refresh()
    }

    /** Adds a layer (or replaces the picture of [replaceId]) from PNG bytes, fitted to the whole card. */
    private fun storeLayer(png: ByteArray, replaceId: String?) {
        val l = layout ?: return
        val st = state ?: return
        val all = ImageLayers.read(st.values)
        val (bw, bh) = ImageLayers.size(png)
        val existing = all.firstOrNull { it.id == replaceId }
        val canvas = replaceId?.takeIf { it.startsWith("canvas:") }?.let { id -> all.firstOrNull { it.id == id.removePrefix("canvas:") && it.isCanvas } }
        if (canvas != null) {
            // Into a canvas: fitted inside it, in its middle, in front of its other layers.
            val layer = Layer(ImageLayers.newId(), "Layer ${all.size + 1}", (ImageLayers.childrenOf(canvas, all).maxOfOrNull { it.z } ?: 0f) + 1f)
            val k = minOf(canvas.w / bw, canvas.h / bh)
            layer.w = bw * k
            layer.h = bh * k
            layer.parent = canvas.id
            st.files[layer.file] = png
            all.add(layer)
        } else if (existing != null) {
            st.files[existing.file] = png
            st.files.remove(existing.origFile)
            // A frame keeps its box; the new picture snaps into it.
            if (existing.isFrame) { existing.px = 0f; existing.py = 0f } else ImageLayers.fit(existing, bw, bh, l.width, l.height)
        } else {
            // The overframe is always the same layer, at index -4 (between the artwork and the box frame).
            val overframe = replaceId == "overframe"
            val id = if (overframe) "overframe" else ImageLayers.newId()
            val top = maxOf(l.elements.maxOfOrNull { it.index } ?: 0f, all.maxOfOrNull { it.z } ?: 0f)
            val layer = if (overframe) Layer(id, "Overframe", -4f) else Layer(id, "Layer ${all.size + 1}", top + 1f)
            ImageLayers.fit(layer, bw, bh, l.width, l.height)
            st.files[layer.file] = png
            all.add(layer)
        }
        ImageLayers.write(st.values, all)
        renderState(st)
        layersPanel?.refresh()
        overframeRow?.refresh()
    }

    private fun handleLayerImage(uri: Uri) {
        val l = layout ?: return
        val replaceId = pendingLayerReplace
        try {
            val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2000) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: throw IllegalArgumentException("That file is not an image.")
            // Cropping for a frame uses the frame's shape; otherwise the card's.
            val frame = state?.let { s -> ImageLayers.read(s.values).firstOrNull { (it.id == replaceId && it.isFrame) || ("canvas:" + it.id == replaceId && it.isCanvas) } }
            val aspect = frame?.let { it.w / it.h } ?: (l.width / l.height)
            Cropper.show(this, bmp, bytes, bounds.outWidth, aspect, onCrop = { cropped ->
                val out = java.io.ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                storeLayer(out.toByteArray(), replaceId)
            }, onWhole = { original ->
                storeLayer(if (original) fullPng(bytes) else shrinkToPng(bytes), replaceId)
            }, keepShape = frame == null)
        } catch (e: Throwable) {
            setStatus("Could not use that image: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun beginLayerEdit(layer0: Layer, all: List<Layer>, erase: Boolean = false, onFinish: () -> Unit = { openLayers() }) {
        val l = layout ?: return
        val st = state ?: return
        // A layer inside a canvas is edited on the card (its centre and turn there), and written back into the canvas.
        val inCanvas = ImageLayers.parentOf(layer0, ImageLayers.read(st.values))
        val layer = if (inCanvas != null) ImageLayers.toWorld(layer0, inCanvas) else layer0
        if (layer.isCanvas && erase) return toast("The eraser works on pictures.")
        val groupBmp: Bitmap? = if (!layer.isCanvas) null else try {
            val a = Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
            try { Renderer(l, Ctx(l, st.values), a, st.values).renderCanvasGroup(layer) } finally { a.close() }
        } catch (e: Throwable) {
            null
        }
        // A text layer is moved as a picture of itself; point text that is scaled changes its Size px.
        var pointH = 0f
        var pointW = 0f
        // Box text: the box as it was, so scaling it on the card can scale the text too (Photoshop's Free Transform).
        var boxW0 = if (layer.isText && !TextLayers.isPoint(st.values, layer.id)) layer.w else 0f
        var boxH0 = layer.h
        val textBmp: Bitmap? = if (!layer.isText) null else try {
            syncText(l, st)
            val a = Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
            try {
                val rr = Renderer(l, Ctx(l, st.values), a, st.values)
                val (b, size) = rr.renderTextLayer(layer, 2f)
                if (TextLayers.isPoint(st.values, layer.id)) {
                    // The box shrinks or grows to the text where the text is drawn now (its anchored side), so it
                    // does not jump when editing starts.
                    val dx = when (rr.pointAnchor(layer)) { 1 -> 0f; 2 -> layer.w / 2f - size.first / 2f; else -> -layer.w / 2f + size.first / 2f }
                    val dy = -layer.h / 2f + size.second / 2f
                    val a0 = Math.toRadians(layer.rot.toDouble())
                    layer.cx += (dx * Math.cos(a0) - dy * Math.sin(a0)).toFloat()
                    layer.cy += (dx * Math.sin(a0) + dy * Math.cos(a0)).toFloat()
                    layer.w = size.first
                    layer.h = size.second
                    pointH = size.second
                    pointW = size.first
                }
                b
            } finally {
                a.close()
            }
        } catch (e: Throwable) {
            null
        }
        if (layer.isText && textBmp == null) return toast("Could not draw that text layer.")
        val empty = layer.isFrame && st.files[layer.file] == null
        if (empty && erase) return toast("Choose a picture for the frame first.")
        val bytes = if (layer.isText || empty || layer.isCanvas) ByteArray(0) else st.files[layer.file] ?: return toast("That layer has no picture.")
        val bmp = textBmp ?: groupBmp ?: if (empty || layer.isCanvas) Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) else try {
            val (bw, bh) = ImageLayers.size(bytes)
            var sample = 1
            while (maxOf(bw, bh) / (sample * 2) >= 2048) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: Throwable) {
            null
        } ?: return toast("Could not open that picture.")
        editingLayerId = layer.id
        val ed = LayerEditor(layer, bmp, l.width, l.height)
        if (layer.isFrame) {
            ed.emptyFrame = empty
            ed.lock = false // a frame is an area: its sides move freely
        }
        if (layer.isCanvas) {
            ed.canvasMode = groupBmp != null
            ed.lock = false
        }
        ed.inCanvas = inCanvas
        // Resizing a canvas keeps its layers where they are: what has been moved back so far (card px).
        var shiftDone = 0f to 0f
        showTab(0)
        renderState(st)
        cardView.editor = ed
        val win = LayerEditWindow(
            this, ed, if (erase) "Eraser · ${layer.name}" else layer.name,
            save = {
                // Scaling point text keeps the shape it was dragged to, as in Photoshop: the height scales Font Size,
                // Leading px and Baseline Shift; any extra width (or narrowing) goes into Horizontally Scale %.
                if (pointH > 0f && pointW > 0f && layer.h > 0f && layer.w > 0f &&
                    (Math.abs(layer.h - pointH) > 0.01f || Math.abs(layer.w - pointW) > 0.01f)) {
                    val t = TextLayers.tm(layer.id)
                    val sy = layer.h / pointH
                    val sx = layer.w / pointW
                    fun fmt(v: Float) = String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
                    val size = st.values["sizepx_$t"]?.toFloatOrNull()?.takeIf { it > 0f } ?: TextLayers.DEFAULT_SIZE * l.unit
                    st.values["sizepx_$t"] = fmt(size * sy)
                    st.values["leadingpx_$t"]?.toFloatOrNull()?.takeIf { it > 0f }?.let { st.values["leadingpx_$t"] = fmt(it * sy) }
                    st.values["baseline_$t"]?.toFloatOrNull()?.takeIf { it != 0f }?.let { st.values["baseline_$t"] = fmt(it * sy) }
                    if (st.values["squeeze_$t"] == "on") {
                        // Squeeze to width: the dragged width becomes the squeeze width (the text narrows to it when too long).
                        st.values["squeezew_$t"] = fmt(layer.w)
                    } else if (Math.abs(sx / sy - 1f) > 0.002f) {
                        val hs = st.values["hscale_$t"]?.toFloatOrNull()?.takeIf { it > 0f } ?: 100f
                        st.values["hscale_$t"] = fmt(hs * sx / sy)
                    }
                    pointH = layer.h
                    pointW = layer.w
                }
                // Box text with a set Font Size scales with its box, like Photoshop's Free Transform: heights by the
                // height change, horizontal indents by the width change, and Horizontally Scale % takes the stretch.
                // Font Size 0 (fit to box) only resizes the box; "Move / resize text box…" never scales the text.
                if (boxW0 > 0f && boxH0 > 0f && layer.w > 0f && layer.h > 0f &&
                    (Math.abs(layer.h - boxH0) > 0.01f || Math.abs(layer.w - boxW0) > 0.01f)) {
                    val t = TextLayers.tm(layer.id)
                    val size = st.values["sizepx_$t"]?.toFloatOrNull() ?: 0f
                    if (size > 0f) {
                        val sy = layer.h / boxH0
                        val sx = layer.w / boxW0
                        fun fmt(v: Float) = String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
                        fun scale(k: String, f: Float) {
                            st.values["${k}_$t"]?.toFloatOrNull()?.takeIf { it != 0f }?.let { st.values["${k}_$t"] = fmt(it * f) }
                        }
                        st.values["sizepx_$t"] = fmt(size * sy)
                        for (k in listOf("leadingpx", "baseline", "spacebefore", "spaceafter")) scale(k, sy)
                        for (k in listOf("indentleft", "indentright", "indentfirst")) scale(k, sx)
                        if (Math.abs(sx / sy - 1f) > 0.002f) {
                            val hs = st.values["hscale_$t"]?.toFloatOrNull()?.takeIf { it > 0f } ?: 100f
                            st.values["hscale_$t"] = fmt(hs * sx / sy)
                        }
                    }
                    boxW0 = layer.w
                    boxH0 = layer.h
                }
                val cur = ImageLayers.read(st.values)
                cur.firstOrNull { it.id == layer.id }?.let { c ->
                    c.cx = layer.cx; c.cy = layer.cy; c.w = layer.w; c.h = layer.h; c.rot = layer.rot; c.mx = layer.mx; c.fy = layer.fy; c.skx = layer.skx; c.sky = layer.sky
                    c.fit = layer.fit; c.px = layer.px; c.py = layer.py
                    ImageLayers.parentOf(c, cur)?.let { p -> ImageLayers.setLocal(c, p, layer.cx, layer.cy, layer.rot) }
                    if (c.isCanvas) {
                        val dx = ed.shiftX - shiftDone.first
                        val dy = ed.shiftY - shiftDone.second
                        if (dx != 0f || dy != 0f) {
                            val a = Math.toRadians(-c.rot.toDouble())
                            val lx = (dx * Math.cos(a) - dy * Math.sin(a)).toFloat()
                            val ly = (dx * Math.sin(a) + dy * Math.cos(a)).toFloat()
                            for (k in cur.filter { it.parent == c.id }) { k.cx -= lx; k.cy -= ly }
                            shiftDone = ed.shiftX to ed.shiftY
                        }
                    }
                }
                ImageLayers.write(st.values, cur)
            },
            onTop = { topY -> fitCardAbove(topY) },
            eraserSource = {
                if (layer.isText) {
                    toast("The eraser works on image layers.")
                    null
                } else try {
                    // Both pictures at the same size, at most 2048 px on the long side, so Restore lines up.
                    val origBytes = st.files[layer.origFile] ?: st.files[layer.file]!!
                    val (ow, oh) = ImageLayers.size(origBytes)
                    val sc = minOf(1f, 2048f / maxOf(ow, oh))
                    val tw = maxOf(1, Math.round(ow * sc))
                    val th = maxOf(1, Math.round(oh * sc))
                    fun dec(b: ByteArray): Bitmap {
                        val (bw, bh) = ImageLayers.size(b)
                        var s = 1
                        while (maxOf(bw, bh) / (s * 2) >= maxOf(tw, th)) s *= 2
                        var bm = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.ARGB_8888 })!!
                        if (bm.width != tw || bm.height != th) bm = Bitmap.createScaledBitmap(bm, tw, th, true)
                        return bm
                    }
                    val orig = dec(origBytes)
                    val work = dec(st.files[layer.file]!!).copy(Bitmap.Config.ARGB_8888, true)
                    work to orig
                } catch (e: Throwable) {
                    toast("Could not open the picture for erasing.")
                    null
                }
            },
            saveBitmap = { bm ->
                val out = java.io.ByteArrayOutputStream()
                bm.compress(Bitmap.CompressFormat.PNG, 100, out)
                if (st.files[layer.origFile] == null) st.files[layer.file]?.let { st.files[layer.origFile] = it }
                st.files[layer.file] = out.toByteArray()
            },
            onDone = {
                cardView.editor = null
                cardView.insetBottom = 0
                editingLayerId = null
                editWindow = null
                renderState(st)
                onFinish()
            },
            eraseOnly = erase,
        )
        editWindow = win
        win.show()
    }

    /** Moves and resizes a text box (the element with boxdata="name") on the card; the new box is kept in the card's values. */
    private fun beginBoxEdit(name: String, after: () -> Unit) {
        val l = layout ?: return after()
        val whole = state ?: return after()
        val st = editing() ?: return after()
        if (name.startsWith("box_tl")) return beginLayerBoxEdit(name.removePrefix("box_tl"), after)
        val old = st.values[name]
        val natural = lastBoxes[name]
        val cur = old?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 4 && it[2] > 0f && it[3] > 0f }
            ?.let { RectF(it[0], it[1], it[0] + it[2], it[1] + it[3]) } ?: natural?.let { RectF(it) }
        if (cur == null) {
            toast("This card has no text box to move.")
            return after()
        }
        val ed = BoxEditor(cur, l.width, l.height)
        val handler = Handler(Looper.getMainLooper())
        var pending = false
        fun write() { st.values[name] = listOf(cur.left, cur.top, cur.width(), cur.height()).joinToString(",") { Math.round(it).toString() } }
        ed.onChange = {
            write()
            if (!pending) {
                pending = true
                handler.postDelayed({ pending = false; renderState(whole) }, 100)
            }
        }
        showTab(0)
        cardView.boxEditor = ed
        // With a spread, the card being edited is now drawn on its own.
        renderState(whole)
        var kept = true
        val dlg = ThemedBuilder(this).setTitle("Text box")
            .setMessage("Drag inside the box to move it. Drag a corner or edge handle to resize it.")
            .setPositiveButton("Save", null)
            .setNeutralButton("Reset") { _, _ -> }
            .setNegativeButton("Close") { _, _ -> kept = false }
            .create()
        dlg.setOnDismissListener {
            handler.removeCallbacksAndMessages(null)
            if (!kept) { if (old == null) st.values.remove(name) else st.values[name] = old }
            cardView.boxEditor = null
            cardView.insetBottom = 0
            renderState(whole)
            after()
        }
        dlg.show()
        dlg.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        }
        Side.dock(dlg, fill = false, fit = { fitCardAbove(it) }) { dlg.window?.setGravity(Gravity.BOTTOM) }
        // Reset puts the box back to the layout's own place and keeps the dialog open.
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            st.values.remove(name)
            natural?.let { cur.set(it) }
            cardView.invalidate()
            renderState(whole)
        }
        dlg.window?.decorView?.post {
            val loc = IntArray(2)
            dlg.window?.decorView?.getLocationOnScreen(loc)
            fitCardAbove(loc[1])
        }
    }

    /**
     * The area type box of a box text layer: the same dashed box as the Effect text, turned with the layer.
     * The text rewraps live; Cancel puts the box back as it was.
     */
    private fun beginLayerBoxEdit(id: String, after: () -> Unit) {
        val l = layout ?: return after()
        val st = state ?: return after()
        val all0 = ImageLayers.read(st.values)
        val raw = all0.firstOrNull { it.id == id } ?: return after()
        val start = ImageLayers.parentOf(raw, all0)?.let { ImageLayers.toWorld(raw, it) } ?: raw
        // Point text with Squeeze to width: the box is the squeeze width, on the side its Alignment anchors.
        val tmk = TextLayers.tm(id)
        val squeezeBox = raw.isText && TextLayers.isPoint(st.values, id) && st.values["squeeze_$tmk"] == "on"
        if (squeezeBox) {
            val sw = st.values["squeezew_$tmk"]?.toFloatOrNull()?.takeIf { it > 0f } ?: start.w
            val anchor = when ((st.values["halign_$tmk"] ?: "").lowercase()) { "hcenter", "center", "justcenter" -> 1; "right", "justright" -> 2; else -> 0 }
            val shift = when (anchor) { 0 -> (sw - start.w) / 2f; 2 -> (start.w - sw) / 2f; else -> 0f }
            val a = Math.toRadians(start.rot.toDouble())
            start.cx += (shift * Math.cos(a)).toFloat()
            start.cy += (shift * Math.sin(a)).toFloat()
            start.w = sw
        }
        val rect = RectF(start.cx - start.w / 2f, start.cy - start.h / 2f, start.cx + start.w / 2f, start.cy + start.h / 2f)
        val ed = BoxEditor(rect, l.width, l.height)
        ed.rot = start.rot
        val handler = Handler(Looper.getMainLooper())
        var pending = false
        fun write(r: RectF) {
            val cur = ImageLayers.read(st.values)
            if (squeezeBox) st.values["squeezew_$tmk"] = String.format(java.util.Locale.US, "%.2f", r.width()).trimEnd('0').trimEnd('.')
            cur.firstOrNull { it.id == id }?.let { c ->
                c.w = r.width(); c.h = r.height()
                val p = ImageLayers.parentOf(c, cur)
                if (p != null) ImageLayers.setLocal(c, p, r.centerX(), r.centerY(), start.rot) else { c.cx = r.centerX(); c.cy = r.centerY() }
            }
            ImageLayers.write(st.values, cur)
        }
        ed.onChange = {
            write(rect)
            if (!pending) {
                pending = true
                handler.postDelayed({ pending = false; renderState(st) }, 100)
            }
        }
        showTab(0)
        layerBoxing = true
        cardView.boxEditor = ed
        renderState(st)
        var kept = true
        val dlg = ThemedBuilder(this).setTitle("Text box")
            .setMessage("Drag inside the box to move it. Drag a corner or edge handle to resize it. The text rewraps as you go.")
            .setPositiveButton("Save", null)
            .setNeutralButton("Reset") { _, _ -> }
            .setNegativeButton("Close") { _, _ -> kept = false }
            .create()
        val original = RectF(rect)
        dlg.setOnDismissListener {
            handler.removeCallbacksAndMessages(null)
            if (!kept) write(original)
            layerBoxing = false
            cardView.boxEditor = null
            cardView.insetBottom = 0
            renderState(st)
            after()
        }
        dlg.show()
        dlg.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        }
        Side.dock(dlg, fill = false, fit = { fitCardAbove(it) }) { dlg.window?.setGravity(Gravity.BOTTOM) }
        // Reset puts the box back to where it was when this opened.
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            rect.set(original)
            write(rect)
            cardView.invalidate()
            renderState(st)
        }
        dlg.window?.decorView?.post {
            val loc = IntArray(2)
            dlg.window?.decorView?.getLocationOnScreen(loc)
            fitCardAbove(loc[1])
        }
    }

    private var pendingFxImport: Pair<String, (String?) -> Unit>? = null

    /** Layer Effects: picks a font or a pattern picture from the phone; [done] gets its path in the card's files. */
    private fun importForEffects(kind: String, done: (String?) -> Unit) {
        pendingFxImport = kind to done
        startActivityForResult(
            Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (kind == "font") "*/*" else "image/*"),
            REQ_FX_FILE,
        )
    }

    /** Reads a picked font file, checks it loads, and stores it under fonts/ in the card. Returns its path. */
    private fun storeFont(st: CardState, uri: android.net.Uri): String {
        var name = (DocumentFile.fromSingleUri(this, uri)?.name ?: "font.ttf").substringAfterLast('/')
        val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        if (!name.endsWith(".ttf", true) && !name.endsWith(".otf", true)) {
            // OpenType starts with "OTTO"; anything else is treated as TrueType.
            name += if (bytes.size >= 4 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "OTTO") ".otf" else ".ttf"
        }
        val file = TextLayers.FONT_DIR + name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        val tmp = File(cacheDir, "fontcheck.tmp").apply { writeBytes(bytes) }
        try { android.graphics.Typeface.createFromFile(tmp) } catch (e: Exception) { throw IllegalArgumentException("That file is not a font.") } finally { tmp.delete() }
        st.files[file] = bytes
        return file
    }

    private var layoutFontsFor: String? = null
    private var layoutFonts: List<String> = emptyList()

    /**
     * Materials used to be a separate field drawn above the effect text. In the Photoshop template they are simply the
     * text's first paragraph, so a card's Materials value moves to the start of the text it belonged to (the element
     * whose `<materials>` names it), once.
     */
    private fun migrateMaterials(l: Layout, st: CardState) {
        val ref = Regex("^\\s*\\{\\{\\s*([^}]+?)\\s*\\}\\}\\s*$")
        for (e in l.elements) {
            val m = e.options["materials"]?.let { ref.find(it) }?.groupValues?.get(1) ?: continue
            val t = ref.find(e.text)?.groupValues?.get(1) ?: continue
            val mv = st.values[m]?.trim().orEmpty()
            if (mv.isEmpty()) continue
            val cur = st.values[t] ?: l.datas[t]?.default ?: ""
            st.values[t] = if (cur.isBlank()) mv else mv.replace("\n", " ") + "\n" + cur
            st.values[m] = ""
        }
    }

    /** Text layer menus, with every font file of the layout (read once per layout file) and the card's imported fonts. */
    private fun syncText(l: Layout, st: CardState) {
        val z = zipFile
        val key = z?.let { "${it.path}|${it.lastModified()}|${selectedTemplate}" }
        if (key != layoutFontsFor) {
            layoutFontsFor = key
            layoutFonts = try {
                Assets(z, emptyMap(), cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents()).let { a -> try { a.fontFiles() } finally { a.close() } }
            } catch (e: Exception) { emptyList() }
        }
        FontCatalog.layoutFonts = layoutFonts
        val own = st.files.keys.filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) }
        TextLayers.sync(l, st.values, own + layoutFonts)
    }

    private fun openEditor(click: String) {
        val l = layout
        val whole = state
        if (l == null || whole == null) {
            toast("Choose a layout folder first.")
            return
        }
        syncText(l, whole)
        // Text layers are placed on the main card, so their menus are used with it selected.
        if (click.startsWith("layermenu_")) spreadNow()?.let { if (!selectedCard(it).isMain && it.main in it.cards) selectCard(it.main, flash = false) }
        val st = editing() ?: return
        currentEditor = Editor(
            this, l, st,
            onChanged = { renderState(whole) },
            pickImage = { key ->
                if (key == "overframe") {
                    // The overframe is an image layer (index -4), not a card picture.
                    pendingLayerReplace = "overframe"
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_LAYER)
                } else {
                    pendingImageKey = key
                    val font = l.datas[key]?.type == "fontfile" || l.datas[key]?.type == "fontchoice"
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (font) "*/*" else "image/*"),
                        if (font) REQ_FONT else REQ_IMAGE,
                    )
                }
            },
            recropImage = { key -> recropArtwork(key) },
            onBox = { name, after -> beginBoxEdit(name, after) },
            layerPanel = { box -> overframePanel(box) },
            importFile = { kind, done -> importForEffects(kind, done) },
            loadBitmap = { path ->
                val a = Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
                try { a.bitmap(path) } finally { a.close() }
            },
            onTop = { topY ->
                fitCardAbove(topY)
                cardView.invalidate()
            },
            namePreview = { maps, key ->
                val a = Assets(zipFile, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
                try {
                    val r = Renderer(l, Ctx(l, st.values), a, st.values)
                    // A text layer's style shows that layer's own first line, font and colour instead of "Card Name".
                    val id = key.removePrefix("style_tl").takeIf { key.startsWith("style_tl") }
                    if (id != null) textStylePreview(r, l, st, id, maps)
                    else r.previewName(maps, 360, 110, Renderer.shortSample(r.styledText(key)))
                } finally {
                    a.close()
                }
            },
        ).also { it.open(click) }
    }

    /** Style samples showing a text layer's own first line, font and colour. */
    private fun textStylePreview(r: Renderer, l: Layout, st: CardState, id: String, maps: List<Map<String, String>?>): List<Bitmap> {
        val t = TextLayers.tm(id)
        val sample = Renderer.shortSample(st.values["text_$t"] ?: "")
        val color = try { android.graphics.Color.parseColor(st.values["color_$t"] ?: "#000000") } catch (e: Exception) { android.graphics.Color.BLACK }
        return r.previewName(maps, 360, 110, sample, TextLayers.fontFile(l, st.values, id), color)
    }

    /** A tap on the card, as fractions of its width and height: open the topmost tappable element. */
    private fun onTap(fx: Float, fy: Float) {
        val l = layout ?: return
        var x = fx * l.width
        var y = fy * l.height
        var targets = hits
        val s = shownSpread
        if (s != null) {
            // Where the tap is, counted in cards from the main one.
            val gx = fx * s.cols + s.minX
            val gy = fy * s.rows + s.minY
            val card = s.cardAt(kotlin.math.floor(gx).toInt(), kotlin.math.floor(gy).toInt()) ?: return
            x = (gx - card.x) * l.width
            y = (gy - card.y) * l.height
            targets = spreadHits[card.x to card.y] ?: emptyList()
            // Tapping a card also selects it.
            if ((card.x to card.y) != cardPos) selectCard(card)
        }
        val hit = targets.lastOrNull { it.rect.contains(x, y) } ?: return
        openEditor(hit.click)
    }

    // ---- Layouts page ----

    private fun ago(ms: Long): String {
        val s = (System.currentTimeMillis() - ms) / 1000
        return when {
            s < 5 -> "just now"
            s < 60 -> "$s s ago"
            s < 3600 -> "${s / 60} min ago"
            s < 86400 -> "${s / 3600} h ago"
            else -> "${s / 86400} d ago"
        }
    }

    /** Where a chosen folder lives, for example Internal/Documents/Turtlebox. */
    private fun folderPath(uri: Uri?): String {
        if (uri == null) return ""
        return try {
            val id = DocumentsContract.getTreeDocumentId(uri)
            val vol = id.substringBefore(':')
            val rest = id.substringAfter(':', "").trim('/')
            val where = if (vol.equals("primary", true)) "Internal" else "SD card ($vol)"
            if (rest.isEmpty()) where else "$where/$rest"
        } catch (e: Exception) {
            uri.lastPathSegment ?: ""
        }
    }

    private var updateCount = 0
    private var remoteItems: List<Downloader.Item> = emptyList()
    /** Natural rectangles of movable text boxes from the last render, by boxdata name. */
    private var lastBoxes: Map<String, RectF> = emptyMap()
    private var expandedTpl: String? = null
    private var lastUpdateCheck = 0L

    /** Looks on GitHub (at most every ten minutes) for new or updated layout files and shows a count on the Layouts page. */
    private fun checkUpdates() {
        val uri = folderUri ?: return
        // With the dev folder loaded, the layout files are the ones being worked on: no update checks, count or dot.
        // The Download… button still opens the list by hand.
        if (devMode()) {
            updateCount = 0
            refreshLayoutsDot()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheck < 10 * 60 * 1000L) return
        lastUpdateCheck = now
        thread {
            val items = try { Downloader.group(Downloader.fetch(this, uri, true)) } catch (e: Exception) { null }
            if (items != null) runOnUiThread {
                val n = Downloader.count(this, items)
                remoteItems = items
                updateCount = n
                refreshLayoutsDot()
                if (tab == 1) refreshLayoutsPage()
            }
        }
    }

    private fun refreshLayoutsPage() {
        val box = layoutsBox
        box.removeAllViews()
        fun add(v: View, topDp: Int = 0) = box.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(topDp) })

        val folder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Theme.card(dp(18).toFloat(), dp(5).toFloat(), dp(3).toFloat(), true)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        folder.addView(label("Folder", 12f, Theme.pink))
        folder.addView(label(if (folderName.isBlank()) "None chosen yet" else folderName, 15f, Color.WHITE).apply { setPadding(0, dp(2), 0, 0) })
        if (folderUri != null) folder.addView(label(folderPath(folderUri), 12f, Theme.muted).apply { setPadding(0, dp(2), 0, 0) })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(pill("Open folder", true) { pickFolder() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        buttons.addView(pill("Reload", false) { folderUri?.let { scan(it) } ?: toast("Choose a folder first.") }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { leftMargin = dp(8) })
        folder.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })

        // App update: a newer build of TurtleBox GX on GitHub (hidden after Later until the next build).
        appUpdate?.takeIf { it.sha != prefs.getString("update_skip", null) || appUpdateBusy >= 0 }?.let { u ->
            val up = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Theme.card(dp(18).toFloat(), dp(5).toFloat(), dp(3).toFloat(), true)
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            up.addView(label("App update ready", 12f, Theme.pink, bold = true))
            up.addView(label("Build ${u.sha.take(7)}" + (if (u.date.isNotBlank()) " · ${u.date}" else "") + (if (u.size > 0) " · ${u.size / (1024 * 1024)} MB" else ""), 13f, Color.WHITE).apply { setPadding(0, dp(2), 0, 0) })
            if (u.notes.isNotEmpty()) {
                val shown = u.notes.take(8)
                up.addView(label(shown.joinToString("\n") { "• $it" } + if (u.notes.size > 8) "\n…and ${u.notes.size - 8} more" else "", 12f, Theme.muted).apply { setPadding(0, dp(6), 0, 0) })
            }
            val ub = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (appUpdateBusy >= 0) {
                up.addView(label(if (appUpdateBusy < 100) "Downloading… $appUpdateBusy%" else "Opening the installer…", 13f, Theme.pink).apply { setPadding(0, dp(8), 0, 0) })
            } else {
                ub.addView(pill("Update", true) { startAppUpdate(u) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
                ub.addView(pill("Later", false) {
                    prefs.edit().putString("update_skip", u.sha).apply()
                    refreshLayoutsDot()
                    refreshLayoutsPage()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { leftMargin = dp(8) })
                up.addView(ub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            }
            add(up, 12)
        }
        add(folder)

        // Template builder: only while the TurtleBox dev folder is loaded.
        if (devMode() && layout != null) {
            val tb = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Theme.card(dp(18).toFloat(), dp(5).toFloat(), dp(3).toFloat(), false)
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            tb.addView(label("Template builder", 12f, Theme.pink))
            tb.addView(label("Move, resize and change the parts of the layout in use on the card, then save the changes as a template.", 13f, Theme.label).apply { setPadding(0, dp(2), 0, 0) })
            tb.addView(pill("Open builder", true) { openBuilder() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { topMargin = dp(12) })
            add(tb, 14)
        }
        // This build and a way back to an update put off with Later.
        run {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val sha = BuildConfig.GIT_SHA.take(7).ifBlank { "local build" }
            row.addView(label("App build $sha", 12f, Theme.muted), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(pill("Check for updates", false) {
                prefs.edit().remove("update_skip").apply()
                if (appUpdate != null) { refreshLayoutsDot(); refreshLayoutsPage() } else { toast("Checking…"); checkAppUpdate(force = true) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)))
            add(row, 10)
        }

        run {
            val bundled = bundledFiles().isNotEmpty()
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Theme.card(dp(18).toFloat(), dp(5).toFloat(), dp(3).toFloat())
                setPadding(dp(16), dp(12), dp(16), dp(12))
            }
            if (folderUri == null) {
                card.addView(label("Set up", 12f, Theme.pink))
                card.addView(label(if (bundled) "The app carries a built-in layout. Choose or create a folder (for example “Turtlebox GX”) and it puts the layout files and an empty templates folder there. Files already in the folder are kept."
                    else "Choose or create a folder (for example “Turtlebox GX”). The app then downloads the layout files from GitHub into it. Files already in the folder are kept.", 13f, Theme.muted).apply { setPadding(0, dp(4), 0, 0) })
                card.addView(pill("Set up", true) { setupFolder() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { topMargin = dp(10) })
            } else {
                card.addView(label(if (bundled) "Layout files" else "Layout files from GitHub", 12f, Theme.pink))
                card.addView(label(if (bundled) "Put the layout XML or the zip back to the version the app came with, or download newer files and the DLC templates."
                    else "Download the layout, its zip, and the DLC templates, or update the ones you have.", 13f, Theme.muted).apply { setPadding(0, dp(4), 0, 0) })
                if (updateCount > 0) card.addView(label(if (updateCount == 1) "1 file is new or has an update" else "$updateCount files are new or have updates", 13f, Theme.pink, bold = true).apply { setPadding(0, dp(6), 0, 0) })
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(pill(if (updateCount > 0) "Update…" else "Download…", true) {
                    folderUri?.let { Downloader(this@MainActivity, it) { lastUpdateCheck = 0L; updateCount = 0; scan(it); checkUpdates() }.show() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
                if (bundled) row.addView(pill("Restore…", false) { restoreDialog() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { leftMargin = dp(8) })
                card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            }
            add(card, 12)
        }


                val bgCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Theme.card(dp(18).toFloat(), dp(5).toFloat(), dp(3).toFloat())
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        bgCard.addView(label("Background", 12f, Theme.pink))
        bgCard.addView(label(if (Theme.glass) "Wallpaper" else "Plain", 15f, Color.WHITE, bold = true).apply { setPadding(0, dp(2), 0, 0) })
        bgCard.addView(pill(if (Theme.glass) "Turn off" else "Turn on", false) {
            prefs.edit().putBoolean("bg_image", !Theme.glass).apply()
            recreate()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { topMargin = dp(10) })
        add(bgCard, 12)


        add(label("Files in use", 12f, Theme.pink), 18)
        if (xmlName.isNotBlank() || xmlError != null) {
            val sub = when {
                xmlError != null -> "Has a problem. The last good layout is still showing."
                else -> "Edited ${ago(xmlModified)} · loaded ${ago(xmlLoadedAt)}" + if (xmlNote.isNotBlank()) " · $xmlNote" else ""
            }
            add(fileRow("XML", xmlName, sub, xmlError == null), 8)
        }
        if (zipName.isNotBlank()) add(fileRow("ZIP", zipName, zipInfo, zipOk), 8)
        if (templates.isNotEmpty()) {
            add(label("Templates", 12f, Theme.pink), 18)
            val baseLabel = layout?.styleInfo?.get("label")?.ifBlank { null } ?: "Default (base layout)"
            add(templateRow(baseLabel, "The base layout on its own", selectedTemplate.isBlank(), null, null) { selectTemplate("") }, 8)
            for ((key, ti) in templates) add(localTemplate(key, ti), 8)
        }
        if (xmlName.isBlank() && zipName.isBlank() && xmlError == null) {
            add(label("No files yet. Open the folder that holds your layout .xml and .zip.", 14f, Theme.muted), 8)
        }

        xmlError?.let { e ->
            add(label("If something is wrong, the app tells you where", 12f, Theme.pink), 18)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Hot.outline(dp(14).toFloat(), dp(2), Color.parseColor("#ff4d6d"), Color.parseColor("#1a0509"))
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            card.addView(label("Line ${e.line} · ${e.message}", 14f, Hot.bad, bold = true))
            card.addView(label("The last good layout is still showing. Fix the line and save; the card updates on its own.", 12f, Theme.pink).apply { setPadding(0, dp(4), 0, 0) })
            card.addView(
                label(e.context, 12f, Hot.muted).apply {
                    typeface = Typeface.MONOSPACE
                    setBackgroundColor(Color.BLACK)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) },
            )
            add(card, 8)
        }

        add(label("Edit the XML with any text editor on your phone. Add a <data> option, a dropdown or a text box and it appears in the menu, with no rebuild and no install. The app checks the file every few seconds and reloads it when it changes.", 13f, Theme.muted), 18)
        Theme.noClip(layoutsBox)
    }

    private fun afterTplChange() {
        lastUpdateCheck = 0L
        folderUri?.let { scan(it) }
        checkUpdates()
    }

    private fun remoteFor(key: String) = remoteItems.firstOrNull { it.templates && it.key == key }

    private fun localTemplate(key: String, ti: Templates.Info): View {
        val remote = remoteFor(key)
        val xmlDoc = templatesDoc?.findFile("$key.xml")
        val zipDoc = templatesDoc?.findFile("$key.zip")
        val bak = templatesDoc?.findFile("$key.xml.bak")
        val inUse = key == selectedTemplate
        val update = remote?.state == "update" || remote?.state == "conflict"
        val sub = listOf(ti.description, if (update) "Update available" else "").filter { it.isNotBlank() }.joinToString(" · ")
        val open = expandedTpl == key
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat(), false)
        }
        box.addView(templateRow(ti.label, sub, inUse, if (open) "up" else "down", null) { selectTemplate(key) }.apply {
            background = null
            setPadding(dp(14), dp(12), dp(14), if (open) dp(6) else dp(12))
            setOnClickListener { expandedTpl = if (open) null else key; refreshLayoutsPage() }
        })
        if (open) {
            val d = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), dp(14)) }
            val by = listOf(if (ti.version.isNotBlank()) "v${ti.version}" else "", if (ti.author.isNotBlank()) "by ${ti.author}" else "").filter { it.isNotBlank() }.joinToString(" · ")
            if (by.isNotBlank()) d.addView(label(by, 12f, Theme.muted))
            val files = listOfNotNull(xmlDoc?.let { "xml ${Downloader.sizeText(it.length())}" }, zipDoc?.let { "zip ${Downloader.sizeText(it.length())}" }).joinToString(" · ")
            if (files.isNotBlank()) d.addView(label(files, 12f, Theme.muted).apply { setPadding(0, dp(2), 0, 0) })
            if (update) d.addView(label("UPDATE${if (remote?.ver?.isNotBlank() == true) " v${remote.ver}" else ""} available", 12f, Theme.pink, bold = true).apply { setPadding(0, dp(6), 0, 0) })
            if (bak != null) d.addView(label("Backup: $key.xml.bak", 12f, Theme.muted).apply { setPadding(0, dp(2), 0, 0) })
            val acts = FlowLayout(this, dp(8))
            if (!inUse) acts.addView(pill("USE", true) { selectTemplate(key) })
            if (update && remote != null) acts.addView(pill("UPDATE", true) {
                folderUri?.let { u -> Downloader(this, u) {}.downloadWithDialog(remote.todo) { afterTplChange() } }
            })
            if (bak != null && xmlDoc != null) acts.addView(pill("RESTORE BACKUP", false) {
                ThemedBuilder(this).setTitle("Restore backup?").setMessage("Your saved copy replaces the current $key.xml.")
                    .setPositiveButton("Restore") { _, _ ->
                        try {
                            contentResolver.openInputStream(bak.uri)!!.use { i -> contentResolver.openOutputStream(xmlDoc.uri, "wt")!!.use { o -> i.copyTo(o) } }
                        } catch (e: Exception) { Toast.makeText(this, "Could not restore: ${e.message}", Toast.LENGTH_LONG).show() }
                        afterTplChange()
                    }.setNegativeButton("Cancel", null).show()
            })
            if (remote != null) acts.addView(pill("RE-DOWNLOAD", false) {
                folderUri?.let { u -> Downloader(this, u) {}.downloadWithDialog(remote.files) { afterTplChange() } }
            })
            acts.addView(pill("DELETE", false) {
                ThemedBuilder(this).setTitle("Delete ${ti.label}?").setMessage("Removes $key.xml and $key.zip from your folder.")
                    .setPositiveButton("Delete") { _, _ ->
                        val e = Downloader.prefs(this).edit()
                        for (n in listOf("$key.xml", "$key.zip", "$key.xml.bak")) {
                            templatesDoc?.findFile(n)?.delete()
                            e.remove("rec:$n")
                        }
                        e.apply()
                        if (inUse) selectTemplate("")
                        expandedTpl = null
                        afterTplChange()
                    }.setNegativeButton("Cancel", null).show()
            }.apply { setTextColor(Color.parseColor("#ff6b6b")) })
            d.addView(acts, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
            box.addView(d)
        }
        return box
    }

    /** One template in the Files in use list. `chev` shows a fold arrow; `pillText` overrides the USE/IN USE tag. */
    private fun templateRow(title: String, sub: String, inUse: Boolean, chev: String?, pillText: String?, pick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat(), false)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            setOnClickListener { if (!inUse) pick() }
        }
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mid.addView(label(title, 15f, Color.WHITE, bold = true))
        if (sub.isNotBlank()) mid.addView(label(sub, 12f, Theme.muted))
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, dp(8), 0) })
        row.addView(
            label(pillText ?: if (inUse) "IN USE" else "USE", 12f, if (inUse) Theme.onPink else Theme.pink, bold = true).apply {
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = Theme.choice(inUse, dp(6).toFloat(), dp(1).toFloat() * 1.5f, dp(3).toFloat())
                if (chev != null || pillText != null) setOnClickListener { if (!inUse) pick() }
            },
        )
        if (chev != null) row.addView(label(if (chev == "up") "▴" else "▾", 16f, Theme.muted).apply { setPadding(dp(10), 0, 0, 0) })
        return row
    }

    private fun fileRow(badge: String, title: String, sub: String, ok: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat(), !ok)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        row.addView(
            label(badge, 12f, Hot.pinkLight, bold = true).apply {
                gravity = Gravity.CENTER
                background = Theme.off(cut = dp(8).toFloat())
            },
            LinearLayout.LayoutParams(dp(40), dp(40)),
        )
        val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mid.addView(label(title, 15f, Color.WHITE, bold = true))
        mid.addView(label(sub, 12f, Theme.muted))
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(12), 0, dp(8), 0) })
        row.addView(
            label(if (ok) "OK" else "Error", 12f, Color.BLACK, bold = true).apply {
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = CutDrawable(intArrayOf(if (ok) Hot.ok else Hot.bad), cutTR = dp(6).toFloat())
            },
        )
        return row
    }

    // ---- Sets page ----

    private fun recents(): List<Pair<String, String>> =
        (prefs.getString("recents", "") ?: "").lines().filter { it.contains('\t') }.map { it.substringBefore('\t') to it.substringAfter('\t') }

    private fun addRecent(uri: Uri, name: String) {
        val list = (listOf(uri.toString() to name) + recents().filter { it.first != uri.toString() }).take(8)
        prefs.edit().putString("recents", list.joinToString("\n") { "${it.first}\t${it.second}" }).apply()
    }

    private fun displayName(uri: Uri): String = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (e: Exception) {
        null
    } ?: "card set"

    private fun refreshSetsPage() {
        val box = setsBox
        box.removeAllViews()
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Theme.card(dp(18).toFloat(), dp(5).toFloat(), dp(3).toFloat(), true)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        head.addView(label("Current card", 12f, Theme.pink))
        head.addView(label(state?.values?.get("cardname") ?: "Nothing open", 17f, Color.WHITE, bold = true).apply { setPadding(0, dp(2), 0, 0) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(pill("Open set", true) { pickSet() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        row.addView(pill("Save set", false) { saveSet() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { leftMargin = dp(8) })
        row.addView(pill("New card", false) { if (layout == null) toast("Choose a layout folder first.") else renderCard(null, true) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { leftMargin = dp(8) })
        head.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        box.addView(head)

        val folderCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Theme.card(dp(18).toFloat(), dp(5).toFloat(), dp(3).toFloat())
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        folderCard.addView(label("Sets folder", 12f, Theme.pink))
        val sfSaved = prefs.getString("setsTree", null)
        folderCard.addView(label(if (sfSaved == null) "None chosen yet" else "$setsFolderName · ${setRoot?.total ?: 0} sets", 15f, Color.WHITE, bold = true).apply { setPadding(0, dp(2), 0, 0) })
        if (sfSaved != null) folderCard.addView(label(folderPath(Uri.parse(sfSaved)), 12f, Theme.muted).apply { setPadding(0, dp(2), 0, 0) })
        val fr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fr.addView(pill(if (sfSaved == null) "Choose folder" else "Change", true) { pickSetsFolder() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        if (sfSaved != null) fr.addView(pill("Rescan", false) { scanSetsFolder() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { leftMargin = dp(8) })
        folderCard.addView(fr, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        box.addView(folderCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        box.addView(label("Recent sets", 12f, Theme.pink), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
        val list = recents()
        if (list.isEmpty()) {
            box.addView(label("Sets you open or save appear here.", 14f, Theme.muted), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        list.forEach { (u, name) ->
            val r = label(name.removeSuffix(".msoe-set"), 15f, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat())
                setPadding(dp(16), 0, dp(16), 0)
                setOnClickListener { loadSet(Uri.parse(u)) }
            }
            box.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(8) })
        }

        val root = setRoot
        if (root != null && root.total > 0) {
            fun addSet(f: SetFile, indent: Int) {
                val on = curSet == f.uri
                val r = label(f.name.removeSuffix(".msoe-set"), 15f, if (on) Hot.pinkLight else Color.WHITE, bold = true).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat(), on)
                    setPadding(dp(16), 0, dp(16), 0)
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setOnClickListener { addRecent(f.uri, f.name); loadSet(f.uri) }
                }
                box.addView(r, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8); leftMargin = dp(14 * indent) })
            }
            fun addNode(n: SetNode, indent: Int) {
                for (k in n.children) {
                    val isOpen = openSetFolders.contains(k.path)
                    val h = label((if (isOpen) "▾  " else "▸  ") + k.name + "  ·  ${k.total}", 15f, Hot.pinkLight, bold = true).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat(), isOpen)
                        setPadding(dp(16), 0, dp(16), 0)
                        setSingleLine(true)
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setOnClickListener { if (isOpen) openSetFolders.remove(k.path) else openSetFolders.add(k.path); refreshSetsPage() }
                    }
                    box.addView(h, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(8); leftMargin = dp(14 * indent) })
                    if (isOpen) {
                        k.files.forEach { addSet(it, indent + 1) }
                        addNode(k, indent + 1)
                    }
                }
            }
            if (root.children.isNotEmpty()) {
                box.addView(label("Folders", 12f, Theme.pink), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
                addNode(root, 0)
            }
            if (root.files.isNotEmpty()) {
                box.addView(label("Sets without a folder", 12f, Theme.pink), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(18) })
                root.files.forEach { addSet(it, 0) }
            }
        }
        Theme.noClip(setsBox)
    }

    // ---- deck ----

    private val deckStore by lazy { DeckStore(filesDir) }
    private lateinit var deckPage: DeckPage

    private var openingTest = false

    /** field.xml is read again for every test, so an edit shows at once. */
    private fun testDeck(deck: Deck) {
        if (openingTest) return
        openingTest = true
        val folder = prefs.getString("tree", null)?.let { Uri.parse(it) }
        thread {
            val fields = FieldFiles.load(this, folder)
            runOnUiThread {
                openingTest = false
                if (!isFinishing && !isDestroyed) DuelDialog(this, deck, deckStore, fields).show()
            }
        }
    }

    private var fieldEditor: FieldEditDialog? = null

    private fun editField(deck: Deck) {
        if (openingTest) return
        openingTest = true
        val folder = prefs.getString("tree", null)?.let { Uri.parse(it) }
        thread {
            val fields = FieldFiles.load(this, folder)
            runOnUiThread {
                openingTest = false
                if (!isFinishing && !isDestroyed) {
                    fieldEditor = FieldEditDialog(this, fields, { editField(deck) }, {
                        if (deck.total(Deck.MAIN) == 0) toast("Add cards to the Main Deck first.") else testDeck(deck)
                    }, folder)
                    fieldEditor?.show()
                }
            }
        }
    }

    private fun addToDeck(what: String) {
        if (what == "current") {
            val st = state ?: return toast("No card to add yet.")
            if (layout == null) return toast("Choose a layout folder first.")
            val copy = CardState(LinkedHashMap(st.values), LinkedHashMap(st.files))
            addDeckCards { listOf(deckRender(copy, "Current card")) }
            return
        }
        val sets = what == "sets"
        if (sets && layout == null) return toast("Choose a layout folder first.")
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (sets) "*/*" else "image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(intent, if (sets) REQ_DECK_SETS else REQ_DECK_PICTURES)
    }

    private fun importToDeck(uris: List<Uri>, sets: Boolean) {
        if (sets && layout == null) return toast("The layout is not loaded yet. Add the sets again.")
        addDeckCards {
            uris.map { uri ->
                {
                    val name = displayName(uri).substringBeforeLast('.')
                    val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    if (sets) deckRender(CardState.from(CardSet.read(bytes)), name)() else listOf(DeckPicture(name, deckStore.addPicture(bytes), "", "From picture"))
                }
            }
        }
    }

    private class DeckPicture(val name: String, val file: String, val back: String, val source: String)

    /** Runs each job off the main thread and puts the cards it makes into the deck; a failed file is reported. */
    private fun addDeckCards(jobs: () -> List<() -> List<DeckPicture>>) {
        val id = deckPage.deckId
        val section = prefs.getString("deckAddSection", null) ?: Deck.MAIN
        val kind = prefs.getString("deckAddKind", null) ?: "Monster"
        val copies = prefs.getString("deckAddCopies", null)?.toIntOrNull() ?: 1
        val progress = ThemedBuilder(this).setTitle("Adding cards").setMessage("Please wait…").setCancelable(false).show()
        thread {
            val made = ArrayList<DeckPicture>()
            var failed = 0
            var why = ""
            for (job in jobs()) {
                try {
                    made.addAll(job())
                } catch (e: Throwable) {
                    failed++
                    why = e.message ?: e.javaClass.simpleName
                }
            }
            runOnUiThread {
                val deck = deckStore.load(id)
                made.forEach { deck.entries.add(DeckEntry(deck.nextId(), it.name, section, kind, copies, it.file, it.back, it.source)) }
                deckStore.save(id, deck)
                progress.dismiss()
                deckPage.refresh()
                if (failed > 0) toast("$failed could not be added: $why")
            }
        }
    }

    /**
     * Draws a card for the deck, with its own template. Each card of a spread (a Maximum) becomes its own deck card; a
     * double-sided card keeps both sides on one. Called on the main thread; the drawing it returns runs off it.
     */
    private fun deckRender(st: CardState, fileName: String): () -> List<DeckPicture> {
        val wanted = st.values["template"] ?: ""
        val template = templates[wanted]
        if (wanted.isNotBlank() && template == null) return { throw IllegalStateException("the template “$wanted” is not in your templates folder") }
        val base = baseXml
        val current = layout
        val z = zipFile
        val fonts = layoutFonts
        return {
            if (wanted.isNotBlank()) syncTemplateAssets(wanted)
            // A layout of its own, so drawing here never touches the card being edited.
            val l = LayoutParser.parse(if (template == null) base else Templates.applyChain(base, template, templates).xml)
            val parents = if (wanted.isBlank()) emptyList() else Templates.parents(wanted, templates)
            val assets = Assets(z, st.files, cacheDir, wanted.ifBlank { null }, wanted.takeIf { it.isNotBlank() }?.let { File(filesDir, "tpl/$it") }, parents)
            try {
                LayoutUnits.ensure(st.values, l)
                migrateMaterials(l, st)
                TextLayers.sync(l, st.values, st.files.keys.filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) } + (if (current != null) fonts else emptyList()))
                val spread = l.spreadFor(Ctx(l, st.values))
                val scale = 600f / l.width
                fun name(values: Map<String, String>) = values["cardname"]?.replace(Regex("<[^>]*>|\\[\\[|\\]\\]"), "")?.trim()?.ifEmpty { null } ?: fileName
                fun draw(card: Spread.Card): Pair<String, String> {
                    val values = spread!!.view(l, card, st.values)
                    return name(values) to deckStore.addPicture(SpreadDraw.renderer(l, spread, card, st.values, assets, across = false).render(scale))
                }
                when {
                    spread == null -> listOf(DeckPicture(name(st.values), deckStore.addPicture(Renderer(l, Ctx(l, st.values), assets, st.values).render(scale)), "", "From set"))
                    spread.stacked -> {
                        val front = draw(spread.main)
                        val back = spread.cards.firstOrNull { it.isBack }?.let { draw(it).second } ?: ""
                        listOf(DeckPicture(front.first, front.second, back, "From set, double-sided"))
                    }
                    else -> spread.cards.map { val c = draw(it); DeckPicture(c.first, c.second, "", "From set") }
                }
            } finally {
                assets.close()
            }
        }
    }

    // ---- files ----

    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    private fun pickSetsFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )
        startActivityForResult(intent, REQ_SETS_TREE)
    }

    /** Lists the .msoe-set files in the chosen sets folder (names only; nothing is opened or drawn). */
    private fun scanSetsFolder() {
        val saved = prefs.getString("setsTree", null) ?: return
        if (setsScanning) return
        setsScanning = true
        thread {
            try {
                val dir = DocumentFile.fromTreeUri(this, Uri.parse(saved))
                if (dir != null && dir.isDirectory) {
                    setsFolderName = dir.name ?: ""
                    val treeUri = Uri.parse(saved)
                    setRoot = try {
                        scanFast(treeUri, DocumentsContract.getTreeDocumentId(treeUri), dir.name ?: "", "", 0)
                    } catch (e: Exception) {
                        scanNode(dir, "", 0)
                    }
                    setFiles = setRoot?.files ?: emptyList()
                }
            } catch (e: Exception) {
            }
            setsScanning = false
            runOnUiThread { refreshSetsPage() }
        }
    }

    // ---- built-in layout: the APK can carry the layout XML and zip; Set up copies them into a folder the user picks ----

    private fun bundledFiles(): List<String> = try {
        // Only the app's own "layouts" folder: the root of the assets also lists the phone's own files on some
        // makers' Android (Honor / Huawei: wifi_policy.xml, dialects.xml ...), which must never be copied.
        val base = assets.list("layouts")?.filter { it.endsWith(".xml") || it.endsWith(".zip") }?.sorted()?.map { "layouts/$it" } ?: emptyList()
        // DLC templates ride along in assets/templates and are copied into the folder's templates folder.
        val dlc = assets.list("templates")?.filter { it.endsWith(".xml") || it.endsWith(".zip") }?.sorted()?.map { "templates/$it" } ?: emptyList()
        base + dlc
    } catch (e: Exception) {
        emptyList()
    }

    private fun setupFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )
        startActivityForResult(intent, REQ_SETUP)
    }

    /** Copies the built-in files into [tree] and makes an empty `templates` folder. Existing files are kept unless [overwrite]. */
    private fun copyBundled(tree: Uri, names: List<String>, overwrite: Boolean) {
        val progress = ThemedBuilder(this).setTitle("Setting up")
            .setMessage("Copying the layout files. This can take a few seconds.").setCancelable(false).show()
        thread {
            val notes = ArrayList<String>()
            var failed: String? = null
            try {
                val dir = DocumentFile.fromTreeUri(this, tree) ?: throw IllegalStateException("Cannot open that folder.")
                val tdir = dir.findFile("templates") ?: dir.createDirectory("templates") ?: throw IllegalStateException("Could not create the templates folder.")
                for (n in names) {
                    val inTemplates = n.startsWith("templates/")
                    val target = if (inTemplates) tdir else dir
                    val fname = n.substringAfterLast('/')
                    val existing = target.findFile(fname)
                    if (existing != null && !overwrite) {
                        notes.add("kept $n")
                        continue
                    }
                    val f = existing ?: target.createFile(if (n.endsWith(".xml")) "text/xml" else "application/zip", fname)
                        ?: throw IllegalStateException("Could not create $n.")
                    assets.open(n).use { input ->
                        (contentResolver.openOutputStream(f.uri, "wt") ?: throw IllegalStateException("Could not write $n.")).use { out ->
                            input.copyTo(out, 64 * 1024)
                        }
                    }
                    notes.add("wrote $n")
                }
            } catch (e: SecurityException) {
                failed = "this folder was opened read-only. Use Set up and choose it again to allow writing."
            } catch (e: Throwable) {
                failed = e.message ?: e.javaClass.simpleName
            }
            runOnUiThread {
                progress.dismiss()
                if (failed != null) {
                    toast("Set up failed: $failed")
                } else {
                    toast(notes.joinToString(" · "))
                    scan(tree)
                }
            }
        }
    }

    private fun restoreDialog() {
        val names = bundledFiles()
        val uri = folderUri
        if (names.isEmpty() || uri == null) return
        val canWrite = contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
        if (!canWrite) {
            ThemedBuilder(this).setTitle("Allow writing")
                .setMessage("This folder was opened for reading only. Choose the same folder again to let the app restore files in it.")
                .setPositiveButton("Choose folder") { _, _ -> setupFolder() }.setNegativeButton("Cancel", null).show()
            return
        }
        val dlc = names.filter { it.startsWith("templates/") }
        val baseNames = names.filter { !it.startsWith("templates/") }
        val xml = baseNames.filter { it.endsWith(".xml") }
        val zip = baseNames.filter { it.endsWith(".zip") }
        val options = listOf("Layout XML only" to xml, "Pictures and fonts (zip) only" to zip, "DLC templates only" to dlc, "Everything" to names).filter { it.second.isNotEmpty() }
        ThemedBuilder(this).setTitle("Restore built-in files")
            .setItems(options.map { it.first }.toTypedArray()) { _, i ->
                ThemedBuilder(this).setTitle("Replace your copy?")
                    .setMessage("This overwrites ${options[i].second.joinToString(", ")} in your folder with the built-in version. Any edits you made to it are lost.")
                    .setPositiveButton("Replace") { _, _ -> copyBundled(uri, options[i].second, true) }
                    .setNegativeButton("Cancel", null).show()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun pickFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )
        startActivityForResult(intent, REQ_TREE)
    }

    private fun cardFileName(): String =
        (state?.values?.get("cardname") ?: "card").replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "card" }

    private var curSet: Uri? = null
    private var curSetName: String = ""

    private fun setCurSet(uri: Uri?, name: String = "") {
        curSet = uri
        curSetName = name
        prefs.edit().putString("curset", uri?.toString()).putString("cursetname", name).apply()
    }

    private fun saveSet() {
        if (state == null) return toast("No card to save yet.")
        val cur = curSet
        if (cur == null) return saveSetAsNew()
        ThemedBuilder(this).setTitle("Save card set")
            .setMessage("Replace “${curSetName.removeSuffix(".msoe-set")}”, or keep it and save this card as a new set?")
            .setPositiveButton("Overwrite") { _, _ -> overwriteSet(cur) }
            .setNeutralButton("Save as new") { _, _ -> saveSetAsNew() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun overwriteSet(uri: Uri) {
        val l = layout ?: return
        val st = state ?: return
        try {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(SetWriter.build(l, st)) }
            toast("Saved ${curSetName.removeSuffix(".msoe-set")}.")
        } catch (e: Exception) {
            toast("Could not overwrite that file. Choose where to save instead.")
            saveSetAsNew()
        }
    }

    private fun saveSetAsNew() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "${cardFileName()}.msoe-set")
        startActivityForResult(intent, REQ_SAVE)
    }

    private var pendingImage: ByteArray? = null

    private fun saveImage() {
        val cur = lastBmp ?: return toast("No card to save yet.")
        // Heights follow the layout's own shape (613.63 / 421 = the PSD's 1185 / 813), so nothing is stretched.
        val shape = layout?.let { it.height / it.width } ?: (1185f / 813f)
        // The official proxy is always 804 x 1172, but only for a card of the proxy's shape (anything else would stretch).
        val proxy = Math.abs(shape - 1172f / 804f) < 0.01f
        val sizes = (if (proxy) listOf(804 to 1172) else emptyList()) + listOf(549, 561, 813, 1122, 1388, 1626).map { w -> w to Math.round(w * shape) }
        // Layout size: one pixel per layout unit (a template written in pixels, e.g. 1920 × 1080, saves at exactly that).
        val lw = layout?.let { Math.round(it.width) } ?: cur.width
        val lh = layout?.let { Math.round(it.height) } ?: cur.height
        // With a spread the sizes are of one card; the labels show the whole picture.
        val spread = spreadNow()
        val across = spread?.cols ?: 1
        val down = spread?.rows ?: 1
        val pw = cur.width / (shownSpread?.cols ?: 1)
        val ph = cur.height / (shownSpread?.rows ?: 1)
        val labels = arrayOf("Layout size (${lw * across} × ${lh * down})", "Preview size (${pw * across} × ${ph * down})") +
            sizes.mapIndexed { n, it -> "${it.first * across} × ${it.second * down}" + if (n == 0 && proxy) "  (official proxy)" else "" }.toTypedArray()
        ThemedBuilder(this).setTitle("Image size")
            .setItems(labels) { _, i ->
                val w = when (i) { 0 -> lw; 1 -> pw; else -> sizes[i - 2].first }
                val h = when (i) { 0 -> lh; 1 -> ph; else -> sizes[i - 2].second }
                ThemedBuilder(this).setTitle("Format")
                    .setItems(arrayOf("PNG (lossless)", "JPG high (95%)", "JPG medium (80%)", "JPG small (60%)")) { _, f ->
                        val q = intArrayOf(0, 95, 80, 60)[f]
                        exportImage(w, h, q)
                    }
                    .setNegativeButton("Cancel", null).show()
            }
            .setNegativeButton("Cancel", null).show()
    }

    /** Draws the card again at the chosen width (so big sizes stay sharp), then asks where to save it. q = 0 means PNG. */
    private fun exportImage(w: Int, h: Int, q: Int) {
        val l = layout ?: return toast("Choose a layout folder first.")
        val st = state ?: return
        val z = zipFile
        setStatus("Preparing the image…")
        thread {
            try {
                var bmp: Bitmap = lastBmp!!
                // w and h are one card's size; a spread is several cards joined, so it is always drawn again.
                val ctx = Ctx(l, st.values)
                val spread = l.spreadFor(ctx)
                if (spread != null || bmp.width != w) {
                    val assets = Assets(z, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
                    var big = if (spread == null) Renderer(l, ctx, assets, st.values).render(w / l.width)
                    // A double-sided card saves the side that shows.
                    else if (spread.stacked) SpreadDraw.renderer(l, spread, selectedCard(spread), st.values, assets, across = false).render(w / l.width)
                    else {
                        val first = SpreadDraw.renderer(l, spread, spread.cards.first(), st.values, assets).render(w / l.width)
                        SpreadDraw.join(first, spread.cards.first(), l, spread, st.values, assets, w / l.width).bitmap
                    }
                    val full = w * (spread?.cols ?: 1)
                    val hh = (if (w == 804) h else Math.round(w * l.height / l.width)) * (spread?.rows ?: 1)
                    bmp = if (big.width == full && big.height == hh) big else Bitmap.createScaledBitmap(big, full, hh, true)
                }
                val out = java.io.ByteArrayOutputStream()
                if (q == 0) bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                else {
                    val flat = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(flat)
                    c.drawColor(Color.WHITE)
                    c.drawBitmap(bmp, 0f, 0f, null)
                    flat.compress(Bitmap.CompressFormat.JPEG, q, out)
                }
                pendingImage = out.toByteArray()
                runOnUiThread {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(if (q == 0) "image/png" else "image/jpeg")
                        .putExtra(Intent.EXTRA_TITLE, "${cardFileName()}.${if (q == 0) "png" else "jpg"}")
                    startActivityForResult(intent, REQ_PNG)
                }
            } catch (e: Throwable) {
                runOnUiThread { setStatus("Could not prepare the image: ${e.javaClass.simpleName}: ${e.message}") }
            }
        }
    }

    /** Artwork can be huge; keep it at most 2000 px on its long side and store it as PNG. */
    /** Width / height of the box this image option is drawn in right now, or null when the layout has none. */
    private fun artAspect(l: Layout, st: CardState, key: String): Float? {
        // A crop="w/h" on the setting itself (custom star, custom icon), else the shape of the element it fills.
        l.datas[key]?.crop?.let { return it }
        val ctx = Ctx(l, st.values)
        for (e in l.elements) {
            if (e.kind != "image" || e.resolve("click", ctx) != key) continue
            for (c in e.sizes) {
                val w = c.whenExpr
                if (w == null || Expr.eval(w, ctx)) {
                    val r = c.value
                    // Shared artwork stretches from the first card's window to the last one's.
                    val spread = spreadNow()?.takeIf { it.flip == null && e in it.sharedElements(l) }
                    val across = if (spread != null) (spread.cols - 1) * l.width else 0f
                    val down = if (spread != null) (spread.rows - 1) * l.height else 0f
                    if (r.width > 0f && r.height > 0f) return (r.width + across) / (r.height + down)
                }
            }
        }
        return null
    }

    /** Crop again: from the uncropped picture when the card has it, else from the saved one. */
    private fun recropArtwork(key: String) {
        val st = editing() ?: return
        val path = st.values.inherited(key) ?: return
        val bytes = st.files[ART_ORIG + path] ?: st.files[path] ?: return
        try {
            useArtwork(key, bytes, again = true)
        } catch (e: Exception) {
            setStatus("Could not use that image: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /**
     * Puts the picture in [bytes] into the image setting [key], through the crop screen when the setting has a shape.
     * [again]: [bytes] is the card's own picture being cropped again, so the crop screen starts at the last frame.
     */
    private fun useArtwork(key: String, bytes: ByteArray, again: Boolean) {
        val l = layout ?: return
        val whole = state ?: return
        val st = editing() ?: return
        // A card's own picture gets its own file name, so the cards of a spread do not overwrite each other's.
        val own = spreadNow()?.let { s -> selectedCard(s).takeUnless { it.isMain || key in s.sharedSettings(l) } }
        val def = l.datas[key]?.default ?: ""
        var fileName = Ctx(l, st.values).sub(def).ifBlank { "$key.png" }
        if (!fileName.contains('.')) fileName += ".png"
        if (own != null) fileName = own.filePrefix + fileName
        var frame: String? = null
        fun store(png: ByteArray, cropped: Boolean) {
            val old = st.values[key]
            if (old != null && old != fileName) st.files.remove(ART_ORIG + old)
            st.files[fileName] = png
            // The uncropped picture stays beside a cropped one, so the crop can be changed later.
            if (cropped) st.files[ART_ORIG + fileName] = bytes else st.files.remove(ART_ORIG + fileName)
            frame?.let { st.values[ART_CROP + key] = it } ?: st.values.remove(ART_CROP + key)
            st.values[key] = fileName
            renderState(whole)
            currentEditor?.refreshThumb(key)
        }
        val aspect = artAspect(l, if (own == null) whole else st, key)
        if (aspect == null) {
            store(fullPng(bytes), false)
            return
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        // Artwork across a spread is very wide or tall, so it keeps more pixels.
        val longSide = if (aspect > 2f || aspect < 0.5f) 2400 else 2000
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= longSide) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("That file is not an image.")
        // The frame is saved in shares of the preview's width, so it survives another preview size.
        val pw = bmp.width.toFloat()
        val last = if (!again || st.files[ART_ORIG + st.values[key]] == null) null else st.values[ART_CROP + key]?.split(',')?.let { v ->
            val n = v.take(4).mapNotNull { it.toFloatOrNull() }
            if (v.size < 6 || n.size != 4) null else CropParams(n[0] * pw, n[1] * pw, n[2] * pw, n[3], v[4] == "1", v[5] == "1", (v.getOrNull(6)?.toFloatOrNull() ?: 0f) * pw)
        }
        Cropper.show(this, bmp, bytes, bounds.outWidth, aspect, onCrop = { cropped ->
            val out = java.io.ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
            store(out.toByteArray(), true)
        }, onWhole = { original ->
            frame = null
            store(if (original) fullPng(bytes) else shrinkToPng(bytes, longSide), false)
        }, start = last, onParams = { p ->
            frame = "${p.cx / pw},${p.cy / pw},${p.fw / pw},${p.theta},${if (p.flipH) 1 else 0},${if (p.flipV) 1 else 0}" + if (p.fh > 0f) ",${p.fh / pw}" else ""
        })
    }

    /** The whole picture at full resolution: a PNG is kept byte for byte, anything else is decoded without shrinking. */
    private fun fullPng(bytes: ByteArray): ByteArray {
        if (bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()) return bytes
        return try {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalArgumentException("That file is not an image.")
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        } catch (e: OutOfMemoryError) {
            shrinkToPng(bytes)
        }
    }

    private fun shrinkToPng(bytes: ByteArray, longSide: Int = 2000): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= longSide) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("That file is not an image.")
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun pickSet() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        startActivityForResult(intent, REQ_SET)
    }

    private fun loadSet(uri: Uri) {
        if (layout == null) return toast("Choose a layout folder first.")
        setStatus("Reading card set…")
        showTab(0)
        thread {
            try {
                val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                val set = CardSet.read(bytes)
                runOnUiThread { addRecent(uri, displayName(uri)); setCurSet(uri, displayName(uri)) }
                renderCard(set)
            } catch (e: Exception) {
                runOnUiThread { setStatus("Could not read that card set: ${e.javaClass.simpleName}: ${e.message}") }
            }
        }
    }

    @Deprecated("Fine for this small activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == FieldEditDialog.REQ_PICTURE || requestCode == FieldEditDialog.REQ_IMPORT || requestCode == FieldEditDialog.REQ_EXPORT) {
            data?.data?.let { fieldEditor?.result(requestCode, it) }
            return
        }
        // Several files can come back at once for the deck.
        if (requestCode == REQ_DECK_PICTURES || requestCode == REQ_DECK_SETS) {
            val clip = data?.clipData
            val uris = if (clip != null) (0 until clip.itemCount).map { clip.getItemAt(it).uri } else listOfNotNull(data?.data)
            importToDeck(uris, sets = requestCode == REQ_DECK_SETS)
            return
        }
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_SETUP -> {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } catch (e: Exception) {
                    // Some providers refuse persistence; the copy below still works this session.
                }
                prefs.edit().putString("tree", uri.toString()).apply()
                if (bundledFiles().isNotEmpty()) copyBundled(uri, bundledFiles(), false)
                else {
                    scan(uri)
                    Downloader(this, uri) { scan(uri) }.show()
                }
            }
            REQ_TREE -> {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (e: Exception) {
                    // Some providers refuse persistence; the scan below still works this session.
                }
                prefs.edit().putString("tree", uri.toString()).apply()
                scan(uri)
            }
            REQ_SETS_TREE -> {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } catch (e: Exception) {
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (e2: Exception) {
                    }
                }
                prefs.edit().putString("setsTree", uri.toString()).apply()
                scanSetsFolder()
            }
            REQ_LAYER -> handleLayerImage(uri)
            REQ_FX_FILE -> {
                val (kind, done) = pendingFxImport ?: return
                pendingFxImport = null
                val st = state ?: return done(null)
                try {
                    val path = if (kind == "font") storeFont(st, uri) else {
                        val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalArgumentException("That file is not a picture.")
                        bmp.recycle()
                        val name = (DocumentFile.fromSingleUri(this, uri)?.name ?: "pattern.png").substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_")
                        val file = NameStyleEditor.PATTERN_DIR + (if (name.contains('.')) name else "$name.png")
                        st.files[file] = bytes
                        file
                    }
                    layout?.let { syncText(it, st) }
                    toast("Imported ${path.substringAfterLast('/').substringBeforeLast('.')}")
                    done(path)
                } catch (e: Exception) {
                    toast(e.message ?: "Could not import that file.")
                    done(null)
                }
            }
            REQ_FONT -> {
                val key = pendingImageKey ?: return
                val l = layout ?: return
                val whole = state ?: return
                val st = editing() ?: return
                try {
                    val file = storeFont(st, uri)
                    val name = file.substringAfterLast('/')
                    val target = key.replaceFirst("fontimport_", "font_")
                    st.values[target] = file
                    syncText(l, whole)
                    renderState(whole)
                    toast("Imported ${name.substringBeforeLast('.')}")
                    TextLayers.ownerOf(key)?.let { openEditor("layermenu_" + TextLayers.tm(it)) }
                    // A <textmenu> box's Font row: reopen that box's menu.
                    if (l.datas[key]?.type == "fontchoice") {
                        l.elements.firstOrNull { it.options["fontpick"]?.contains("{{$key}}") == true }?.attrs?.get("click")?.let { openEditor(it) }
                    }
                } catch (e: Exception) {
                    toast(e.message ?: "Could not import that font.")
                }
            }
            REQ_IMAGE -> {
                val key = pendingImageKey ?: return
                try {
                    useArtwork(key, contentResolver.openInputStream(uri)!!.use { it.readBytes() }, again = false)
                } catch (e: Exception) {
                    setStatus("Could not use that image: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            REQ_SAVE -> {
                val l = layout ?: return
                val st = state ?: return
                try {
                    contentResolver.openOutputStream(uri)!!.use { it.write(SetWriter.build(l, st)) }
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    } catch (e: Exception) {
                    }
                    addRecent(uri, displayName(uri))
                    setCurSet(uri, displayName(uri))
                    toast("Saved ${st.values["cardname"] ?: "card"}.")
                } catch (e: Exception) {
                    setStatus("Could not save: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            REQ_PNG -> {
                val bytes = pendingImage ?: return
                try {
                    contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                    pendingImage = null
                    toast("Card image saved.")
                } catch (e: Exception) {
                    setStatus("Could not save the image: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
            REQ_SET -> {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } catch (e: Exception) {
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (e2: Exception) {
                    }
                }
                loadSet(uri)
            }
        }
    }

    /**
     * Keeps one copy of the assets in app storage: the dev folder's unzipped copy, or the zip's copy, not both. Also
     * drops copies of templates that are no longer in the folder. Only app storage is touched, never the user's folder;
     * switching back copies the other one in again.
     */
    private fun pruneCopies(usingDev: Boolean) {
        try {
            if (usingDev) {
                File(filesDir, "layout.zip").delete()
                prefs.edit().remove("zipStamp").apply()
            } else {
                File(filesDir, "devassets").deleteRecursively()
                File(filesDir, "devassets.manifest").delete()
            }
            val names = templatesDoc?.listFiles()?.mapNotNull { f ->
                val n = f.name ?: return@mapNotNull null
                if (f.isDirectory) n.lowercase() else if (n.endsWith(".zip", true)) n.dropLast(4).lowercase() else null
            }?.toSet() ?: emptySet()
            File(filesDir, "tpl").listFiles()?.forEach { f ->
                val base = f.name.removeSuffix(".zip.stamp").removeSuffix(".zip").lowercase()
                if (base !in names) {
                    f.deleteRecursively()
                    File(filesDir, "tpl-${f.name}.manifest").delete()
                }
            }
        } catch (e: Exception) {
        }
    }

    /** Mirrors an unzipped assets folder into app storage, copying only files whose size or date changed. Returns the file count. */
    private fun syncDevFolder(src: DocumentFile, target: File, manifest: String = "devassets.manifest"): Int {
        target.mkdirs()
        val manifestFile = File(filesDir, manifest)
        val old = HashMap<String, String>()
        if (manifestFile.exists()) manifestFile.readLines().forEach { l -> if (l.contains('\t')) old[l.substringBefore('\t')] = l.substringAfter('\t') }
        val now = LinkedHashMap<String, String>()
        fun walk(d: DocumentFile, rel: String) {
            for (f in d.listFiles()) {
                val n = f.name ?: continue
                val path = if (rel.isEmpty()) n else "$rel/$n"
                if (f.isDirectory) {
                    walk(f, path)
                } else if (f.isFile) {
                    val stamp = "${f.length()}:${f.lastModified()}"
                    now[path] = stamp
                    val out = File(target, path)
                    if (!out.exists() || old[path] != stamp) {
                        out.parentFile?.mkdirs()
                        contentResolver.openInputStream(f.uri)?.use { i -> out.outputStream().use { i.copyTo(it) } }
                    }
                }
            }
        }
        walk(src, "")
        for (path in old.keys) if (path !in now) File(target, path).delete()
        manifestFile.writeText(now.entries.joinToString("\n") { "${it.key}\t${it.value}" })
        return now.size
    }

    /** Reads the folder: finds the layout XML and the assets ZIP, loads them, and keeps the last good layout on error. */
    private fun scan(tree: Uri) {
        if (scanning) return
        scanning = true
        folderUri = tree
        thread {
            var loaded = false
            try {
                val dir = DocumentFile.fromTreeUri(this, tree)
                if (dir == null || !dir.isDirectory) {
                    runOnUiThread {
                        xmlNote = "Cannot open that folder."
                        refreshLayoutsPage()
                    }
                } else {
                    folderName = dir.name ?: ""
                    val files = dir.listFiles()
                    // The layout is the XML that has a ZIP of the same name (yugioh-9-en.xml + yugioh-9-en.zip); other
                    // .xml / .zip files in the folder (old copies, base.zip, stray files) are ignored. Without a pair:
                    // the first XML that looks like a layout, and the first ZIP.
                    val xmls = files.filter { it.isFile && it.name?.endsWith(".xml", true) == true && !it.name.equals(FieldFiles.NAME, true) }.sortedBy { it.name?.lowercase() }
                    val zips = files.filter { it.isFile && it.name?.endsWith(".zip", true) == true }.sortedBy { it.name?.lowercase() }
                    fun stem(n: String?) = (n ?: "").substringBeforeLast('.').lowercase()
                    val paired = xmls.firstOrNull { x -> zips.any { stem(it.name) == stem(x.name) } }
                    val xml = paired ?: xmls.firstOrNull { x ->
                        try {
                            contentResolver.openInputStream(x.uri)!!.bufferedReader(Charsets.UTF_8).use { r ->
                                val head = CharArray(4096).let { b -> String(b, 0, maxOf(0, r.read(b))) }
                                head.contains("<styleinfo") || head.contains("<style ") || head.contains("<data ")
                            }
                        } catch (e: Exception) { false }
                    } ?: xmls.firstOrNull()
                    // The layout names its own ZIP in <styleinfo><url>; then the same name as the XML; then the first.
                    val urlName = try {
                        xml?.let { x ->
                            contentResolver.openInputStream(x.uri)!!.bufferedReader(Charsets.UTF_8).use { r ->
                                val head = CharArray(8192).let { b -> String(b, 0, maxOf(0, r.read(b))) }
                                Regex("<url>\\s*([^<]+?)\\s*</url>").find(head)?.groupValues?.get(1)?.substringAfterLast('/')
                            }
                        }
                    } catch (e: Exception) { null }
                    val zip = zips.firstOrNull { urlName != null && it.name.equals(urlName, true) }
                        ?: zips.firstOrNull { stem(it.name) == stem(xml?.name) } ?: zips.firstOrNull()
                    if (xml == null) {
                        xmlName = ""
                        xmlUri = null
                        xmlError = null
                        xmlNote = "No .xml layout found in this folder."
                    } else {
                        xmlUri = xml.uri
                        xmlName = xml.name ?: "layout.xml"
                        xmlModified = xml.lastModified()
                        val text = contentResolver.openInputStream(xml.uri)!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        baseXml = text
                        val tdir = files.firstOrNull { it.isDirectory && it.name.equals("templates", true) }
                        templatesDoc = tdir
                        templates = if (tdir == null) emptyMap() else tdir.listFiles()
                            .filter { it.isFile && it.name?.endsWith(".xml", true) == true }
                            .mapNotNull { f ->
                                try {
                                    val n = (f.name ?: return@mapNotNull null).removeSuffix(".xml").removeSuffix(".XML")
                                    n to Templates.info(n, contentResolver.openInputStream(f.uri)!!.bufferedReader(Charsets.UTF_8).use { it.readText() })
                                } catch (e: Exception) {
                                    null
                                }
                            }.sortedBy { it.first.lowercase() }.toMap(LinkedHashMap())
                        if (selectedTemplate.isNotBlank() && !templates.containsKey(selectedTemplate)) selectedTemplate = ""
                        syncTemplateAssets(selectedTemplate)
                        watchedStamp = watchStamp(xml.uri)
                        try {
                            val l = buildLayout(text)
                            layout = l
                            xmlError = null
                            xmlLoadedAt = System.currentTimeMillis()
                            val images = l.elements.count { it.kind == "image" }
                            xmlNote = "${l.width.toInt()}×${l.height.toInt()} · ${l.datas.size} options · $images images"
                            loaded = true
                        } catch (e: LayoutParser.ParseError) {
                            val lines = (mergedXml ?: text).lines()
                            val from = maxOf(1, e.line - 2)
                            val ctx = (from..minOf(lines.size, e.line)).joinToString("\n") { n ->
                                "${n.toString().padEnd(5)}${lines[n - 1].trim().take(60)}"
                            }
                            xmlError = ParseInfo(e.line, e.message ?: "problem", ctx)
                        }
                    }
                    val dev = if (dir.name.equals(DEV_FOLDER, true)) dir else files.firstOrNull { it.isDirectory && it.name.equals(DEV_FOLDER, true) }
                    // The dev folder switches Developer mode on (updates from the ongoing builds); without it, the
                    // hand switch decides. A change re-checks for an app update on the new channel.
                    if ((dev != null) != devFolderFound) {
                        devFolderFound = dev != null
                        runOnUiThread {
                            prefs.edit().remove("update_skip").remove("update_last").apply()
                            appUpdate = null
                            refreshLayoutsDot()
                            checkAppUpdate(force = false)
                            lastUpdateCheck = 0L
                            checkUpdates()
                            if (tab == 1) refreshLayoutsPage()
                        }
                    }
                    if (dev != null) {
                        runOnUiThread { setStatus("Syncing $DEV_FOLDER…") }
                        val target = File(filesDir, "devassets")
                        val n = syncDevFolder(dev, target)
                        pruneCopies(usingDev = true)
                        zipFile = target
                        zipName = "$DEV_FOLDER (unzipped)"
                        zipOk = true
                        zipInfo = "Dev assets · $n files, read from the folder"
                    } else if (zip == null) {
                        pruneCopies(usingDev = false)
                        zipName = ""
                        zipOk = false
                    } else {
                        pruneCopies(usingDev = false)
                        zipName = zip.name ?: "assets.zip"
                        val target = File(filesDir, "layout.zip")
                        val stamp = "${zip.length()}:${zip.lastModified()}"
                        if (!target.exists() || prefs.getString("zipStamp", "") != stamp) {
                            runOnUiThread { setStatus("Copying $zipName (${zip.length() / 1024 / 1024} MB)…") }
                            contentResolver.openInputStream(zip.uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
                            prefs.edit().putString("zipStamp", stamp).apply()
                        }
                        zipFile = target
                        zipOk = true
                        zipInfo = "Frames, fonts, icons · ${target.length() / 1024 / 1024} MB"
                    }
                }
            } catch (e: Exception) {
                xmlNote = "Error: ${e.javaClass.simpleName}: ${e.message}"
            }
            runOnUiThread {
                scanning = false
                refreshLayoutsPage()
                if (loaded) {
                    val st = state
                    if (st != null) renderState(st) else if (zipOk) renderCard(readAutosave())
                }
            }
        }
    }

    /** Starts editing a card (a saved set, or null for the layout's defaults) and draws it. */
    private fun renderCard(set: CardSet?, newCard: Boolean = false) {
        if (newCard) setCurSet(null)
        val st = CardState.from(set)
        if (set != null) {
            val wanted = st.values["template"] ?: ""
            if (wanted != selectedTemplate && (wanted.isBlank() || templates.containsKey(wanted))) {
                selectedTemplate = wanted
                prefs.edit().putString("template", wanted).apply()
                syncTemplateAssets(wanted)
                try {
                    layout = buildLayout(baseXml)
                } catch (e: LayoutParser.ParseError) {
                }
                runOnUiThread { refreshLayoutsPage() }
            }
        } else if (selectedTemplate.isNotBlank()) {
            st.values["template"] = selectedTemplate
        }
        state = st
        cardPos = 0 to 0
        runOnUiThread { refreshSetsPage(); cardView.resetZoom() }
        renderState(st)
    }

    /**
     * The edit menu's preview of the text box being edited: cropped from the card just drawn (at 2x), or for a box text
     * layer drawn alone and unrotated (3x). Letter boxes come with it, in the preview's pixels.
     */
    private fun makePreview(r: Renderer, full: Bitmap, l: Layout, ctx: Ctx, a: Assets, st: CardState): TextProbe.Preview? {
        val rects = r.probeRects ?: return null
        val box = r.probeBox ?: return null
        val layer = r.probeLayer
        if (layer != null) {
            // A box text layer: the card under its box, turned upright (rotation and mirroring undone), so the text
            // reads level with the card art behind it. Its letter boxes are already in the layer's own upright frame.
            // The preview's own scale (card px per layout unit), and 3 px of margin on a 421-wide card.
            val k = full.width.toFloat() / l.width
            val pad = 3f * l.unit
            val w = layer.w + 2 * pad
            val h = layer.h + 2 * pad
            val out = Bitmap.createBitmap(Math.ceil((w * k).toDouble()).toInt().coerceAtLeast(1), Math.ceil((h * k).toDouble()).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(out)
            c.translate(w * k / 2f, h * k / 2f)
            // Undo the layer's whole transform (rotation, skew, mirror): card -> the layer's own frame.
            val inv = android.graphics.Matrix()
            // layer.matrix(k) takes the layer's frame (in preview pixels) to the card picture; its inverse goes back.
            if (layer.matrix(k).invert(inv)) c.concat(inv)
            c.drawBitmap(full, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
            val rr = rects.map { it?.let { g -> RectF((g.left + w / 2f) * k, (g.top + h / 2f) * k, (g.right + w / 2f) * k, (g.bottom + h / 2f) * k) } }.toTypedArray()
            return TextProbe.Preview(out, rr, r.probeText, r.probeOverset)
        }
        val k = full.width.toFloat() / l.width
        val pad = 3f * l.unit
        val left = ((box.left - pad) * k).toInt().coerceIn(0, full.width - 1)
        val top = ((box.top - pad) * k).toInt().coerceIn(0, full.height - 1)
        val right = ((box.right + pad) * k).toInt().coerceIn(left + 1, full.width)
        val bottom = ((box.bottom + pad) * k).toInt().coerceIn(top + 1, full.height)
        val crop = Bitmap.createBitmap(full, left, top, right - left, bottom - top)
        val out = rects.map { it?.let { g -> RectF(g.left * k - left, g.top * k - top, g.right * k - left, g.bottom * k - top) } }.toTypedArray()
        return TextProbe.Preview(crop, out, r.probeText, r.probeOverset)
    }

    /**
     * Canvases and empty frames are outlined on screen (never in the card picture), only while the Layers page is
     * open, so the card looks finished the rest of the time.
     */
    private fun updateFrameOutlines(l: Layout, st: CardState) {
        cardView.cardW = l.width
        cardView.emptyFrames = if (layersPanel?.isOpen != true) emptyList()
            else ImageLayers.read(st.values).filter { it.vis && it.id != editingLayerId && it.parent.isEmpty() && (it.isCanvas || (it.isFrame && st.files[it.file] == null)) }
    }

    /** Draws the card being edited on a background thread and shows it. */
    /** The Card page's picture is drawn this many pixels wide (whatever the layout's width; 2 × the old 421). */
    private val PREVIEW_WIDTH = 842f

    private val history = History()
    private var historyCard: CardState? = null
    private var historyTemplate = ""
    private var undoBtn: View? = null
    private var redoBtn: View? = null

    private val markStep = Runnable {
        historyCard?.let { history.mark(it.values, it.files) }
        refreshSteps()
    }

    /** Called on every redraw. Changes that follow each other quickly (a slider, typing) make one undo step. */
    private fun noteStep() {
        val st = state ?: return
        handler.removeCallbacks(markStep)
        if (st !== historyCard || selectedTemplate != historyTemplate) {
            // Another card, or another template (its layout is not part of a step): start again.
            historyCard = st
            historyTemplate = selectedTemplate
            history.reset(st.values, st.files)
            refreshSteps()
        } else handler.postDelayed(markStep, 700)
    }

    private fun refreshSteps() {
        undoBtn?.alpha = if (history.canUndo) 1f else 0.35f
        redoBtn?.alpha = if (history.canRedo) 1f else 0.35f
    }

    private fun undoRedo(redo: Boolean) {
        val st = state ?: return
        if (editWindow != null || cardView.editor != null || cardView.boxEditor != null || layerBoxing) return toast("Finish moving first.")
        // An open menu would still show the old settings: close it, keeping them.
        currentEditor?.menuDialog?.takeIf { it.isShowing }?.dismiss()
        handler.post {
            handler.removeCallbacks(markStep)
            if (st !== historyCard) return@post
            history.mark(st.values, st.files)
            val s = (if (redo) history.redo() else history.undo()) ?: return@post refreshSteps()
            st.values.clear()
            st.values.putAll(s.values)
            st.files.clear()
            st.files.putAll(s.files)
            if (spreadNow()?.cardAt(cardPos.first, cardPos.second) == null) cardPos = 0 to 0
            refreshSwitch(spreadNow())
            refreshDock(true)
            renderState(st)
            layersPanel?.refresh()
            overframeRow?.refresh()
            refreshSteps()
        }
    }

    private fun renderState(st: CardState) {
        val l = layout ?: return
        updateFrameOutlines(l, st)
        val z = zipFile
        // A card saved with the layout at another width (e.g. before the layout went to 813 px) is rescaled first.
        if (builder?.blank != true) LayoutUnits.ensure(st.values, l)
        migrateMaterials(l, st)
        syncText(l, st)
        if (builder == null) noteStep()
        val spread = if (builder != null) null else l.spreadFor(Ctx(l, st.values))
        // While something is moved on the card one card is drawn alone: layers sit on the main card, a text box on its own.
        val onLayer = editingLayerId != null || cardView.editor != null || layerBoxing
        val alone = onLayer || cardView.boxEditor != null
        val focus = spread?.let { if (onLayer) it.main else selectedCard(it) }
        thread {
            val t0 = SystemClock.elapsedRealtime()
            var bmp: Bitmap? = null
            val msg = StringBuilder()
            var assets: Assets? = null
            var newHits: List<Hit> = emptyList()
            var newBoxes: Map<String, RectF> = emptyMap()
            var joined: Spread? = null
            var turn: FlipMotion.Setup? = null
            var cardHits: Map<Pair<Int, Int>, List<Hit>> = emptyMap()
            try {
                // The card being edited: the one card, or the selected card of a spread.
                val values = if (spread == null || focus == null) st.values else spread.view(l, focus, st.values)
                val ctx = Ctx(l, values)
                assets = Assets(z, st.files, cacheDir, selectedTemplate.ifBlank { null }, templateAssetDir(), templateParents())
                val drawing = assets!!
                fun renderer() = if (spread == null || focus == null) Renderer(l, ctx, drawing, values)
                    else SpreadDraw.renderer(l, spread, focus, st.values, drawing, across = !alone && spread.flip == null)
                val r = renderer()
                r.hideLayerId = editingLayerId
                r.probeName = TextProbe.name
                var aboveBmp: Bitmap? = null
                val fits = ArrayList<AutoFit.Group>()
                val editing = editingLayerId?.let { id -> ImageLayers.read(st.values).firstOrNull { it.id == id } }
                if (editing != null) {
                    val ez = ImageLayers.parentOf(editing, ImageLayers.read(st.values))?.z ?: editing.z
                    r.splitZ = ez
                    r.part = 1
                    val r2 = renderer()
                    r2.hideLayerId = editingLayerId
                    r2.splitZ = ez
                    r2.part = 2
                    aboveBmp = r2.render(PREVIEW_WIDTH / l.width)
                    fits.addAll(r2.fitGroups)
                }
                bmp = r.render(PREVIEW_WIDTH / l.width)
                editAbove = aboveBmp
                fits.addAll(r.fitGroups)
                AutoFit.publish(fits)
                bmp?.let { full -> makePreview(r, full, l, ctx, drawing, CardState(values, st.files))?.let { TextProbe.publish(it) } }
                var otherOverset: List<String> = emptyList()
                var otherNotes: List<String> = emptyList()
                val drawn = bmp
                val flipRule = spread?.takeIf { it.stacked }?.flip
                if (spread != null && flipRule != null && focus != null && !alone) {
                    // The other side is drawn too, ready to be turned to.
                    val back = spread.cards.first { it !== focus }
                    val other = SpreadDraw.renderer(l, spread, back, st.values, drawing, across = false).render(PREVIEW_WIDTH / l.width)
                    val main = Ctx(l, st.values)
                    turn = FlipMotion.Setup(other, flipRule.styleFor(main), flipRule.dragFor(main), flipRule.freeFor(main), flipRule.randomFor(main), flipRule.swapFor(main), flipRule.revolutionsFor(main), flipRule.timeFor(main))
                }
                if (spread != null && flipRule == null && spread.cards.size > 1 && focus != null && !alone && drawn != null) {
                    val j = SpreadDraw.join(drawn, focus, l, spread, st.values, drawing, PREVIEW_WIDTH / l.width)
                    bmp = j.bitmap
                    cardHits = j.hits + ((focus.x to focus.y) to r.hits.toList())
                    otherOverset = j.overset
                    otherNotes = j.notes
                    joined = spread
                }
                val ms = SystemClock.elapsedRealtime() - t0
                val blank = assets.missing.filter { isBlankOnPurpose(it) }
                val real = assets.missing.filter { !isBlankOnPurpose(it) }
                msg.append(st.values["cardname"] ?: "Card").append(" · ${r.drawn} elements in $ms ms")
                if (selectedTemplate.isNotBlank()) msg.append(" · template: $selectedTemplate")
                templateNotes.forEach { n -> msg.append("\n").append(n) }
                val undef = undefinedNames.filter { !st.values.containsKey(it) }
                if (undef.isNotEmpty()) {
                    msg.append("\n${undef.size} name(s) used but never defined: ").append(undef.take(6).joinToString(", "))
                    if (undef.size > 6) msg.append(" +${undef.size - 6} more")
                }
                if (real.isNotEmpty()) msg.append(" · ${real.size} not found (tap for details)")
                msg.append("\n")
                newHits = r.hits
                newBoxes = HashMap(r.boxes)
                (r.notes + otherNotes).forEach { msg.append(it).append('\n') }
                // Like Photoshop's red overset mark: say which text boxes have hidden lines.
                (r.overset.map { if (joined != null && focus != null) "${focus.label}: $it" else it } + otherOverset).forEach { msg.append("⊞ Text doesn't fit · ").append(it).append('\n') }
                if (blank.isNotEmpty()) msg.append("Blank on purpose (none/off images): ${blank.size}\n")
                if (real.isNotEmpty()) {
                    msg.append("\nNot found / failed (${real.size}):\n")
                    real.take(25).forEach { msg.append("  • $it\n") }
                    if (real.size > 25) msg.append("  … and ${real.size - 25} more\n")
                }
            } catch (e: Throwable) {
                msg.append("Drawing failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                assets?.close()
            }
            runOnUiThread {
                setStatus(msg.toString())
                refreshDock()
                refreshSwitch(if (alone) null else spread)
                // The card was turned over while this was being drawn: the newer drawing is on its way.
                val stale = spread?.stacked == true && !alone && focus != null && selectedCard(spread).let { it.x != focus.x || it.y != focus.y }
                if (bmp != null && !stale) {
                    lastBmp = bmp
                    cardView.bitmap = bmp
                    cardView.flip = turn
                    cardView.editor?.above = editAbove
                    shownSpread = joined
                    // While one card is drawn alone (something is being moved) the others have not left.
                    if (!alone) {
                        val cells = joined?.let { s -> s.cards.map { it.x - s.minX to it.y - s.minY } } ?: emptyList()
                        val now = cells.joinToString(";")
                        if (now != gathered) {
                            gathered = now
                            val s = joined
                            if (s != null && s.animate && cells.size > 1) cardView.gather(cells, s.cols, s.rows, s.timeFor(Ctx(l, st.values))) else cardView.endGather()
                        }
                    }
                    spreadHits = cardHits
                    if (joined != null) cardView.emptyFrames = emptyList()
                    cardView.invalidate()
                    hits = newHits
                    lastBoxes = newBoxes
                    prefs.edit().putBoolean("restoring", false).apply()
                }
                thread { autosave() }
            }
        }
    }

    /** Layouts ask for names like none.png, off.png or ".png" when an option is switched off; the old app skips them quietly. */
    private fun isBlankOnPurpose(name: String): Boolean {
        if (name.equals("none", ignoreCase = true)) return true
        val base = name.substringAfterLast('/').removeSuffix(".png").lowercase()
        return base in setOf("", "none", "off", "dd_none")
    }

    companion object {
        private const val DEV_FOLDER = "TurtleBox dev"
        private const val REQ_LAYER = 1007
        private const val REQ_SETUP = 1008
        private const val REQ_SETS_TREE = 1006
        private const val REQ_TREE = 1001
        private const val REQ_SET = 1002
        private const val REQ_IMAGE = 1003
        private const val REQ_FONT = 1009
        private const val REQ_FX_FILE = 1010
        private const val REQ_DECK_PICTURES = 1011
        private const val REQ_DECK_SETS = 1012
        private const val REQ_SAVE = 1004
        private const val REQ_PNG = 1005
    }
}
