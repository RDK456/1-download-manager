package com.downloadhub.core

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageProbeTest {
    @Test
    fun onlyRealPagesAreSniffed(): Unit = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun serve(path: String, status: Int, vararg headers: Pair<String, String>) = server.createContext(path) {
            headers.forEach { (name, value) -> it.responseHeaders.add(name, value) }
            it.sendResponseHeaders(status, -1)
            it.close()
        }
        serve("/page", 200, "Content-Type" to "text/html; charset=utf-8")
        serve("/moved", 302, "Location" to "/page")
        serve("/file", 200, "Content-Type" to "application/zip")
        serve("/save", 200, "Content-Type" to "text/html", "Content-Disposition" to "attachment; filename=a.html")
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            assertTrue(PageScanner().isPage("$base/page"))
            assertTrue(PageScanner().isPage("$base/moved"))
            assertFalse(PageScanner().isPage("$base/file"))
            assertFalse(PageScanner().isPage("$base/save"))
            assertFalse(PageScanner().isPage("magnet:?xt=urn:btih:abc"))
        } finally {
            server.stop(0)
        }
    }
}
