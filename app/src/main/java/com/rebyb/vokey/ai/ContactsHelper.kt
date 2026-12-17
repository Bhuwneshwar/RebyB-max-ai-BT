package com.rebyb.vokey.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Minimal contact match returned to the AI tool caller (max 5 matches to avoid context bloat).
 */
data class ContactMatch(
    val name: String,
    val phoneNumber: String,
    val phoneType: String
)

/**
 * Result of a filtered on-device contact search.
 */
sealed class ContactSearchResult {
    data object PermissionMissing : ContactSearchResult()
    data class Matches(val items: List<ContactMatch>) : ContactSearchResult()
}

/**
 * Result of attempting to place an outgoing call.
 */
data class CallAttemptResult(
    val ok: Boolean,
    val mode: String,
    val message: String
)

/**
 * Pure Kotlin matching, Devanagari transliteration, and phone normalization helpers
 * so contact lookup logic can be unit-tested cleanly on JVM.
 */
object ContactQueryMatcher {

    /**
     * Builds normalized lowercase search variants from raw user query
     * (supporting both Latin and Devanagari scripts).
     */
    fun buildQueryVariants(rawQuery: String): List<String> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return emptyList()

        val lower = trimmed.lowercase(Locale.ROOT)
        val transliterated = transliterateDevanagariToLatin(trimmed)
        return buildList {
            add(lower)
            if (transliterated.isNotBlank() && transliterated != lower) {
                add(transliterated)
            }
        }.distinct()
    }

    /**
     * Transliterates common Devanagari Hindi names (e.g., "सूरज" -> "suraj")
     * into approximate lowercase Latin spelling for contact matching.
     */
    fun transliterateDevanagariToLatin(input: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            val next = input.getOrNull(i + 1)

            val independentVowel = INDEPENDENT_VOWELS[ch]
            if (independentVowel != null) {
                sb.append(independentVowel)
                i++
                continue
            }

            val consonant = CONSONANTS[ch]
            if (consonant != null) {
                sb.append(consonant)
                when {
                    next == VIRAMA -> {
                        // Halant suppresses inherent 'a'
                        i += 2
                        continue
                    }
                    next != null && DEPENDENT_VOWELS.containsKey(next) -> {
                        sb.append(DEPENDENT_VOWELS[next])
                        i += 2
                        continue
                    }
                    else -> {
                        // Add inherent 'a' except at word end when preceded by another consonant
                        val isEndOfWord = next == null || next.isWhitespace() ||
                            (!CONSONANTS.containsKey(next) && !DEPENDENT_VOWELS.containsKey(next) &&
                                next != ANUSVARA && next != CHANDRABINDU && next != NUKTA)
                        if (!isEndOfWord) {
                            sb.append('a')
                        }
                        i++
                        continue
                    }
                }
            }

            when (ch) {
                ANUSVARA, CHANDRABINDU -> sb.append('n')
                NUKTA, VIRAMA -> Unit
                else -> sb.append(ch.lowercaseChar())
            }
            i++
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Extracts a deduplication key from a phone number (last 10 digits when available).
     */
    fun normalizePhoneKey(rawNumber: String): String {
        val digitsOnly = rawNumber.filter { it.isDigit() }
        return if (digitsOnly.length > 10) digitsOnly.takeLast(10) else digitsOnly
    }

    /**
     * Keeps only dialable phone characters (digits and leading '+').
     */
    fun sanitizeDialNumber(rawNumber: String): String {
        val trimmed = rawNumber.trim()
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        return if (hasPlus && digits.isNotEmpty()) "+$digits" else digits
    }

    /**
     * Scores how well [contactName] matches any variant in [queryVariants].
     * Higher is better; 0 means no match.
     */
    fun scoreNameMatch(contactName: String, queryVariants: List<String>): Int {
        val lowerName = contactName.lowercase(Locale.ROOT).trim()
        if (lowerName.isEmpty() || queryVariants.isEmpty()) return 0

        val nameTokens = lowerName.split(Regex("\\s+")).filter { it.isNotBlank() }
        val nameSkeleton = consonantSkeleton(lowerName)
        var bestScore = 0

        for (variant in queryVariants) {
            val q = variant.trim()
            if (q.isEmpty()) continue

            val score = when {
                lowerName == q -> 100
                nameTokens.any { it == q } -> 90
                lowerName.startsWith(q) -> 80
                nameTokens.any { it.startsWith(q) } -> 75
                lowerName.contains(q) -> 60
                nameSkeleton.isNotEmpty() && nameSkeleton == consonantSkeleton(q) -> 55
                nameSkeleton.length >= 3 && nameSkeleton.contains(consonantSkeleton(q)) &&
                    consonantSkeleton(q).length >= 3 -> 40
                else -> 0
            }
            if (score > bestScore) bestScore = score
        }
        return bestScore
    }

    private fun consonantSkeleton(text: String): String {
        val normalized = text
            .lowercase(Locale.ROOT)
            .replace("ph", "f")
            .replace("v", "w")
            .replace("z", "j")
            .replace("oo", "u")
            .replace("ee", "i")
        return normalized.filter { ch ->
            ch in 'a'..'z' && ch !in charArrayOf('a', 'e', 'i', 'o', 'u', 'h')
        }
    }

    private const val VIRAMA = '\u094D'
    private const val ANUSVARA = '\u0902'
    private const val CHANDRABINDU = '\u0901'
    private const val NUKTA = '\u093C'

    private val INDEPENDENT_VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee",
        'उ' to "u", 'ऊ' to "oo", 'ए' to "e", 'ऐ' to "ai",
        'ओ' to "o", 'औ' to "au", 'ऋ' to "ri"
    )

    private val DEPENDENT_VOWELS = mapOf(
        '\u093E' to "a", // ा
        '\u093F' to "i", // ि
        '\u0940' to "i", // ी
        '\u0941' to "u", // ु
        '\u0942' to "u", // ू
        '\u0947' to "e", // े
        '\u0948' to "ai", // ै
        '\u094B' to "o", // ो
        '\u094C' to "au", // ौ
        '\u0943' to "ri" // ृ
    )

    private val CONSONANTS = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h"
    )
}

