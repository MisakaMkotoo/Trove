package com.exodidio.tune.net

import java.net.Inet4Address
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TuneHttpClientsTest {
    @Test
    fun `api artwork and audio clients use isolated concurrency limits`() {
        assertEquals(4, TuneHttp.baseClient.dispatcher.maxRequests)
        assertEquals(4, TuneHttp.baseClient.dispatcher.maxRequestsPerHost)

        val artwork = TuneHttp.artworkClient()
        assertEquals(2, artwork.dispatcher.maxRequests)
        assertEquals(2, artwork.dispatcher.maxRequestsPerHost)

        val audio = TuneHttp.audioClient()
        assertEquals(2, audio.dispatcher.maxRequests)
        assertEquals(2, audio.dispatcher.maxRequestsPerHost)
    }

    @Test
    fun `purpose clients share the base connection pool`() {
        assertSame(TuneHttp.baseClient.connectionPool, TuneHttp.artworkClient().connectionPool)
        assertSame(TuneHttp.baseClient.connectionPool, TuneHttp.audioClient().connectionPool)
    }

    @Test
    fun `base client dns only returns ipv4 when host is dual stack`() {
        val addresses = TuneHttp.baseClient.dns.lookup("localhost")
        assertTrue(addresses.isNotEmpty())
        assertTrue(addresses.all { it is Inet4Address })
    }
}
