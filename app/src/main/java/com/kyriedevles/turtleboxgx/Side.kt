package com.kyriedevles.turtleboxgx

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.view.Gravity
import android.view.ViewGroup
import java.lang.ref.WeakReference

/**
 * Landscape: the menus that sit at the bottom of an upright phone go down the right side instead, beside the card.
 * Docked windows are remembered so turning the phone moves the open ones.
 */
object Side {
    /** Width in pixels of the right-hand column in landscape, set by the main screen. */
    var width = 0

    private class Docked(val dlg: WeakReference<Dialog>, val place: () -> Unit)

    private val open = ArrayList<Docked>()

    fun land(c: Context) = c.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /**
     * Places a showing dialog. Upright, [portrait] puts it where it always was. In landscape it takes the side column,
     * over its whole height ([fill]) or only as tall as it needs. [fit] is told where its top is after a turn, so the
     * card can make room.
     */
    fun dock(dlg: Dialog, fill: Boolean = true, fit: ((Int) -> Unit)? = null, portrait: () -> Unit) {
        fun apply() {
            val w = dlg.window ?: return
            if (land(dlg.context) && width > 0) {
                w.setLayout(width, if (fill) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT)
                w.setGravity(Gravity.END or if (fill) Gravity.TOP else Gravity.BOTTOM)
            } else {
                portrait()
            }
        }
        apply()
        open.removeAll { it.dlg.get()?.isShowing != true }
        open.add(Docked(WeakReference(dlg)) {
            apply()
            if (fit != null) dlg.window?.decorView?.let { v ->
                v.postDelayed({
                    if (dlg.isShowing) {
                        val loc = IntArray(2)
                        v.getLocationOnScreen(loc)
                        fit(loc[1])
                    }
                }, 250)
            }
        })
    }

    /** The phone was turned: move every docked window that is still open. */
    fun turned() {
        open.removeAll { it.dlg.get()?.isShowing != true }
        for (d in open.toList()) d.place()
    }
}