/**
 * Provides filtered on-device contact lookups (never dumping the full phonebook)
 * and safe outgoing phone call placement.
 */
class ContactsHelper(context: Context) {

    private val appContext = context.applicationContext

    fun hasReadContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasCallPhonePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.CALL_PHONE
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasAnswerPhoneCallsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ANSWER_PHONE_CALLS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasReadPhoneStatePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Looks up a single incoming phone number via PhoneLookup (zero full-contact dump).
     */
    fun lookupContactNameByNumber(rawNumber: String): String? {
        if (!hasReadContactsPermission()) return null
        val cleaned = rawNumber.trim()
        if (cleaned.isEmpty()) return null

        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(cleaned)
        )
        return runCatching {
            appContext.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.trim()?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    /**
     * Formats an incoming caller name or number naturally for spoken Hindi/Hinglish announcement.
     */
    fun formatCallerForSpeech(contactName: String?, fallbackDisplay: String?, rawNumber: String): String {
        val known = contactName?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackDisplay?.trim()?.takeIf { it.isNotEmpty() }
        if (known != null) return known
        val cleaned = rawNumber.trim()
        return if (cleaned.isNotEmpty()) "ek anjaan number" else "ek unknown caller"
    }

    /**
     * Attempts to answer a ringing call using TelecomManager when ANSWER_PHONE_CALLS is granted.
     * Note: On Android 13-15 some devices restrict this to the Default Dialer; returns false if rejected.
     */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun answerRingingCall(): Boolean {
        if (!hasAnswerPhoneCallsPermission()) return false
        val telecom = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return false
        return runCatching {
            telecom.acceptRingingCall()
            true
        }.getOrDefault(false)
    }

    /**
     * Attempts to reject/end a ringing call using TelecomManager on API 28+ when ANSWER_PHONE_CALLS is granted.
     */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun endRingingCall(): Boolean {
        if (!hasAnswerPhoneCallsPermission() || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val telecom = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager ?: return false
        return runCatching {
            telecom.endCall()
        }.getOrDefault(false)
    }

    /**
     * Queries Android ContactsProvider using an SQL WHERE LIKE filter first
     * and falls back to lightweight phonetic matching only when SQL returns zero hits.
     * Always returns at most [maxResults] deduplicated contacts.
     */
    fun searchContacts(rawQuery: String, maxResults: Int = DEFAULT_MAX_RESULTS): ContactSearchResult {
        if (!hasReadContactsPermission()) {
            return ContactSearchResult.PermissionMissing
        }

        val variants = ContactQueryMatcher.buildQueryVariants(rawQuery)
        if (variants.isEmpty()) {
            return ContactSearchResult.Matches(emptyList())
        }

        val limit = maxResults.coerceIn(1, DEFAULT_MAX_RESULTS)
        val sqlMatches = queryBySqlLike(variants, limit)
        if (sqlMatches.isNotEmpty()) {
            return ContactSearchResult.Matches(sqlMatches)
        }

        val fuzzyMatches = queryByPhoneticScan(variants, limit)
        return ContactSearchResult.Matches(fuzzyMatches)
    }

    /**
     * Places an outgoing call using TelecomManager (with ACTION_CALL fallback),
     * or opens the dialer with ACTION_DIAL if CALL_PHONE permission is not granted.
     */
    @SuppressLint("MissingPermission")
    fun placeCall(phoneNumber: String, contactName: String): CallAttemptResult {
        val dialNumber = ContactQueryMatcher.sanitizeDialNumber(phoneNumber)
        if (dialNumber.isEmpty()) {
            return CallAttemptResult(ok = false, mode = "none", message = "Invalid phone number.")
        }

        val telUri = Uri.fromParts("tel", dialNumber, null)
        val displayTarget = contactName.trim().ifEmpty { dialNumber }

        if (hasCallPhonePermission()) {
            val telecom = appContext.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            if (telecom != null) {
                val placedViaTelecom = runCatching {
                    telecom.placeCall(telUri, Bundle())
                    true
                }.getOrDefault(false)
                if (placedViaTelecom) {
                    return CallAttemptResult(
                        ok = true,
                        mode = "call",
                        message = "Calling $displayTarget ($dialNumber)."
                    )
                }
            }

            val callIntent = Intent(Intent.ACTION_CALL, telUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { appContext.startActivity(callIntent) }.isSuccess) {
                return CallAttemptResult(
                    ok = true,
                    mode = "call",
                    message = "Calling $displayTarget ($dialNumber)."
                )
            }
        }

        val dialIntent = Intent(Intent.ACTION_DIAL, telUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { appContext.startActivity(dialIntent) }.isSuccess) {
            CallAttemptResult(
                ok = true,
                mode = "dial",
                message = "Opened dialer for $displayTarget ($dialNumber) because CALL_PHONE permission is not granted."
            )
        } else {
            CallAttemptResult(
                ok = false,
                mode = "blocked",
                message = "Could not start call or dialer (may be restricted while screen is locked)."
            )
        }
    }

    private fun queryBySqlLike(variants: List<String>, limit: Int): List<ContactMatch> {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE
        )
        val whereParts = variants.joinToString(" OR ") {
            "LOWER(${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME}) LIKE ?"
        }
        val selectionArgs = variants.map { "%$it%" }.toTypedArray()

        val seenNumbers = hashSetOf<String>()
        val results = mutableListOf<Pair<Int, ContactMatch>>()

        appContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            whereParts,
            selectionArgs,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val typeIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.TYPE)

            while (cursor.moveToNext() && results.size < limit * 3) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty()
                val number = cursor.getString(numIdx)?.trim().orEmpty()
                if (name.isEmpty() || number.isEmpty()) continue

                val key = ContactQueryMatcher.normalizePhoneKey(number)
                if (key.isEmpty() || !seenNumbers.add(key)) continue

                val typeLabel = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                    appContext.resources,
                    cursor.getInt(typeIdx),
                    ""
                ).toString()
                val score = ContactQueryMatcher.scoreNameMatch(name, variants)
                results.add(score to ContactMatch(name, number, typeLabel))
            }
        }

        return results
            .sortedByDescending { it.first }
            .take(limit)
            .map { it.second }
    }

    private fun queryByPhoneticScan(variants: List<String>, limit: Int): List<ContactMatch> {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE
        )
        val seenNumbers = hashSetOf<String>()
        val scored = mutableListOf<Pair<Int, ContactMatch>>()

        appContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
            val typeIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.TYPE)

            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx)?.trim().orEmpty()
                val number = cursor.getString(numIdx)?.trim().orEmpty()
                if (name.isEmpty() || number.isEmpty()) continue

                val score = ContactQueryMatcher.scoreNameMatch(name, variants)
                if (score <= 0) continue

                val key = ContactQueryMatcher.normalizePhoneKey(number)
                if (key.isEmpty() || !seenNumbers.add(key)) continue

                val typeLabel = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                    appContext.resources,
                    cursor.getInt(typeIdx),
                    ""
                ).toString()
                scored.add(score to ContactMatch(name, number, typeLabel))
            }
        }

        return scored
            .sortedByDescending { it.first }
            .take(limit)
            .map { it.second }
    }

    companion object {
        private const val DEFAULT_MAX_RESULTS = 5
    }
}
