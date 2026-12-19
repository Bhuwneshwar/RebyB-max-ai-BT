package com.rebyb.vokey

import com.rebyb.vokey.ai.EmailHelpers
import com.rebyb.vokey.ai.ToolGroupValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class Phase3EmailAndCameraTest {

    @Test
    fun emailNotificationFilterRecognizesKnownEmailAppsAndCategory() {
        assertTrue(EmailHelpers.isEmailNotification("com.google.android.gm", null))
        assertTrue(EmailHelpers.isEmailNotification("com.microsoft.office.outlook", null))
        assertTrue(EmailHelpers.isEmailNotification("com.custom.mail", "email"))
        assertFalse(EmailHelpers.isEmailNotification("com.whatsapp", "msg"))
    }

    @Test
    fun imapParserExtractsExistsCountHeadersAndCleanPreview() {
        val selectLines = listOf(
            "* FLAGS (\\Answered \\Flagged \\Deleted \\Seen \\Draft)",
            "* 42 EXISTS",
            "A2 OK [READ-ONLY] INBOX selected"
        )
        assertEquals(42, EmailHelpers.parseImapExistsCount(selectLines))
        assertEquals("\"p@ss\\\"word\"", EmailHelpers.escapeImapString("p@ss\"word"))

        val encodedSubject = Base64.getEncoder().encodeToString("Invoice Update".toByteArray(StandardCharsets.UTF_8))
        val rawFetch = """
            * 42 FETCH (BODY[HEADER.FIELDS (FROM SUBJECT DATE)] {120}
            From: Billing Team <billing@example.com>
            Subject: =?UTF-8?B?$encodedSubject?=
            Date: Sat, 19 Dec 2026 10:00:00 +0530

            BODY[TEXT] {90}
            --abc123
            Content-Type: text/html; charset=UTF-8

            <p>Hello Boss, your order <b>shipped</b>.</p>
            --abc123--
            )
            A3 OK Success
        """.trimIndent()

        val parsed = EmailHelpers.parseImapFetchMessage(rawFetch)
        assertEquals("imap", parsed.source)
        assertEquals("Billing Team <billing@example.com>", parsed.from)
        assertEquals("Invoice Update", parsed.subject)
        assertTrue(parsed.preview.contains("Hello Boss, your order shipped."))
        assertFalse(parsed.preview.contains("<p>"))
    }

    @Test
    fun reservedToolNamesProtectEmailAndCameraTools() {
        assertEquals("get_latest_email_custom", ToolGroupValidator.sanitizeIdentifier("get_latest_email"))
        assertEquals("take_photo_custom", ToolGroupValidator.sanitizeIdentifier("take_photo"))
        assertEquals("take_selfie_custom", ToolGroupValidator.sanitizeIdentifier("take_selfie"))
    }
}
