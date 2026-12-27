package com.wifish.app

import com.wifish.recorder.engine.PortalPageHtml
import com.wifish.recorder.model.PortalPageConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalPageHtmlTest {

    @Test
    fun loginPageContainsCustomFieldsAndPasswordForm() {
        val cfg = PortalPageConfig(
            heading = "Hotel WiFi — Sign In",
            message = "Guests: enter the room key password below.",
            passwordLabel = "Room Password",
            buttonText = "Join Network"
        )
        val html = PortalPageHtml.buildLoginPage(cfg, ssid = "Hotel-Guest")
        assertTrue(html.contains("Hotel WiFi"))
        assertTrue(html.contains("Room Password"))
        assertTrue(html.contains("Join Network"))
        assertTrue(html.contains("Hotel-Guest"))
        assertTrue(html.contains("name=\"password\""))
        assertTrue(html.contains("action=\"/login\""))
        assertTrue(html.contains("method=\"POST\""))
    }

    @Test
    fun ownerTextIsHtmlEscaped() {
        val cfg = PortalPageConfig(heading = "<script>alert(1)</script>")
        val html = PortalPageHtml.buildLoginPage(cfg, ssid = "<b>evil</b>")
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertFalse(html.contains("<b>evil</b>"))
        assertTrue(html.contains("&lt;b&gt;evil&lt;/b&gt;"))
    }

    @Test
    fun invalidAccentFallsBackToDefault() {
        val cfg = PortalPageConfig(themeColorHex = "not-a-color")
        val html = PortalPageHtml.buildLoginPage(cfg, ssid = "X")
        assertTrue(html.contains("#0ea5e9"))
        assertFalse(html.contains("not-a-color"))
    }

    @Test
    fun successPageShowsCustomText() {
        val cfg = PortalPageConfig(
            successTitle = "You're in!",
            successMessage = "Welcome to the hotel."
        )
        val html = PortalPageHtml.buildSuccessPage(cfg, ssid = "Hotel-Guest")
        assertTrue(html.contains("You&#39;re in!"))
        assertTrue(html.contains("Welcome to the hotel."))
        assertTrue(html.contains("Hotel-Guest"))
    }

    @Test
    fun errorBannerAppearsWhenProvided() {
        val html = PortalPageHtml.buildLoginPage(
            PortalPageConfig(), ssid = "X", errorMessage = "Incorrect password. Please try again."
        )
        assertTrue(html.contains("Incorrect password. Please try again."))
    }
}
