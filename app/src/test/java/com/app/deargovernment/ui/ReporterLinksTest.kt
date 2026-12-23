package com.app.deargovernment.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReporterLinksTest {
    @Test
    fun siteLinksStayInTheReporterTab() {
        assertTrue(staysInReporter(REPORTER_URL))
        assertTrue(staysInReporter("https://deargormint.com/"))
        assertTrue(staysInReporter("https://www.deargormint.com/privacy"))
        assertTrue(staysInReporter("https://DEARGORMINT.com/next#/report-video"))
    }

    @Test
    fun otherLinksOpenOutside() {
        assertFalse(staysInReporter("http://deargormint.com/"))
        assertFalse(staysInReporter("https://www.youtube.com/upload"))
        assertFalse(staysInReporter("https://deargormint.com.evil.example/"))
        assertFalse(staysInReporter("https://play.google.com/store/apps/details?id=com.app.deargovernment"))
        assertFalse(staysInReporter("mailto:deargormint@aieduservices.com"))
        assertFalse(staysInReporter("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(staysInReporter("not a url"))
    }
}
