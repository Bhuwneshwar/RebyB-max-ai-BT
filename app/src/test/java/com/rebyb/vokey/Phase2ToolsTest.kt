package com.rebyb.vokey

import com.rebyb.vokey.ai.Phase2ToolHelpers
import com.rebyb.vokey.ai.ToolGroupValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2ToolsTest {

    @Test
    fun phase2HelpersFormatWifiSsidSmsCallTypesAndRecordingLabels() {
        assertEquals("Home_5G", Phase2ToolHelpers.cleanWifiSsid("\"Home_5G\""))
        assertEquals("", Phase2ToolHelpers.cleanWifiSsid("<unknown ssid>"))
        assertEquals("", Phase2ToolHelpers.cleanWifiSsid(null))

        assertEquals("inbox", Phase2ToolHelpers.smsTypeLabel(1))
        assertEquals("sent", Phase2ToolHelpers.smsTypeLabel(2))

        assertEquals("incoming", Phase2ToolHelpers.callTypeLabel(1))
        assertEquals("outgoing", Phase2ToolHelpers.callTypeLabel(2))
        assertEquals("missed", Phase2ToolHelpers.callTypeLabel(3))
        assertEquals("rejected", Phase2ToolHelpers.callTypeLabel(5))

        assertEquals("meeting_note", Phase2ToolHelpers.sanitizeRecordingLabel("  meeting note! "))
        assertEquals("vokey_rec", Phase2ToolHelpers.sanitizeRecordingLabel("   "))
    }

    @Test
    fun shellValidationAndReservedNamesProtectBuiltInPhase2Tools() {
        assertTrue(Phase2ToolHelpers.validateShellCommand("").isFailure)
        assertEquals("uname -a", Phase2ToolHelpers.validateShellCommand("  uname -a  ").getOrThrow())

        val longText = "a".repeat(50)
        val capped = Phase2ToolHelpers.capShellOutput(longText, maxChars = 10)
        assertTrue(capped.startsWith("aaaaaaaaaa"))
        assertTrue(capped.contains("[truncated]"))

        assertEquals("run_shell_custom", ToolGroupValidator.sanitizeIdentifier("run_shell"))
        assertEquals("read_sms_custom", ToolGroupValidator.sanitizeIdentifier("read_sms"))
        assertEquals("get_location_custom", ToolGroupValidator.sanitizeIdentifier("get_location"))
    }
}
