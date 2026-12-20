package com.rebyb.vokey.speech

import com.rebyb.vokey.ui.AssistantLanguage
import com.rebyb.vokey.ui.AssistantSettings
import com.rebyb.vokey.ui.VoicePreference
import java.util.Locale

/**
 * Pure-Kotlin, zero-network offline Hinglish / Romanized Hindi + common English loanword
 * to Devanagari transliterator for clearer & sweeter Hindi TTS pronunciation.
 */
object HinglishToDevanagariTransliterator {

    private val URL_OR_EMAIL_REGEX = Regex("(https?://\\S+|www\\.\\S+|\\S+@\\S+\\.\\S+)", RegexOption.IGNORE_CASE)
    private val WORD_REGEX = Regex("[A-Za-z]+(?:'[A-Za-z]+)?")
    private val KOKORO_HINDI_SPEAKER_IDS = setOf(31, 32, 33)

    private val EXACT_LEXICON: Map<String, String> = mapOf(
        // Core conversational Hindi / Hinglish words
        "han" to "हां",
        "haan" to "हां",
        "haanji" to "हांजी",
        "ji" to "जी",
        "main" to "मैं",
        "mein" to "में",
        "hum" to "हम",
        "ham" to "हम",
        "aap" to "आप",
        "aapka" to "आपका",
        "aapki" to "आपकी",
        "aapke" to "आपके",
        "aapko" to "आपको",
        "tum" to "तुम",
        "tumhara" to "तुम्हारा",
        "tumhari" to "तुम्हारी",
        "mera" to "मेरा",
        "meri" to "मेरी",
        "mere" to "मेरे",
        "mujhe" to "मुझे",
        "mujhse" to "मुझसे",
        "sun" to "सुन",
        "suno" to "सुनो",
        "suniye" to "सुनिये",
        "rahi" to "रही",
        "raha" to "रहा",
        "rahe" to "रहे",
        "rahegi" to "रहेगी",
        "rahega" to "रहेगा",
        "hun" to "हूं",
        "hoon" to "हूं",
        "hu" to "हूं",
        "hai" to "है",
        "hain" to "हैं",
        "ho" to "हो",
        "hoga" to "होगा",
        "hogi" to "होगी",
        "honge" to "होंगे",
        "hone" to "होने",
        "bol" to "बोल",
        "bolo" to "बोलो",
        "boliye" to "बोलिये",
        "boliyega" to "बोलियेगा",
        "bolna" to "बोलना",
        "bolne" to "बोलने",
        "bolti" to "बोलती",
        "na" to "न",
        "naa" to "ना",
        "nahi" to "नहीं",
        "nahin" to "नहीं",
        "mat" to "मत",
        "kya" to "क्या",
        "kyun" to "क्यों",
        "kyon" to "क्यों",
        "kyunki" to "क्योंकि",
        "kaise" to "कैसे",
        "kaisa" to "कैसा",
        "kaisi" to "कैसी",
        "kab" to "कब",
        "kahan" to "कहां",
        "kaun" to "कौन",
        "kis" to "किस",
        "kisko" to "किसको",
        "kisi" to "किसी",
        "kuch" to "कुछ",
        "kuchh" to "कुछ",
        "sab" to "सब",
        "sabhi" to "सभी",
        "aur" to "और",
        "ya" to "या",
        "par" to "पर",
        "lekin" to "लेकिन",
        "magar" to "मगर",
        "bhi" to "भी",
        "to" to "तो",
        "toh" to "तो",
        "se" to "से",
        "ko" to "को",
        "ka" to "का",
        "ki" to "की",
        "ke" to "के",
        "ne" to "ने",
        "yeh" to "यह",
        "ye" to "ये",
        "woh" to "वह",
        "wo" to "वो",
        "tha" to "था",
        "thi" to "थी",
        "the" to "थे",
        "kar" to "कर",
        "karo" to "करो",
        "karen" to "करें",
        "karein" to "करें",
        "kijiye" to "कीजिये",
        "karna" to "करना",
        "karne" to "करने",
        "karti" to "करती",
        "karta" to "करता",
        "karte" to "करते",
        "kiya" to "किया",
        "gaya" to "गया",
        "gayi" to "गयी",
        "gai" to "गयी",
        "gaye" to "गये",
        "aa" to "आ",
        "aaya" to "आया",
        "aayi" to "आयी",
        "aaye" to "आये",
        "aao" to "आओ",
        "ja" to "जा",
        "jao" to "जाओ",
        "jaane" to "जाने",
        "aaj" to "आज",
        "kal" to "कल",
        "ab" to "अब",
        "abhi" to "अभी",
        "phir" to "फिर",
        "fir" to "फिर",
        "pehle" to "पहले",
        "baad" to "बाद",
        "saath" to "साथ",
        "liye" to "लिये",
        "bina" to "बिना",
        "sirf" to "सिर्फ",
        "bahut" to "बहुत",
        "zyada" to "ज़्यादा",
        "jyada" to "ज़्यादा",
        "kam" to "कम",
        "kaam" to "काम",
        "naam" to "नाम",
        "waqt" to "वक़्त",
        "samay" to "समय",
        "din" to "दिन",
        "raat" to "रात",
        "subah" to "सुबह",
        "shaam" to "शाम",
        "ghar" to "घर",
        "baat" to "बात",
        "madad" to "मदद",
        "samajh" to "समझ",
        "samjhao" to "समझाओ",
        "batao" to "बताओ",
        "bataiye" to "बताइये",
        "batayein" to "बताएं",
        "dekho" to "देखो",
        "dekhiye" to "देखिये",
        "theek" to "ठीक",
        "thik" to "ठीक",
        "accha" to "अच्छा",
        "achha" to "अच्छा",
        "achhi" to "अच्छी",
        "acchi" to "अच्छी",
        "bilkul" to "बिलकुल",
        "zaroor" to "ज़रूर",
        "zaroori" to "ज़रूरी",
        "jaroor" to "ज़रूर",
        "zaroorat" to "ज़रूरत",
        "shayad" to "शायद",
        "namaste" to "नमस्ते",
        "shukriya" to "शुक्रिया",
        "dhanyawad" to "धन्यवाद",
        "maaf" to "माफ़",
        "band" to "बंद",
        "chalu" to "चालू",
        "bhej" to "भेज",
        "bhejo" to "भेजो",
        "bheja" to "भेजा",
        "bhejti" to "भेजती",
        "padh" to "पढ़",
        "padho" to "पढ़ो",
        "likh" to "लिख",
        "likho" to "लिखो",
        "uthao" to "उठाओ",
        "kaat" to "काट",
        "lagao" to "लगाओ",
        "chhodo" to "छोड़ो",
        "chalo" to "चलो",
        "ruko" to "रुको",
        "yaad" to "याद",
        "bhool" to "भूल",
        "mila" to "मिला",
        "mili" to "मिली",
        "mile" to "मिले",
        "mil" to "मिल",
        "rakho" to "रखो",
        "diya" to "दिया",
        "liya" to "लिया",
        "dena" to "देना",
        "lena" to "लेना",
        "do" to "दो",
        "lo" to "लो",
        "dein" to "दें",
        "lein" to "लें",
        "sakta" to "सकता",
        "sakti" to "सकती",
        "sakte" to "सकते",
        "chahiye" to "चाहिये",
        "pasand" to "पसंद",
        "pyaar" to "प्यार",
        "pyar" to "प्यार",
        "pyari" to "प्यारी",
        "dost" to "दोस्त",
        "bhaiya" to "भैया",
        "bhai" to "भाई",
        "yaar" to "यार",
        "mummy" to "मम्मी",
        "papa" to "पापा",
        "didi" to "दीदी",
        "rahul" to "राहुल",
        "suraj" to "सूरज",
        "khana" to "खाना",
        "pani" to "पानी",
        "paani" to "पानी",
        "chai" to "चाय",
        "shanti" to "शांति",
        "isliye" to "इसलिये",
        "kyuki" to "क्योंकि",
        "jaldi" to "जल्दी",
        "naya" to "नया",
        "nayi" to "नयी",
        "sahi" to "सही",
        "galat" to "गलत",
        "yahan" to "यहां",
        "wahan" to "वहां",
        "sabse" to "सबसे",
        "uska" to "उसका",
        "uski" to "उसकी",
        "unke" to "उनके",
        "iske" to "इसके",
        "jab" to "जब",
        "tab" to "तब",
        "agar" to "अगर",
        "phirse" to "फिर से",
        "kalak" to "कलक",

        // Phonetic English loanwords common in assistant speech
        "boss" to "बॉस",
        "sir" to "सर",
        "hello" to "हेलो",
        "hey" to "हे",
        "ok" to "ओके",
        "okay" to "ओके",
        "yes" to "येस",
        "no" to "नो",
        "please" to "प्लीज़",
        "sorry" to "सॉरी",
        "thank" to "थैंक",
        "thanks" to "थैंक्स",
        "welcome" to "वेलकम",
        "ready" to "रेडी",
        "active" to "एक्टिव",
        "sleep" to "स्लीप",
        "standby" to "स्टैंडबाय",
        "mode" to "मोड",
        "assistant" to "असिस्टेंट",
        "vokey" to "वोकी",
        "rebyb" to "रेबीब",
        "max" to "मैक्स",
        "jarvis" to "जार्विस",
        "mentor" to "मेंटर",
        "productivity" to "प्रोडक्टिविटी",
        "sweet" to "स्वीट",
        "focus" to "फोकस",
        "bluetooth" to "ब्लूटूथ",
        "headset" to "हेडसेट",
        "wifi" to "वाईफाई",
        "internet" to "इंटरनेट",
        "online" to "ऑनलाइन",
        "offline" to "ऑफलाइन",
        "battery" to "बैटरी",
        "charging" to "चार्जिंग",
        "time" to "टाइम",
        "date" to "डेट",
        "today" to "टुडे",
        "weather" to "वेदर",
        "temperature" to "टेम्परेचर",
        "location" to "लोकेशन",
        "phone" to "फोन",
        "call" to "कॉल",
        "calling" to "कॉलिंग",
        "reject" to "रिजेक्ट",
        "answer" to "आंसर",
        "incoming" to "इनकमिंग",
        "unknown" to "अननोन",
        "caller" to "कॉलर",
        "number" to "नंबर",
        "contact" to "कॉन्टैक्ट",
        "contacts" to "कॉन्टैक्ट्स",
        "message" to "मैसेज",
        "messages" to "मैसेजेस",
        "sms" to "एसएमएस",
        "email" to "ईमेल",
        "emails" to "ईमेल्स",
        "mail" to "मेल",
        "notification" to "नोटिफिकेशन",
        "notifications" to "नोटिफिकेशन्स",
        "note" to "नोट",
        "notes" to "नोट्स",
        "todo" to "टू-डू",
        "todos" to "टू-डूज़",
        "task" to "टास्क",
        "tasks" to "टास्क्स",
        "list" to "लिस्ट",
        "alarm" to "अलार्म",
        "timer" to "टाइमर",
        "flashlight" to "फ्लैशलाइट",
        "torch" to "टॉर्च",
        "camera" to "कैमरा",
        "photo" to "फोटो",
        "selfie" to "सेल्फी",
        "audio" to "ऑडियो",
        "mic" to "माइक",
        "microphone" to "माइक्रोफोन",
        "speaker" to "स्पीकर",
        "volume" to "वॉल्यूम",
        "screen" to "स्क्रीन",
        "settings" to "सेटिंग्स",
        "setting" to "सेटिंग",
        "permission" to "परमिशन",
        "permissions" to "परमिशन्स",
        "error" to "एरर",
        "fail" to "फेल",
        "failed" to "फेल्ड",
        "success" to "सक्सेस",
        "successful" to "सक्सेसफुल",
        "connected" to "कनेक्टेड",
        "disconnected" to "डिस्कनेक्टेड",
        "connect" to "कनेक्ट",
        "start" to "स्टार्ट",
        "started" to "स्टार्टेड",
        "stop" to "स्टॉप",
        "stopped" to "स्टॉप्ड",
        "open" to "ओपन",
        "close" to "क्लोज़",
        "check" to "चेक",
        "search" to "सर्च",
        "save" to "सेव",
        "saved" to "सेव्ड",
        "delete" to "डिलीट",
        "deleted" to "डिलीटेड",
        "update" to "अपडेट",
        "updated" to "अपडेटेड",
        "create" to "क्रिएट",
        "created" to "क्रिएटेड",
        "send" to "सेंड",
        "sent" to "सेंट",
        "read" to "रीड",
        "play" to "प्ले",
        "pause" to "पॉज़",
        "music" to "म्यूज़िक",
        "song" to "सॉन्ग",
        "video" to "वीडियो",
        "app" to "ऐप",
        "apps" to "ऐप्स",
        "system" to "सिस्टम",
        "service" to "सर्विस",
        "server" to "सर्वर",
        "network" to "नेटवर्क",
        "timeout" to "टाइमआउट",
        "download" to "डाउनलोड",
        "model" to "मॉडल",
        "voice" to "वॉइस",
        "ai" to "एआई",
        "tts" to "टीटीएस",
        "whatsapp" to "व्हाट्सऐप",
        "youtube" to "यूट्यूब",
        "google" to "गूगल",
        "android" to "एंड्रॉयड",
        "plan" to "प्लान",
        "code" to "कोड",
        "coding" to "कोडिंग",
        "study" to "स्टडी",
        "good" to "गुड",
        "morning" to "मॉर्निंग",
        "night" to "नाइट",
        "evening" to "ईवनिंग",
        "afternoon" to "आफ्टरनून",
        "bye" to "बाय",
        "goodbye" to "गुडबाय",
        "wait" to "वेट",
        "second" to "सेकंड",
        "seconds" to "सेकंड्स",
        "minute" to "मिनट",
        "minutes" to "मिनट्स",
        "hour" to "घंटा",
        "hours" to "घंटे",
        "percent" to "परसेंट",
        "on" to "ऑन",
        "off" to "ऑफ",
        "enable" to "इनेबल",
        "enabled" to "इनेबल्ड",
        "disable" to "डिसेबल",
        "disabled" to "डिसेबल्ड",
        "available" to "अवेलेबल",
        "unavailable" to "अनअवेलेबल",
        "missing" to "मिसिंग",
        "granted" to "ग्रांटेड",
        "not" to "नॉट",
        "is" to "इज़",
        "in" to "इन",
        "for" to "फॉर",
        "and" to "एंड",
        "the" to "द",
        "your" to "योर",
        "you" to "यू",
        "all" to "ऑल",
        "action" to "एक्शन",
        "switch" to "स्विच",
        "persona" to "पर्सोना",
        "help" to "हेल्प",
        "done" to "डन",
        "clear" to "क्लियर"
    )

