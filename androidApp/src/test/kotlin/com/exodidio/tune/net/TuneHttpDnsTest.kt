package com.exodidio.tune.net

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class TuneHttpDnsTest {
    @Test
    fun `prefers ipv4 when both families resolve`() {
        val v4 = InetAddress.getByName("223.86.127.125")
        val v6 = InetAddress.getByName("2409:8a62:3e3:4004::1")
        assertEquals(listOf(v4), preferIpv4(listOf(v6, v4)))
    }

    @Test
    fun `keeps ipv6 when no A record exists`() {
        val v6 = InetAddress.getByName("2409:8a62:3e3:4004::1")
        assertEquals(listOf(v6), preferIpv4(listOf(v6)))
    }

    @Test
    fun `empty resolution stays empty`() {
        assertEquals(emptyList<InetAddress>(), preferIpv4(emptyList()))
    }
}
