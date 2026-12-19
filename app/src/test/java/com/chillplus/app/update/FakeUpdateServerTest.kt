package com.chillplus.app.update

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest

/**
 * The updater's live path against a local stand-in for GitHub that misbehaves on request
 * (Chill+'s "fake eero" tests for updates). Runs under Robolectric for org.json.
 */
@RunWith(AndroidJUnit4::class)
class FakeUpdateServerTest {
    private lateinit var server: HttpServer
    private lateinit var cache: File
    private lateinit var downloads: File
    private val base get() = "http://127.0.0.1:${server.address.port}"

    private val apk = ByteArray(200_000) { (it * 31 % 251).toByte() }
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    /** What the fake GitHub does next. */
    private var releaseReply: (HttpExchange) -> Unit = { send(it, 200, releaseJson()) }
    private var apkReply: (HttpExchange) -> Unit = { sendBytes(it, 200, apk) }
    private var requests = 0

    private fun releaseJson(tag: String = "v9.9.9", size: Long = apk.size.toLong(), digest: String? = "sha256:$apkSha", draft: Boolean = false) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":false,"html_url":"$base/r","body":"### What's new\n- Example",
         "assets":[{"name":"ChillPlus.apk","size":$size,${digest?.let { "\"digest\":\"$it\"," } ?: ""}
                    "browser_download_url":"$base/apk"}]}
    """.trimIndent()

    private fun send(ex: HttpExchange, code: Int, body: String) = sendBytes(ex, code, body.toByteArray())

    private fun sendBytes(ex: HttpExchange, code: Int, body: ByteArray) {
        ex.sendResponseHeaders(code, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
        ex.close()
    }

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/repos") { requests++; releaseReply(it) }
        server.createContext("/apk") { apkReply(it) }
        server.start()
        cache = kotlin.io.path.createTempDirectory("upd-cache").toFile()
        downloads = kotlin.io.path.createTempDirectory("upd-dl").toFile()
    }

    @After
    fun stop() {
        server.stop(0)
        cache.deleteRecursively()
        downloads.deleteRecursively()
    }

    private fun checker(apiBase: String = base) =
        UpdateChecker("owner/repo", "test", includePrerelease = false, cacheDir = cache, apiBase = apiBase)

    private fun expectIOException(block: suspend () -> Unit): IOException {
        try {
            runBlocking { block() }
        } catch (e: IOException) {
            return e
        }
        fail("expected an IOException")
        throw AssertionError()
    }

    // ---- checking ---------------------------------------------------------------------

    @Test
    fun `normal check and download`() = runBlocking {
        val r = checker().fetchNewest()!!
        assertEquals("9.9.9", r.version)
        var progress = 0f
        val f = checker().download(r, downloads) { progress = it }
        assertEquals(apk.size.toLong(), f.length())
        assertEquals(1f, progress)
    }

    @Test
    fun `server down is a plain error`() {
        val port = ServerSocket(0).use { it.localPort } // nothing listens here now
        expectIOException { checker("http://127.0.0.1:$port").fetchNewest() }
    }

    @Test
    fun `http errors are reported`() {
        for (code in listOf(403, 404, 429, 500, 503)) {
            releaseReply = { send(it, code, """{"message":"nope"}""") }
            val e = expectIOException { checker().fetchNewest() }
            assertTrue(e.message!!.contains("$code"))
        }
    }

    @Test
    fun `garbled reply is a plain error and isn't kept`() {
        releaseReply = {
            it.responseHeaders.add("ETag", "\"bad\"")
            send(it, 200, "<html>Service Unavailable</html>")
        }
        val e = expectIOException { checker().fetchNewest() }
        assertEquals("GitHub sent a reply Chill+ couldn't read", e.message)
        assertTrue("cache should be cleared", cache.listFiles().isNullOrEmpty())
    }

    @Test
    fun `304 without a saved copy can't happen because no ETag is sent`() = runBlocking {
        var sawTag: String? = "unset"
        releaseReply = { sawTag = it.requestHeaders.getFirst("If-None-Match"); send(it, 200, releaseJson()) }
        File(cache, "release-latest.etag").writeText("\"orphan\"") // tag without its saved body
        checker().fetchNewest()
        assertNull(sawTag)
    }

    @Test
    fun `slow but working server still answers`() = runBlocking {
        releaseReply = { Thread.sleep(1_500); send(it, 200, releaseJson()) }
        assertEquals("9.9.9", checker().fetchNewest()?.version)
    }

    @Test
    fun `release without the APK or still a draft offers nothing`() = runBlocking {
        releaseReply = { send(it, 200, """{"tag_name":"v9.9.9","draft":false,"assets":[{"name":"other.zip","size":1,"browser_download_url":"x"}]}""") }
        assertNull(checker().fetchNewest())
        releaseReply = { send(it, 200, releaseJson(draft = true)) }
        assertNull(checker().fetchNewest())
    }

    @Test
    fun `older or same version is not an update`() {
        assertFalse(Versions.isNewer("0.3.3", "0.3.4"))
        assertFalse(Versions.isNewer("0.3.4", "0.3.4"))
        assertTrue(Versions.isNewer("0.3.4", "0.0.1-test"))
    }

    // ---- downloading -------------------------------------------------------------------

    @Test
    fun `wrong checksum is refused and the file removed`() {
        releaseReply = { send(it, 200, releaseJson(digest = "sha256:" + "0".repeat(64))) }
        val r = runBlocking { checker().fetchNewest()!! }
        val e = expectIOException { checker().download(r, downloads) {} }
        assertTrue(e.message!!.contains("checksum"))
        assertTrue(downloads.listFiles().isNullOrEmpty())
    }

    @Test
    fun `cut-off download is refused`() {
        apkReply = { sendBytes(it, 200, apk.copyOf(apk.size / 2)) }
        val r = runBlocking { checker().fetchNewest()!! }
        val e = expectIOException { checker().download(r, downloads) {} }
        assertTrue(e.message!!.contains("incomplete"))
        assertTrue(downloads.listFiles().isNullOrEmpty())
    }

    @Test
    fun `oversized download is stopped early`() {
        apkReply = { sendBytes(it, 200, ByteArray(apk.size * 5)) }
        val r = runBlocking { checker().fetchNewest()!! }
        val e = expectIOException { checker().download(r, downloads) {} }
        assertTrue(e.message!!.contains("bigger"))
        assertTrue(downloads.listFiles().isNullOrEmpty())
    }

    @Test
    fun `download http error is reported`() {
        apkReply = { sendBytes(it, 404, ByteArray(0)) }
        val r = runBlocking { checker().fetchNewest()!! }
        val e = expectIOException { checker().download(r, downloads) {} }
        assertTrue(e.message!!.contains("404"))
    }

    @Test
    fun `only the newest download is kept`() = runBlocking {
        File(downloads, "ChillPlus-0.0.1.apk").writeText("old")
        val r = checker().fetchNewest()!!
        checker().download(r, downloads) {}
        assertEquals(listOf("ChillPlus-9.9.9.apk"), downloads.list()!!.toList())
    }
}
