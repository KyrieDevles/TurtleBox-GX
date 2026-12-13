package com.kyriedevles.turtleboxgx

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates of the app itself: every push to main publishes a build on the "newlook" pre-release, with "Built from
 * commit abc1234" in its notes. This build knows its own commit (BuildConfig.GIT_SHA, empty for local builds, which
 * never ask). A newer build is downloaded and handed to Android's installer (the user confirms there).
 */
object AppUpdate {
    private const val REPO = "KyrieDevles/TurtleBox-GX"
    const val ACTION_INSTALLED = "com.kyriedevles.turtleboxgx.INSTALL_STATUS"

    /** A newer build: its commit, publish date, APK address and size, and the first lines of the commits since ours. */
    class Info(val sha: String, val date: String, val url: String, val size: Long, val notes: List<String>)

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "TurtleBox-GX")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 15000
        c.readTimeout = 20000
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /**
     * The newer build on GitHub, or null (up to date, a local build, or no answer). [dev] (Developer mode) follows the
     * ongoing builds ("newlook", every push); otherwise only finished releases ("stable"). Run off the main thread.
     */
    fun check(dev: Boolean): Info? {
        val mine = BuildConfig.GIT_SHA.trim()
        if (mine.length < 7) return null
        val rel = JSONObject(get("https://api.github.com/repos/$REPO/releases/tags/" + if (dev) "newlook" else "stable"))
        val sha = Regex("commit ([0-9a-f]{7,40})").find(rel.optString("body"))?.groupValues?.get(1) ?: return null
        if (mine.startsWith(sha) || sha.startsWith(mine.take(7))) return null
        val assets = rel.optJSONArray("assets") ?: return null
        var url = ""
        var size = 0L
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk", ignoreCase = true)) { url = a.optString("browser_download_url"); size = a.optLong("size"); break }
        }
        if (url.isEmpty()) return null
        // What changed: the commits from ours to theirs (none listed if GitHub can't compare them).
        val notes = ArrayList<String>()
        try {
            val cmp = JSONObject(get("https://api.github.com/repos/$REPO/compare/${mine.take(12)}...$sha"))
            if (cmp.optString("status") == "behind" || cmp.optString("status") == "identical") return null
            val commits = cmp.optJSONArray("commits")
            if (commits != null) for (i in commits.length() - 1 downTo 0) {
                val m = commits.getJSONObject(i).optJSONObject("commit")?.optString("message")?.lineSequence()?.firstOrNull()?.trim().orEmpty()
                // Website-only changes ("Web: …", "Web on phones: …") are not part of the app.
                if (m.isNotEmpty() && !Regex("^Web\\b").containsMatchIn(m) && !m.contains("developer mode", ignoreCase = true) && !m.contains("update channel", ignoreCase = true) && !m.contains("dev folder", ignoreCase = true)) notes.add(m)
            }
        } catch (e: Exception) {
        }
        return Info(sha, rel.optString("published_at").take(10), url, size, notes)
    }

    /**
     * Downloads the build into an install session and asks Android to install it; Android answers [ACTION_INSTALLED]
     * to MainActivity (with a confirm screen to show). [progress] gets 0..100. Run off the main thread.
     */
    fun install(ctx: Context, info: Info, progress: (Int) -> Unit) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        val id = pi.createSession(params)
        val session = pi.openSession(id)
        try {
            var c = URL(info.url).openConnection() as HttpURLConnection
            c.setRequestProperty("User-Agent", "TurtleBox-GX")
            c.instanceFollowRedirects = true
            // GitHub sends release files from another host: follow redirects across hosts by hand.
            var hops = 0
            while (c.responseCode in 300..399 && hops < 5) {
                val next = c.getHeaderField("Location") ?: break
                c.disconnect()
                c = URL(next).openConnection() as HttpURLConnection
                c.setRequestProperty("User-Agent", "TurtleBox-GX")
                hops++
            }
            if (c.responseCode !in 200..299) throw java.io.IOException("Download failed (HTTP ${c.responseCode})")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: info.size
            c.inputStream.use { input ->
                session.openWrite("TurtleBox-GX.apk", 0, if (total > 0) total else -1).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) { val pct = (done * 100 / total).toInt(); if (pct != last) { last = pct; progress(pct) } }
                    }
                    session.fsync(out)
                }
            }
            c.disconnect()
            val intent = Intent(ctx, MainActivity::class.java).setAction(ACTION_INSTALLED).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getActivity(ctx, 7, intent, flags)
            session.commit(pending.intentSender)
            session.close()
        } catch (e: Exception) {
            session.abandon()
            throw e
        }
    }
}
