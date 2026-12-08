package com.exodidio.tune.net

import java.net.Inet4Address
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TuneHttpClientsTest {
    @Test
    fun `api artwork and audio clients use isolated concurrency limits`() {
        assertEquals(4, TuneHttp.baseClient.dispatcher.maxRequests)
        assertEquals(4, TuneHttp.baseClient.dispatcher.maxRequestsPerHost)

        val artwork = TuneHttp.artworkClient()
        assertEquals(8, artwork.dispatcher.maxRequests)
        assertEquals(8, artwork.dispatcher.maxRequestsPerHost)

        val audio = TuneHttp.audioClient()
        assertEquals(8, audio.dispatcher.maxRequests)
        assertEquals(8, audio.dispatcher.maxRequestsPerHost)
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

    @Test
    fun `pinned trust manager strictly rejects mismatched certificate`() {
        val fakeCert = object : X509Certificate() {
            private val der = byteArrayOf(1, 2, 3, 4)
            override fun getEncoded(): ByteArray = der
            override fun checkValidity() = Unit
            override fun checkValidity(date: java.util.Date?) = Unit
            override fun getVersion(): Int = 3
            override fun getSerialNumber(): java.math.BigInteger = java.math.BigInteger.ONE
            override fun getIssuerDN(): java.security.Principal = java.security.Principal { "CN=Test" }
            override fun getSubjectDN(): java.security.Principal = java.security.Principal { "CN=Test" }
            override fun getNotBefore(): java.util.Date = java.util.Date(0)
            override fun getNotAfter(): java.util.Date = java.util.Date(Long.MAX_VALUE)
            override fun getTBSCertificate(): ByteArray = der
            override fun getSignature(): ByteArray = der
            override fun getSigAlgName(): String = "SHA256withRSA"
            override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
            override fun getSigAlgParams(): ByteArray? = null
            override fun getIssuerUniqueID(): BooleanArray? = null
            override fun getSubjectUniqueID(): BooleanArray? = null
            override fun getKeyUsage(): BooleanArray? = null
            override fun getBasicConstraints(): Int = -1
            override fun verify(key: java.security.PublicKey?) = Unit
            override fun verify(key: java.security.PublicKey?, sigProvider: String?) = Unit
            override fun toString(): String = "FakeCert"
            override fun getPublicKey(): java.security.PublicKey = throw UnsupportedOperationException()
            override fun hasUnsupportedCriticalExtension(): Boolean = false
            override fun getCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
            override fun getNonCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
            override fun getExtensionValue(oid: String?): ByteArray? = null
        }

        val expectedFingerprint = TuneHttp.fingerprintOf(fakeCert)
        assertTrue(TuneHttp.matchesCertificateFingerprint(fakeCert, expectedFingerprint))
        assertFalse(TuneHttp.matchesCertificateFingerprint(fakeCert, "00:11:22:33"))

        val (_, matchingManager) = TuneHttp.buildPinnedTls(expectedFingerprint)
        matchingManager.checkServerTrusted(arrayOf(fakeCert), "RSA")

        val (_, mismatchManager) = TuneHttp.buildPinnedTls("00:11:22:33")
        var threw = false
        try {
            mismatchManager.checkServerTrusted(arrayOf(fakeCert), "RSA")
        } catch (_: CertificateException) {
            threw = true
        }
        assertTrue("Expected CertificateException for mismatched pinned fingerprint", threw)
    }
}
