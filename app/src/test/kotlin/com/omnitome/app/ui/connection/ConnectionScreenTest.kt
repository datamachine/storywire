package com.omnitome.app.ui.connection

import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ConnectionScreenTest {
    @Test
    fun passwordKeyboardUsesPasswordTypeAndDisablesAutocorrect() {
        val options = connectionPasswordKeyboardOptions()

        assertEquals(KeyboardType.Password, options.keyboardType)
        assertEquals(false, options.autoCorrectEnabled)
    }

    @Test
    fun passwordIsMaskedByDefaultAndCanUsePlainTextWhenVisible() {
        val masked = connectionPasswordVisualTransformation(passwordVisible = false)
        val visible = connectionPasswordVisualTransformation(passwordVisible = true)

        assertFalse(masked === VisualTransformation.None)
        assertEquals(VisualTransformation.None, visible)
    }

    @Test
    fun visibilityActionLabelDescribesTheActionAvailable() {
        assertEquals("Show password", connectionPasswordVisibilityDescription(passwordVisible = false))
        assertEquals("Hide password", connectionPasswordVisibilityDescription(passwordVisible = true))
    }

    @Test
    fun connectionCopyLeadsWithPurposeAndKeepsNetworkDetailsInHelp() {
        assertEquals("Connect a remote Audiobookshelf server.", connectionIntroText())
        assertEquals(
            "Use a reachable HTTPS server address. Cloudflare Tunnel, LAN, and Tailscale addresses are supported.",
            connectionHelpText(),
        )
    }
}
