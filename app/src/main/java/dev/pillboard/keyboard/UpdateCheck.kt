package dev.pillboard.keyboard

import java.net.HttpURLConnection
import java.net.URL

/** What the latest release says. [notes] is empty when it came from the web page fallback. */
internal class UpdateInfo(val build: Int, val url: String, val apk: Boolean, val notes: String, val date: String)

/** GitHub answered, but not with a release we can use. [http] is the status code (0 when it was not a status problem). */
internal class UpdateError(message: String, val http: Int = 0) : Exception(message)

/**
 * Reads the newest release of Glimkey. First the GitHub API; when that fails (rate limit, a release being rebuilt, a
 * network that blocks api.github.com) it asks github.com's own release pages, which have no rate limit. If both fail
 * [explain] says why, so the Update page can show the real reason instead of one generic line.
 */
internal object UpdateCheck {
    private const val REPO = "mchaworks/Glimkey"

    fun latest(): UpdateInfo {
        val first = try { return viaApi() } catch (e: Exception) { e }
        try { return viaWeb() } catch (e: Exception) {
            // two failures: if the second one is a plain network problem the phone is offline, which says more than the first
            throw if (e is java.io.IOException) e else first
        }
    }

    private fun open(url: String, accept: String, follow: Boolean = true): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000; c.instanceFollowRedirects = follow
        c.setRequestProperty("Accept", accept)
        c.setRequestProperty("User-Agent", "Glimkey-update-check")      // GitHub refuses requests without one
        return c
    }

    /** Body of a 2xx answer; any other status becomes an [UpdateError] carrying the code. */
    private fun read(c: HttpURLConnection): String {
        try {
            val code = c.responseCode
            if (code !in 200..299) throw UpdateError("HTTP $code", code)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    /** The build number can sit in three places: the APK name (Glimkey-v1.2.3-build-N.apk), the release text ("(build N, abc1234)") or an old "build-N" tag. */
    private fun buildOf(apkName: String, body: String, tag: String): Int =
        Regex("build-(\\d+)").find(apkName)?.groupValues?.get(1)?.toIntOrNull()
            ?: Regex("\\(build (\\d+)").find(body)?.groupValues?.get(1)?.toIntOrNull()
            ?: tag.removePrefix("build-").toIntOrNull()
            ?: 0

    private fun viaApi(): UpdateInfo {
        val j = org.json.JSONObject(read(open("https://api.github.com/repos/$REPO/releases/latest", "application/vnd.github+json")))
        val body = j.optString("body")
        var url = j.optString("html_url", "https://github.com/$REPO/releases")
        var apk = false; var apkName = ""
        val assets = j.optJSONArray("assets")
        if (assets != null) for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                url = a.optString("browser_download_url", url); apk = true; apkName = a.optString("name"); break
            }
        }
        val n = buildOf(apkName, body, j.optString("tag_name"))
        if (n <= 0) throw UpdateError("No build number in the latest release")
        return UpdateInfo(n, url, apk, body, j.optString("published_at").take(10))
    }

    /** No API: /releases/latest redirects to the tag, and the tag's asset list is a small page with the APK link. */
    private fun viaWeb(): UpdateInfo {
        val c = open("https://github.com/$REPO/releases/latest", "text/html", follow = false)
        val tag = try {
            val code = c.responseCode
            if (code !in 300..399) throw UpdateError("HTTP $code", code)
            (c.getHeaderField("Location") ?: "").substringAfter("/releases/tag/", "").substringBefore('?')
        } finally { c.disconnect() }
        if (tag.isEmpty()) throw UpdateError("No release found", 404)
        val html = read(open("https://github.com/$REPO/releases/expanded_assets/$tag", "text/html"))
        val path = Regex("href=\"([^\"]+\\.apk)\"", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.replace("&amp;", "&")
        val name = path?.substringAfterLast('/') ?: ""
        val n = buildOf(name, "", tag)
        if (n <= 0) throw UpdateError("No build number in the latest release")
        val url = when {
            path == null -> "https://github.com/$REPO/releases/tag/$tag"
            path.startsWith("http") -> path
            else -> "https://github.com$path"
        }
        val date = Regex("datetime=\"(\\d{4}-\\d{2}-\\d{2})").find(html)?.groupValues?.get(1) ?: ""
        return UpdateInfo(n, url, path != null, "", date)
    }

    /** A short line for the Update page: what actually went wrong. */
    fun explain(e: Exception): String = when (e) {
        is UpdateError -> when {
            e.http == 403 || e.http == 429 -> "GitHub is limiting requests right now. Try again in a few minutes"
            e.http == 404 -> "No release is published yet. Try again in a few minutes"
            e.http > 0 -> "GitHub answered with error ${e.http}. Try again later"
            else -> "The latest release has no build number to compare"
        }
        is java.net.UnknownHostException -> "Can't find github.com. Check your connection or Private DNS"
        is java.net.SocketTimeoutException -> "github.com took too long to answer. Try again"
        is javax.net.ssl.SSLException -> "No secure connection to github.com. Check the phone's date and time"
        is java.io.IOException -> "Can't reach github.com. Check your connection"
        else -> "Couldn't read the latest release. Try again later"
    }
}
