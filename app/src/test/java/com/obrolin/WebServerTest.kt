package com.obrolin

import com.obrolin.server.IpFilter
import com.obrolin.server.MiniHttpServer
import com.obrolin.server.WebAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class WebServerTest {
    private fun ip(s: String) = InetAddress.getByName(s)

    @Test fun allowsLocalAndTailscale() {
        listOf("192.168.1.20", "10.0.0.5", "172.20.1.1", "127.0.0.1", "100.101.102.103", "169.254.10.1",
            "fd7a:115c:a1e0::1", "fe80::1").forEach { assertTrue(it, IpFilter.isAllowed(ip(it))) }
    }

    @Test fun rejectsPublicAddresses() {
        listOf("8.8.8.8", "100.128.0.1", "100.63.255.255", "172.32.0.1", "2001:4860:4860::8888")
            .forEach { assertFalse(it, IpFilter.isAllowed(ip(it))) }
    }

    @Test fun detectsTailscale() {
        assertTrue(IpFilter.isTailscale(ip("100.64.0.1")))
        assertFalse(IpFilter.isTailscale(ip("192.168.0.1")))
    }

    @Test fun parsesQuery() {
        val q = MiniHttpServer.parseQuery("q=halo%20dunia&period=2&x")
        assertEquals("halo dunia", q["q"])
        assertEquals("2", q["period"])
    }

    @Test fun hashIsStable() {
        assertEquals(64, WebAccess.sha256("abc").length)
        assertEquals(WebAccess.sha256("abc"), WebAccess.sha256("abc"))
    }
}