    private val CONSONANT_DIGRAPHS: List<Pair<String, String>> = listOf(
        "ksh" to "क्ष",
        "shh" to "श",
        "chh" to "छ",
        "kh" to "ख",
        "gh" to "घ",
        "ch" to "च",
        "jh" to "झ",
        "th" to "थ",
        "dh" to "ध",
        "ph" to "फ",
        "bh" to "भ",
        "sh" to "श",
        "gy" to "ज्ञ"
    )

    private val SINGLE_CONSONANTS: Map<Char, String> = mapOf(
        'k' to "क",
        'g' to "ग",
        'j' to "ज",
        'z' to "ज़",
        't' to "त",
        'd' to "द",
        'n' to "न",
        'p' to "प",
        'f' to "फ",
        'b' to "ब",
        'm' to "म",
        'y' to "य",
        'r' to "र",
        'l' to "ल",
        'v' to "व",
        'w' to "व",
        's' to "स",
        'h' to "ह",
        'q' to "क़"
    )

    private data class VowelToken(
        val roman: String,
        val standalone: String,
        val matra: String,
        val isNasalized: Boolean = false
    )

    private val VOWELS: List<VowelToken> = listOf(
        VowelToken("aan", "आं", "ां", isNasalized = true),
        VowelToken("oon", "ऊं", "ूं", isNasalized = true),
        VowelToken("ein", "एं", "ें", isNasalized = true),
        VowelToken("ain", "ऐं", "ैं", isNasalized = true),
        VowelToken("aa", "आ", "ा"),
        VowelToken("ai", "ऐ", "ै"),
        VowelToken("ae", "ऐ", "ै"),
        VowelToken("au", "औ", "ौ"),
        VowelToken("ao", "औ", "ौ"),
        VowelToken("ou", "औ", "ौ"),
        VowelToken("ee", "ई", "ी"),
        VowelToken("ii", "ई", "ी"),
        VowelToken("ea", "ई", "ी"),
        VowelToken("oo", "ऊ", "ू"),
        VowelToken("uu", "ऊ", "ू"),
        VowelToken("a", "अ", ""),
        VowelToken("e", "ए", "े"),
        VowelToken("i", "इ", "ि"),
        VowelToken("o", "ओ", "ो"),
        VowelToken("u", "उ", "ु")
    )

