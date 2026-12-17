package com.rebyb.vokey

import com.rebyb.vokey.ai.ContactQueryMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactsHelperTest {

    @Test
    fun devanagariNamesTransliterateToExpectedLatinQueries() {
        assertEquals("suraj", ContactQueryMatcher.transliterateDevanagariToLatin("सूरज"))
        assertEquals("rahul", ContactQueryMatcher.transliterateDevanagariToLatin("राहुल"))
        assertEquals("amit", ContactQueryMatcher.transliterateDevanagariToLatin("अमित"))

        val variants = ContactQueryMatcher.buildQueryVariants("सूरज")
        assertTrue(variants.contains("suraj"))
    }

    @Test
    fun phoneNormalizationDeduplicatesCountryCodeAndFormatting() {
        assertEquals(
            "9876543210",
            ContactQueryMatcher.normalizePhoneKey("+91 98765-43210")
        )
        assertEquals(
            "9876543210",
            ContactQueryMatcher.normalizePhoneKey("09876543210")
        )
        assertEquals(
            "+919876543210",
            ContactQueryMatcher.sanitizeDialNumber("+91 98765-43210")
        )
    }

    @Test
    fun fuzzyPhoneticScoringMatchesAlternateSpellingsAndTransliterations() {
        val variants = ContactQueryMatcher.buildQueryVariants("सूरज")
        assertTrue(ContactQueryMatcher.scoreNameMatch("Suraj Kumar", variants) >= 75)
        assertTrue(ContactQueryMatcher.scoreNameMatch("Sooraj", variants) >= 50)
        assertEquals(0, ContactQueryMatcher.scoreNameMatch("Vikram Sharma", variants))
    }
}
