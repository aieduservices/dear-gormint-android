package com.app.deargovernment.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReporterLinksTest {
    @Test
    fun webLinksStayInTheApp() {
        assertTrue(staysInReporter(REPORTER_URL))
        assertTrue(staysInReporter(MAP_URL))
        assertTrue(staysInReporter("https://deargormint.com/"))
        assertTrue(staysInReporter("http://deargormint.com/"))
        assertTrue(staysInReporter("https://www.youtube.com/watch?v=abc"))
        assertTrue(staysInReporter("https://github.com/aieduservices/dear-gormint-web"))
    }

    @Test
    fun phoneLinksOpenOutside() {
        assertFalse(staysInReporter("mailto:deargormint@aieduservices.com"))
        assertFalse(staysInReporter("tel:100"))
        assertFalse(staysInReporter("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(staysInReporter("market://details?id=com.app.deargovernment"))
        assertFalse(staysInReporter("not a url"))
    }

    @Test
    fun bridgeAcceptsOnlyGoogleSignInRequests() {
        val ok = "123456789012-abcdefghijklmnop0123456789abcdef.apps.googleusercontent.com"
        assertEquals(ok, googleClientIdFrom("""{"type":"google-sign-in","clientId":"$ok"}"""))
        assertNull(googleClientIdFrom("""{"type":"other","clientId":"$ok"}"""))
        assertNull(googleClientIdFrom("""{"type":"google-sign-in","clientId":"evil.example.com"}"""))
        assertNull(googleClientIdFrom("""{"type":"google-sign-in","clientId":"1-a.apps.googleusercontent.com.evil"}"""))
        assertNull(googleClientIdFrom("not json"))
        assertNull(googleClientIdFrom(null))
    }

    @Test
    fun onlyOurSiteMayUseLocation() {
        assertTrue(isOwnSite("https://deargormint.com/"))
        assertTrue(isOwnSite("https://www.deargormint.com"))
        assertFalse(isOwnSite("http://deargormint.com/"))
        assertFalse(isOwnSite("https://deargormint.com.evil.example/"))
        assertFalse(isOwnSite("https://github.com/"))
        assertFalse(isOwnSite(null))
    }
}