    private val ANUSVARA_FOLLOWERS = setOf('k', 'g', 'c', 'j', 't', 'd', 'p', 'b', 's', 'h')

    /**
     * Returns true when active TTS voice & language settings benefit from
     * converting Romanized Hinglish to Devanagari before synthesis.
     */
    fun shouldTransliterateForTts(settings: AssistantSettings): Boolean {
        if (!settings.autoTransliterateHinglishForTts) return false
        if (settings.language == AssistantLanguage.ENGLISH) return false

        if (settings.voicePreference == VoicePreference.OFFLINE_NEURAL &&
            settings.sherpaModelId == SherpaTtsCatalog.MODEL_KOKORO_INT8 &&
            settings.sherpaSpeakerId !in KOKORO_HINDI_SPEAKER_IDS
        ) {
            // Preserve raw English words when speaking through an English Kokoro speaker
            return false
        }
        return true
    }

    /**
     * Converts Hinglish / Romanized Hindi words inside [input] to Devanagari script offline,
     * preserving URLs, emails, punctuation, digits, and existing Devanagari text.
     */
    fun transliterate(input: String): String {
        if (input.isBlank()) return input

        // Temporarily shield URLs & emails so they are not mangled
        val placeholders = mutableListOf<String>()
        val protectedText = URL_OR_EMAIL_REGEX.replace(input) { match ->
            val tokenIdx = placeholders.size
            placeholders.add(match.value)
            "\uE000$tokenIdx\uE001"
        }

        val matches = WORD_REGEX.findAll(protectedText).toList()
        if (matches.isEmpty()) {
            return restorePlaceholders(protectedText, placeholders)
        }

        val out = StringBuilder(protectedText.length + 16)
        var cursor = 0

        matches.forEachIndexed { idx, match ->
            out.append(protectedText, cursor, match.range.first)
            val word = match.value
            val prevWordLower = if (idx > 0) matches[idx - 1].value.lowercase(Locale.ROOT) else ""
            val nextWordLower = if (idx + 1 < matches.size) matches[idx + 1].value.lowercase(Locale.ROOT) else ""
            out.append(transliterateWord(word, isSentenceStart = (idx == 0), prevWordLower, nextWordLower))
            cursor = match.range.last + 1
        }
        out.append(protectedText, cursor, protectedText.length)
        return restorePlaceholders(out.toString(), placeholders)
    }

