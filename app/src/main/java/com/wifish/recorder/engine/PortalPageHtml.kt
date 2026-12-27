package com.wifish.recorder.engine

import com.wifish.recorder.model.PortalPageConfig
import java.util.Locale

/**
 * Builds the fake captive-portal pages from [PortalPageConfig].
 * Pure string functions (unit-testable on the JVM). All owner-entered text is
 * HTML-escaped before interpolation.
 */
object PortalPageHtml {

    private const val DEFAULT_ACCENT = "#0ea5e9"
    private val HEX_COLOR = Regex("^#[0-9a-fA-F]{6}$")

    fun sanitizeAccent(hex: String): String =
        if (HEX_COLOR.matches(hex.trim())) hex.trim() else DEFAULT_ACCENT

    fun escape(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    fun buildLoginPage(
        config: PortalPageConfig,
        ssid: String,
        errorMessage: String? = null
    ): String {
        val accent = sanitizeAccent(config.themeColorHex)
        val title = escape(config.pageTitle.ifBlank { "Wi-Fi Sign In" })
        val heading = escape(config.heading.ifBlank { "Free Wi-Fi Access" })
        val message = escape(config.message)
        val label = escape(config.passwordLabel.ifBlank { "Password" })
        val hint = escape(config.passwordHint)
        val button = escape(config.buttonText.ifBlank { "Connect" })
        val footer = escape(config.footerText)
        val safeSsid = ssid.trim()
        val ssidLine = if (safeSsid.isNotBlank()) {
            """<div class="ssid">Network: <b>${escape(safeSsid)}</b></div>"""
        } else ""

        val errorBanner = if (!errorMessage.isNullOrBlank()) {
            """<div class="err">${escape(errorMessage)}</div>"""
        } else ""

        return """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="UTF-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <title>$title</title>
          <style>
            * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; }
            body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center; background: #0B111B; color: #E6EDF5; padding: 20px; }
            .card { width: 100%; max-width: 400px; background: #131C2B; border: 1px solid #23324A; border-top: 4px solid $accent; border-radius: 16px; padding: 28px 24px; box-shadow: 0 18px 40px rgba(0,0,0,0.45); }
            .badge { display: inline-block; font-size: 11px; font-weight: 700; letter-spacing: 1px; color: $accent; background: rgba(125,211,252,0.10); border: 1px solid $accent; border-radius: 999px; padding: 4px 12px; margin-bottom: 14px; }
            h1 { margin: 0 0 8px 0; font-size: 24px; color: #FFFFFF; }
            .ssid { font-size: 13px; color: #94A3B8; margin-bottom: 12px; }
            p.msg { margin: 0 0 20px 0; font-size: 14px; line-height: 1.55; color: #CBD5E1; }
            label { display: block; font-size: 13px; font-weight: 600; color: #CBD5E1; margin-bottom: 8px; }
            input[type="password"] { width: 100%; padding: 13px 14px; border-radius: 10px; border: 1px solid #334155; background: #0B111B; color: #FFFFFF; font-size: 16px; outline: none; margin-bottom: 16px; }
            input[type="password"]:focus { border-color: $accent; }
            button { width: 100%; padding: 13px; border: none; border-radius: 10px; background: $accent; color: #FFFFFF; font-weight: 700; font-size: 15px; cursor: pointer; }
            .err { background: rgba(239,68,68,0.15); border: 1px solid rgba(239,68,68,0.5); color: #FCA5A5; padding: 10px 12px; border-radius: 10px; font-size: 13px; margin-bottom: 14px; }
            .foot { margin-top: 16px; font-size: 11px; color: #64748B; line-height: 1.5; text-align: center; }
          </style>
        </head>
        <body>
          <div class="card">
            <div class="badge">WI-FI SIGN IN</div>
            <h1>$heading</h1>
            $ssidLine
            <p class="msg">$message</p>
            $errorBanner
            <form method="POST" action="/login">
              <label for="password">$label</label>
              <input type="password" id="password" name="password" placeholder="$hint" autocomplete="off" autofocus />
              <button type="submit">$button</button>
            </form>
            <div class="foot">$footer</div>
          </div>
        </body>
        </html>
        """.trimIndent()
    }

    fun buildSuccessPage(config: PortalPageConfig, ssid: String): String {
        val accent = sanitizeAccent(config.themeColorHex)
        val title = escape(config.pageTitle.ifBlank { "Wi-Fi Sign In" })
        val heading = escape(config.successTitle.ifBlank { "You're connected" })
        val message = escape(config.successMessage.ifBlank { "Access granted." })
        val safeSsid = ssid.trim()
        val ssidLine = if (safeSsid.isNotBlank()) {
            """<p class="ssid">You are now signed in to <b>${escape(safeSsid)}</b>.</p>"""
        } else ""

        return """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="UTF-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <title>$title</title>
          <style>
            * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; }
            body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center; background: #0B111B; color: #E6EDF5; font-family: sans-serif; padding: 20px; }
            .card { width: 100%; max-width: 400px; background: #131C2B; border: 1px solid #10B981; border-top: 4px solid $accent; border-radius: 16px; padding: 28px 24px; text-align: center; }
            .check { width: 56px; height: 56px; margin: 0 auto 14px; border-radius: 50%; background: rgba(16,185,129,0.18); color: #10B981; display: flex; align-items: center; justify-content: center; font-size: 28px; font-weight: 700; }
            h1 { margin: 0 0 8px 0; font-size: 22px; color: #FFFFFF; }
            p { margin: 0 0 6px 0; font-size: 14px; color: #94A3B8; line-height: 1.55; }
            .ssid { font-size: 13px; }
          </style>
        </head>
        <body>
          <div class="card">
            <div class="check">&#10003;</div>
            <h1>$heading</h1>
            $ssidLine
            <p>$message</p>
          </div>
        </body>
        </html>
        """.trimIndent()
    }

    /** Lowercase helper kept Locale-stable for tests/diagnostics. */
    fun normalizeForMatch(value: String): String = value.lowercase(Locale.US)
}
