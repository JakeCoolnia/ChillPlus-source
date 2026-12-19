package com.chillplus.app.update

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs under Robolectric so org.json (part of Android) is real. */
@RunWith(AndroidJUnit4::class)
class UpdateCheckerTest {

    @Test
    fun `version comparison`() {
        assertTrue(Versions.isNewer("0.3.2", "0.3.1"))
        assertTrue(Versions.isNewer("v0.3.10", "0.3.9")) // numeric, not text
        assertTrue(Versions.isNewer("1.0", "0.9.9"))
        assertTrue(Versions.isNewer("0.3.2", "0.0.1-test"))
        assertFalse(Versions.isNewer("0.3.1", "0.3.1"))
        assertFalse(Versions.isNewer("0.3.1", "0.3.2"))
        assertFalse(Versions.isNewer("0.3.1", "0.3.1-dev")) // suffix ignored
        assertFalse(Versions.isNewer("0.3", "0.3.0"))
    }

    private fun release(tag: String, draft: Boolean = false, pre: Boolean = false, apk: Boolean = true) = """
        {"tag_name":"$tag","draft":$draft,"prerelease":$pre,"html_url":"https://github.com/x/y/releases/tag/$tag",
         "assets":[{"name":"notes.txt","size":3,"browser_download_url":"https://example.invalid/notes.txt"}
         ${if (apk) """,{"name":"ChillPlus.apk","size":1432225,"digest":"sha256:05546CDEE1A00117F6CA6AEB69810C78018D74AB569FE18B60EBA72216D871CB",
           "browser_download_url":"https://github.com/x/y/releases/download/$tag/ChillPlus.apk"}""" else ""}]}
    """.trimIndent()

    @Test
    fun `parses a GitHub release with the APK asset`() {
        val r = UpdateChecker.parseRelease(JSONObject(release("v0.3.2")))!!
        assertEquals("0.3.2", r.version)
        assertEquals(1432225L, r.apkSize)
        assertEquals("05546cdee1a00117f6ca6aeb69810c78018d74ab569fe18b60eba72216d871cb", r.sha256)
        assertTrue(r.apkUrl.endsWith("/v0.3.2/ChillPlus.apk"))
        assertFalse(r.prerelease)
    }

    @Test
    fun `skips drafts and releases without the APK`() {
        assertNull(UpdateChecker.parseRelease(JSONObject(release("v0.4.0", draft = true))))
        assertNull(UpdateChecker.parseRelease(JSONObject(release("v0.4.0", apk = false))))
    }

    @Test
    fun `list picks the newest usable release, including pre-releases`() {
        val list = "[" + listOf(
            release("v0.5.0", draft = true),
            release("v0.4.1", apk = false),
            release("v0.4.0", pre = true),
            release("v0.3.2"),
        ).joinToString(",") + "]"
        val r = UpdateChecker.parseList(list)!!
        assertEquals("0.4.0", r.version)
        assertTrue(r.prerelease)
    }

    // ---- conditional (ETag) checks -------------------------------------------------------

    private val releaseJson = """
        {"tag_name":"v0.3.3","draft":false,"prerelease":false,"html_url":"https://example.invalid/r",
         "body":"Fixes.\n\n### ✨ What's new\n- **Battery at rest**: real level\n- Signal bars\n\n### Install\n- Download it",
         "assets":[{"name":"ChillPlus.apk","size":123,"browser_download_url":"https://example.invalid/a.apk"}]}
    """.trimIndent()

    @Test
    fun `second check sends the ETag and reuses the saved answer on 304`() = kotlinx.coroutines.test.runTest {
        val seenTags = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val tag = ex.requestHeaders.getFirst("If-None-Match")
            seenTags += tag
            if (tag == "\"abc\"") {
                ex.sendResponseHeaders(304, -1)
            } else {
                val bytes = releaseJson.toByteArray()
                ex.responseHeaders.add("ETag", "\"abc\"")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            ex.close()
        }
        server.start()
        val cache = kotlin.io.path.createTempDirectory("etag").toFile()
        try {
            val checker = UpdateChecker(
                repo = "owner/repo", userAgent = "test", includePrerelease = false,
                cacheDir = cache, apiBase = "http://127.0.0.1:${server.address.port}",
            )
            val first = checker.fetchNewest()
            val second = checker.fetchNewest()
            assertEquals(listOf(null, "\"abc\""), seenTags.toList())
            assertEquals(1, checker.notModified)
            assertEquals("0.3.3", first?.version)
            assertEquals(first, second)
            assertEquals(listOf("Battery at rest: real level", "Signal bars"), second?.notes)
        } finally {
            server.stop(0)
            cache.deleteRecursively()
        }
    }

    // ---- what's new -----------------------------------------------------------------------

    @Test
    fun `release notes bullets come from the What's new section`() {
        val body = "Intro text\n\n- not this one\n\n## ✨ What's new\n\n* First [link](https://x.invalid) thing\n- `code` and __bold__\n\n## Other\n- nope"
        assertEquals(listOf("First link thing", "code and bold"), WhatsNew.fromReleaseNotes(body))
    }

    @Test
    fun `without a What's new heading the first list is used`() {
        assertEquals(listOf("one", "two"), WhatsNew.fromReleaseNotes("Notes\n- one\n- two\nMore text\n- three"))
        assertEquals(emptyList<String>(), WhatsNew.fromReleaseNotes("Just a paragraph."))
    }

    @Test
    fun `what's new shows once after an update but not on a fresh install`() {
        assertTrue(WhatsNew.shouldShow("0.3.3", lastSeen = null, wasUpdated = true)) // from 0.3.2, which didn't record it
        assertFalse(WhatsNew.shouldShow("0.3.3", lastSeen = null, wasUpdated = false)) // fresh install
        assertTrue(WhatsNew.shouldShow("0.3.3", lastSeen = "0.3.2", wasUpdated = true))
        assertFalse(WhatsNew.shouldShow("0.3.3", lastSeen = "0.3.3", wasUpdated = true)) // already seen
        assertFalse(WhatsNew.shouldShow("9.9.9", lastSeen = "0.3.3", wasUpdated = true)) // no notes for it
    }
}
