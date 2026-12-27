package com.wifish.recorder.model

/**
 * Every piece of text shown on the fake captive-portal page.
 * Fully editable in the app (Customize tab) and applied instantly:
 * the portal server reads the live config on every request.
 */
data class PortalPageConfig(
    /** Browser tab / window title. */
    val pageTitle: String = "Wi-Fi Sign In",
    /** Big heading on the page (the "fake information" hook). */
    val heading: String = "Free Wi-Fi Access",
    /** Fake-information paragraph under the heading. */
    val message: String = "Welcome! To continue enjoying your connection, please sign in by entering the Wi-Fi password below.",
    /** Label rendered above the password field. */
    val passwordLabel: String = "Wi-Fi Password",
    /** Placeholder inside the password field. */
    val passwordHint: String = "Enter the network password to continue",
    /** Submit button text. */
    val buttonText: String = "Connect",
    /** Small print at the bottom of the page. */
    val footerText: String = "By connecting you agree to the network terms. Sessions may be logged for security.",
    /** Heading shown after a submission is accepted. */
    val successTitle: String = "You're connected",
    /** Body shown after a submission is accepted. */
    val successMessage: String = "Access granted. Enjoy your connection!",
    /** Accent color for the button/border, as a CSS hex color (e.g. #0ea5e9). */
    val themeColorHex: String = "#0ea5e9",
    /**
     * Optional "correct" password. Blank (default) = every submission is
     * recorded AND accepted with the success page. Non-blank = only this exact
     * password succeeds; anything else is still recorded, then the page shows
     * an incorrect-password retry. Never displayed on the page itself.
     */
    val accessPassword: String = ""
)
