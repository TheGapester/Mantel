package com.family.mantel

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Runs only when NAS_TEST is set, e.g. 127.0.0.1/photos with user "frame" and password "secret". */
class NasLiveTest {
    private val address = System.getenv("NAS_TEST")
    private fun config(a: String = address!!) = parseNasAddress(a)!!.copy(user = "frame", password = "secret")
    private fun error(c: NasConfig) = Nas(c).use { n -> runCatching { n.list() }.exceptionOrNull()?.let(Nas::explain) ?: "worked" }

    @Test fun readsPhotos() {
        assumeTrue(address != null)
        Nas(config()).use { n ->
            val files = n.list()
            assertEquals(listOf("Family\\Ünïcode dir\\c.JPG", "Family\\b.jpg", "a.jpg").sortedBy { it.lowercase() }, files.map { it.path })
            for (f in files) { val t = File.createTempFile("nas", ""); n.download(f.path, t); assertEquals(f.size, t.length()) }
            assertTrue(Nas.isMissing(runCatching { n.download("gone.jpg", File.createTempFile("nas", "")) }.exceptionOrNull()!!))
            assertEquals("still usable after a missing file", 3, n.list().size)
        }
        assertEquals(2, Nas(config("$address/Family")).use { it.list().size })
    }

    @Test fun explainsProblems() {
        assumeTrue(address != null)
        val c = config()
        val wrong = error(c.copy(password = "nope")); println(wrong); assertTrue(wrong.contains("password"))
        val share = error(c.copy(share = "nothere")); println(share); assertTrue(share.contains("no shared folder"))
        val folder = error(c.copy(folder = "nothere")); println(folder); assertTrue(folder.contains("folder inside"))
        val host = error(c.copy(host = "no-such-nas.invalid")); println(host); assertTrue(host.contains("Can't reach"))
    }
}
