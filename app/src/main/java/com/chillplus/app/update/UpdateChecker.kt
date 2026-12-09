package com.chillplus.app.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** A release on GitHub that carries the app's APK. */
data class AppRelease(
    val version: String,
    val apkUrl: String,
    val apkSize: Long,
    /** Lower-case hex SHA-256 from GitHub's asset digest, if GitHub provided one. */
    val sha256: String?,
    val pageUrl: String,
    val prerelease: Boolean,
)

object Versions {
    /** "v0.3.10-test" → [0, 3, 10]. Anything after '-' or '+' is ignored. */
    fun parse(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
            .split('.').map { it.toIntOrNull() ?: 0 }

    fun isNewer(candidate: String, current: String): Boolean {
        val a = parse(candidate)
        val b = parse(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}

/**
 * Asks GitHub for the newest release of [repo]. Sends nothing but a plain request
 * (GitHub sees the phone's IP address and the user agent "ChillPlus/<version>").
 */
class UpdateChecker(
    private val repo: String,
    private val userAgent: String,
    private val includePrerelease: Boolean,
) {
    suspend fun fetchNewest(): AppRelease? = withContext(Dispatchers.IO) {
        if (includePrerelease) {
            parseList(httpGet("https://api.github.com/repos/$repo/releases?per_page=10"))
        } else {
            parseRelease(JSONObject(httpGet("https://api.github.com/repos/$repo/releases/latest")))
        }
    }

    /** Downloads [release]'s APK into [dir], checking size and SHA-256. */
    suspend fun download(release: AppRelease, dir: File, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() } // only ever keep the newest download
        val target = File(dir, "ChillPlus-${release.version}.apk")
        val conn = open(release.apkUrl, accept = "application/octet-stream")
        try {
            if (conn.responseCode != 200) throw IOException("Download failed (HTTP ${conn.responseCode})")
            val total = release.apkSize.takeIf { it > 0 } ?: conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (release.apkSize > 0 && done != release.apkSize) {
                throw IOException("Download incomplete ($done of ${release.apkSize} bytes)")
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (release.sha256 != null && actual != release.sha256) {
                throw IOException("Downloaded file doesn't match GitHub's checksum")
            }
            target
        } catch (e: Exception) {
            target.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGet(url: String): String {
        val conn = open(url, accept = "application/vnd.github+json")
        try {
            if (conn.responseCode != 200) throw IOException("GitHub answered HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, accept: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true // release assets redirect to GitHub's file host (https → https)
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", userAgent)
        }

    companion object {
        const val APK_NAME = "ChillPlus.apk"

        /** The newest non-draft release in a list (newest first) that carries the APK. */
        fun parseList(body: String): AppRelease? {
            val arr = JSONArray(body)
            for (i in 0 until arr.length()) parseRelease(arr.getJSONObject(i))?.let { return it }
            return null
        }

        fun parseRelease(o: JSONObject): AppRelease? {
            if (o.optBoolean("draft")) return null
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name") != APK_NAME) continue
                return AppRelease(
                    version = o.getString("tag_name").removePrefix("v"),
                    apkUrl = a.getString("browser_download_url"),
                    apkSize = a.optLong("size", -1),
                    sha256 = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
                    pageUrl = o.optString("html_url"),
                    prerelease = o.optBoolean("prerelease"),
                )
            }
            return null
        }
    }
}