    /**
     * Transliterates a single Roman token using the exact lexicon first,
     * then falls back to the offline rule-based Devanagari syllable parser.
     */
    fun transliterateWord(
        rawWord: String,
        isSentenceStart: Boolean = false,
        prevWordLower: String = "",
        nextWordLower: String = ""
    ): String {
        val clean = rawWord.trim()
        if (clean.isEmpty()) return clean
        val lower = clean.lowercase(Locale.ROOT).replace("'", "")

        if (lower == "hi") {
            return if (isSentenceStart ||
                nextWordLower in setOf("boss", "friend", "dost", "rebyb", "vokey", "max", "sir", "bhaiya")
            ) {
                "हाय"
            } else {
                "ही"
            }
        }

        EXACT_LEXICON[lower]?.let { return it }

        // Keep short uppercase acronyms (AI, OTP, CPU, PIN) pronounceable or exact
        if (clean.length in 2..4 && clean.all { it.isUpperCase() } && prevWordLower != "") {
            // Fall through to exact or rule parser unless handled cleanly
        }

        return transliteratePhoneticFallback(lower)
    }

    private fun restorePlaceholders(text: String, placeholders: List<String>): String {
        if (placeholders.isEmpty()) return text
        var restored = text
        placeholders.forEachIndexed { idx, value ->
            restored = restored.replace("\uE000$idx\uE001", value)
        }
        return restored
    }

