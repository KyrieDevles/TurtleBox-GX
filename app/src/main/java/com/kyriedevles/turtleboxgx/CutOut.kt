package com.kyriedevles.turtleboxgx

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

/**
 * Removes a picture's background on the phone (ML Kit subject segmentation; Google Play services downloads its model
 * the first time). The picture keeps its size, so the eraser's Restore brush can bring parts back.
 */
object CutOut {
    /** The model looks at a copy this big at most; the mask it finds is stretched back over the full picture. */
    private const val LOOK = 1024

    /** [done] gets the cut-out as a PNG, or null and a message to show. It is called on the main thread. */
    fun run(context: Context, bytes: ByteArray, done: (ByteArray?, String) -> Unit) {
        val full: Bitmap
        val small: Bitmap
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
            full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }) ?: return done(null, "That picture can't be read.")
            val k = minOf(1f, LOOK.toFloat() / maxOf(full.width, full.height))
            small = if (k < 1f) Bitmap.createScaledBitmap(full, maxOf(1, (full.width * k).toInt()), maxOf(1, (full.height * k).toInt()), true) else full
        } catch (e: Throwable) {
            return done(null, "That picture is too big to cut out.")
        }
        val segmenter = SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
        segmenter.process(InputImage.fromBitmap(small, 0))
            .addOnSuccessListener { result ->
                val front = result.foregroundBitmap
                if (front == null || !anything(front)) {
                    segmenter.close()
                    done(null, "No subject found in this picture.")
                } else thread {
                    val png = try {
                        apply(full, front)
                    } catch (e: Throwable) {
                        null
                    }
                    android.os.Handler(context.mainLooper).post {
                        segmenter.close()
                        done(png, if (png == null) "That picture is too big to cut out." else "")
                    }
                }
            }
            .addOnFailureListener { e ->
                // Most often the model is not on the phone yet: ask for it.
                try {
                    ModuleInstall.getClient(context).installModules(ModuleInstallRequest.newBuilder().addApi(segmenter).build())
                } catch (x: Exception) {
                }
                done(null, "The cut-out model isn't ready. Stay online and try again in a minute. (${e.message})")
            }
    }

    private fun anything(b: Bitmap): Boolean {
        for (y in 0 until b.height step maxOf(1, b.height / 64)) for (x in 0 until b.width step maxOf(1, b.width / 64)) {
            if (b.getPixel(x, y) ushr 24 > 127) return true
        }
        return false
    }

    /** [full] trimmed to where [front] has pixels. */
    private fun apply(full: Bitmap, front: Bitmap): ByteArray {
        val out = Bitmap.createBitmap(full.width, full.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(full, 0f, 0f, null)
        c.drawBitmap(front, null, Rect(0, 0, full.width, full.height), Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        val bytes = ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        return bytes.toByteArray()
    }
}
