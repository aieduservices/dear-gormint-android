package com.app.deargovernment.ui

import org.junit.Assert.assertFalse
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
    fun onlyOurSiteMayUseLocation() {
        assertTrue(isOwnSite("https://deargormint.com/"))
        assertTrue(isOwnSite("https://www.deargormint.com"))
        assertFalse(isOwnSite("http://deargormint.com/"))
        assertFalse(isOwnSite("https://deargormint.com.evil.example/"))
        assertFalse(isOwnSite("https://github.com/"))
        assertFalse(isOwnSite(null))
    }
}