    private fun transliteratePhoneticFallback(word: String): String {
        val sb = StringBuilder(word.length * 2)
        var i = 0
        var prevWasConsonant = false

        while (i < word.length) {
            val sub = word.substring(i)

            // 1. Try vowel tokens first
            val vowel = VOWELS.firstOrNull { v ->
                if (!sub.startsWith(v.roman)) return@firstOrNull false
                // Avoid eating 'aan' if followed immediately by vowel (e.g. "raani" -> raa + ni, not raan + i)
                if (v.isNasalized && sub.length > v.roman.length && isVowelChar(sub[v.roman.length])) {
                    return@firstOrNull false
                }
                true
            }
            if (vowel != null) {
                if (prevWasConsonant) {
                    val isWordFinalShortA = (vowel.roman == "a" && i + 1 == word.length)
                    val isWordFinalShortI = (vowel.roman == "i" && i + 1 == word.length)
                    val matra = when {
                        isWordFinalShortA -> "ा"
                        isWordFinalShortI -> "ी"
                        else -> vowel.matra
                    }
                    sb.append(matra)
                } else {
                    sb.append(vowel.standalone)
                }
                i += vowel.roman.length
                prevWasConsonant = false
                continue
            }

            // 2. Nasal n/m after a vowel and before a stop/fricative -> anusvara
            val cur = word[i]
            if (!prevWasConsonant && (cur == 'n' || cur == 'm') && i + 1 < word.length && word[i + 1] in ANUSVARA_FOLLOWERS && i > 0) {
                // Only use anusvara when previous character wasn't consonant (already followed vowel) and next is not identical double consonant
                if (!(cur == 'n' && word[i + 1] == 'n') && !(cur == 'm' && word[i + 1] == 'm')) {
                    sb.append('ं')
                    i++
                    prevWasConsonant = false
                    continue
                }
            }

            // 3. Consonant digraphs
            val digraph = CONSONANT_DIGRAPHS.firstOrNull { sub.startsWith(it.first) }
            if (digraph != null) {
                if (prevWasConsonant) {
                    sb.append('्')
                }
                sb.append(digraph.second)
                i += digraph.first.length
                prevWasConsonant = true
                continue
            }

            // 4. Special single letters c / x
            if (cur == 'c') {
                if (prevWasConsonant) sb.append('्')
                val next = word.getOrNull(i + 1)
                sb.append(if (next == 'e' || next == 'i' || next == 'y') "स" else "क")
                i++
                prevWasConsonant = true
                continue
            }
            if (cur == 'x') {
                if (prevWasConsonant) sb.append('्')
                sb.append("क्स")
                i++
                prevWasConsonant = true
                continue
            }

            // 5. Single consonant
            val single = SINGLE_CONSONANTS[cur]
            if (single != null) {
                // Collapse silent trailing duplicate consonant (except natural Hindi endings handled cleanly)
                if (prevWasConsonant) {
                    sb.append('्')
                }
                sb.append(single)
                i++
                prevWasConsonant = true
                continue
            }

            // Unknown character fallback
            sb.append(cur)
            i++
            prevWasConsonant = false
        }

        return sb.toString()
    }

    private fun isVowelChar(ch: Char): Boolean {
        return ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u'
    }
}
