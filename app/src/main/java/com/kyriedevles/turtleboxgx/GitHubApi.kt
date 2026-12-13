package com.kyriedevles.turtleboxgx

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.text.DateFormat
import java.util.Date

/**
 * GitHub API reads (release lists, compare). Without signing in, GitHub allows 60 API calls an hour per internet
 * connection, and a phone on mobile data often shares one address with many other people, so that limit can run out
 * without this app's doing. Each answer is kept with its ETag: asking again with If-None-Match gets "304 Not Modified",
 * which GitHub doesn't count against the limit, and the kept copy is used. When the limit is used up and a kept copy
 * exists, that copy is used too. Downloads (github.com/.../releases/download/...) are not API calls and have no such limit.
 */
object GitHubApi {
    class LimitReached(val resetAt: Long) : java.io.IOException(
        "GitHub's limit for this internet connection is used up (it allows 60 checks an hour, shared by everyone on the same network)." +
            (if (resetAt > 0) " Try again after " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(resetAt)) + "." else " Try again in a while.")
    )

    private var ctx: Context? = null
    fun init(c: Context) { ctx = c.applicationContext }
    private fun prefs() = ctx?.getSharedPreferences("turtlebox_gh", Context.MODE_PRIVATE)

    /** The body, or null for 404. Throws [LimitReached] or IOException when there's no answer and nothing kept. */
    fun get(url: String): String? {
        val sp = prefs()
        val keptBody = sp?.getString("b:$url", null)
        val keptTag = sp?.getString("e:$url", null)
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            setRequestProperty("User-Agent", "TurtleBox-GX")
            setRequestProperty("Accept", "application/vnd.github+json")
            if (keptBody != null && keptTag != null) setRequestProperty("If-None-Match", keptTag)
            connectTimeout = 15000
            readTimeout = 30000
        }
        try {
            val code = c.responseCode
            when {
                code == 304 && keptBody != null -> return keptBody
                code in 200..299 -> {
                    val body = c.inputStream.bufferedReader().use { it.readText() }
                    val tag = c.getHeaderField("ETag")
                    if (sp != null && tag != null) sp.edit().putString("b:$url", body).putString("e:$url", tag).apply()
                    return body
                }
                code == 404 -> return null
                code == 403 || code == 429 -> {
                    if (keptBody != null) return keptBody
                    if (c.getHeaderField("X-RateLimit-Remaining") == "0" || code == 429) {
                        val reset = c.getHeaderField("X-RateLimit-Reset")?.toLongOrNull()?.times(1000) ?: 0L
                        throw LimitReached(reset)
                    }
                    throw java.io.IOException("GitHub said $code. Try again later.")
                }
                else -> {
                    if (keptBody != null) return keptBody
                    throw java.io.IOException("GitHub said $code. Try again later.")
                }
            }
        } finally {
            c.disconnect()
        }
    }
}
