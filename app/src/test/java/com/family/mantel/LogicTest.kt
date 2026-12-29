package com.family.mantel

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files

class LogicTest {
    @Test fun addresses() {
        assertEquals(NasConfig("192.168.1.20", "photos", "Family\\2024"), parseNasAddress(" 192.168.1.20/photos/Family/2024/ "))
        assertEquals(NasConfig("nas", "photos", ""), parseNasAddress("smb://nas/photos"))
        assertEquals(NasConfig("nas", "My Photos", "a"), parseNasAddress("\\\\nas\\My Photos\\a"))
        assertNull(parseNasAddress("192.168.1.20")); assertNull(parseNasAddress(""))
    }

    @Test fun overlappingFolders() {
        fun o(a: String, b: String) = overlaps(parseNasAddress(a)!!, parseNasAddress(b)!!)
        assertTrue(o("nas/photos", "NAS/Photos")); assertTrue(o("nas/photos", "nas/photos/2024")); assertTrue(o("nas/photos/a/b", "nas/photos/A"))
        assertFalse(o("nas/photos/2024", "nas/photos/2024 extra")); assertFalse(o("nas/photos", "nas/video")); assertFalse(o("nas/photos", "nas2/photos"))
    }

    @Test fun nightCrossesMidnight() {
        assertTrue(isNight(23, 22, 7)); assertTrue(isNight(3, 22, 7))
        assertFalse(isNight(7, 22, 7)); assertFalse(isNight(12, 22, 7))
        assertTrue(isNight(1, 0, 6)); assertFalse(isNight(5, 5, 5))
    }

    @Test fun inOrderLoopsBothWays() {
        val p = Playlist<Int>(); p.update(listOf(1, 2, 3), false)
        assertEquals(listOf(1, 2, 3), p.upcoming(1)); p.moveTo(1, 1)
        assertEquals(listOf(2, 3, 1), p.upcoming(1)); assertEquals(listOf(3, 2, 1), p.upcoming(-1))
        p.update(listOf(0, 1, 2, 3), false)
        assertEquals("keeps its place when photos are added", 1, p.current); assertEquals(2, p.upcoming(1)[0])
        p.update(emptyList(), false); assertTrue(p.upcoming(1).isEmpty()); assertNull(p.current)
    }

    @Test fun shuffleShowsEveryPhotoOncePerRound() {
        val p = Playlist<Int>(); p.update((1..50).toList(), true)
        fun step(): Int { val n = p.upcoming(1)[0]; p.moveTo(n, 1); return n }
        assertEquals(50, List(50) { step() }.toSet().size)
        assertEquals(49, List(49) { step() }.let { step(); it }.toSet().size)
        val before = p.items; p.update((1..50).toList(), true); assertEquals("same photos, same order", before, p.items)
    }

    @Test fun cacheDropsOldestFirst() {
        val d = Files.createTempDirectory("c").toFile()
        val e = Files.createTempDirectory("c").toFile()
        repeat(10) { File(if (it % 2 == 0) d else e, "$it").apply { writeBytes(ByteArray(100)); setLastModified(1_000_000L + it * 10_000) } }
        trim(listOf(d, e), 500); assertEquals(setOf("6", "7", "8", "9"), (d.list()!! + e.list()!!).toSet())
    }

    /** Set HOLD_UPLOADS to a folder to try the phone page in a browser for 60 seconds. */
    @Test fun holdOpenForBrowser() {
        val d = File(System.getenv("HOLD_UPLOADS") ?: return).apply { mkdirs() }
        UploadServer(d, { f -> f.inputStream().use { it.read() == 0xFF } }, {}).use { s ->
            File(d.parentFile, "url").writeText("http://127.0.0.1:${s.port}/?t=${s.code}")
            val end = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < end && !File(d.parentFile, "done").exists()) Thread.sleep(200)
        }
    }

    @Test fun uploads() {
        val d = Files.createTempDirectory("u").toFile(); var added = 0
        UploadServer(d, { it.readBytes()[0] == 7.toByte() }, { added++ }).use { s ->
            fun send(path: String, body: ByteArray?): Int = (URL("http://127.0.0.1:${s.port}$path").openConnection() as HttpURLConnection).run {
                if (body != null) { requestMethod = "POST"; doOutput = true; outputStream.use { it.write(body) } }
                responseCode
            }
            val good = ByteArray(300_000) { 7 }
            assertEquals(200, send("/?t=${s.code}", null)); assertEquals(403, send("/", null))
            assertEquals(403, send("/upload?t=wrong", good)); assertEquals(0, d.list()!!.size)
            assertEquals(415, send("/upload?t=${s.code}", ByteArray(50))); Thread.sleep(200); assertEquals(0, d.list()!!.size)
            assertEquals(200, send("/upload?t=${s.code}&name=..%2F..%2FBeach_1.jpg", good)); assertEquals(1, added)
            assertArrayEquals(good, d.listFiles()!!.single().readBytes())
            assertEquals("....Beach_1.jpg", Photo.FromPhone(d.listFiles()!!.single()).name)
            assertEquals("", Photo.FromPhone(File("1700000000000-123")).name)
            assertEquals("Été 2.jpg", UploadServer.safeName("%C3%89t%C3%A9%202.jpg"))
            assertEquals("", UploadServer.safeName("%zz")); assertEquals(50, UploadServer.safeName("a".repeat(300)).length)
        }
    }
}
