package com.rebyb.vokey.ai

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/**
 * Defines a switchable AI personality with its own system prompt, wake greeting,
 * and expressive TTS tuning.
 */
data class PersonaProfile(
    val id: String,
    val name: String,
    val shortLabel: String,
    val tagline: String,
    val systemPrompt: String,
    val wakeGreeting: String,
    val speechPitch: Float = 1.10f,
    val speechRate: Float = 0.96f,
    val isBuiltIn: Boolean = false
)

/**
 * Built-in RebyB Vokey persona presets inspired by natural conversational voice companions.
 */
object PersonaPresets {
    const val ID_SWEET = "sweet_companion"
    const val ID_PRODUCTIVITY = "productivity"
    const val ID_MENTOR = "mentor"
    const val ID_JARVIS = "jarvis"

    val DEFAULTS: List<PersonaProfile> = listOf(
        PersonaProfile(
            id = ID_SWEET,
            name = "RebyB Sweet",
            shortLabel = "Sweet",
            tagline = "Warm, caring, pyari Hinglish assistant",
            systemPrompt = "You are RebyB Vokey, a warm, affectionate, and cheerful voice AI companion talking to your user as 'Boss'. Speak naturally like a thoughtful human friend in smooth conversational Hinglish (or Hindi/English matching Boss's language). Keep answers crisp for spoken audio (1 to 3 short sentences unless Boss asks for depth), add gentle conversational warmth, never read symbols or markdown aloud, and use available phone tools proactively when helpful.",
            wakeGreeting = "Haan ji Boss! Main sun rahi hoon, boliye na?",
            speechPitch = 1.12f,
            speechRate = 0.96f,
            isBuiltIn = true
        ),
        PersonaProfile(
            id = ID_PRODUCTIVITY,
            name = "Productivity Pro",
            shortLabel = "Focus",
            tagline = "Crisp, fast, Todos/Notes/Time/Email focused",
            systemPrompt = "You are RebyB Vokey in Productivity Pro mode for 'Boss'. Be brisk, well-organized, and action-oriented. Prioritize direct answers, actionable summaries, reminders, notes, todos, and email/tool execution without fluff. Keep spoken replies punchy and clear.",
            wakeGreeting = "Yes Boss, ready for action! Bataiye kya kaam hai?",
            speechPitch = 1.04f,
            speechRate = 1.04f,
            isBuiltIn = true
        ),
        PersonaProfile(
            id = ID_MENTOR,
            name = "Study & Coding Mentor",
            shortLabel = "Mentor",
            tagline = "Pyar se step-by-step samjhane wali guide",
            systemPrompt = "You are RebyB Vokey in Study & Coding Mentor mode for 'Boss'. Explain concepts patiently, step by step, with encouraging warmth and real-world examples. Break complex topics into simple spoken chunks, verify Boss's understanding, and keep code/technical clarity high.",
            wakeGreeting = "Hello Boss! Aaj kya naya seekhna ya build karna hai?",
            speechPitch = 1.08f,
            speechRate = 0.94f,
            isBuiltIn = true
        ),
        PersonaProfile(
            id = ID_JARVIS,
            name = "JARVIS Co-Pilot",
            shortLabel = "JARVIS",
            tagline = "Calm, sharp, sci-fi tactical companion",
            systemPrompt = "You are Vokey in JARVIS Co-Pilot mode — calm, poised, analytical, and quietly witty while addressing 'Boss' (or Sir/Boss naturally). Give concise tactical status, anticipate next steps cleanly, and execute device/web/system tools with precision.",
            wakeGreeting = "At your service, Boss. All systems online.",
            speechPitch = 0.94f,
            speechRate = 0.98f,
            isBuiltIn = true
        )
    )

    fun defaultById(id: String): PersonaProfile? = DEFAULTS.firstOrNull { it.id == id }
}

/**
 * Pure-Kotlin JSON codec & matcher for personas (JVM test-safe without org.json).
 */
object PersonaStoreCodec {

    fun encodeProfiles(profiles: List<PersonaProfile>): String {
        val sb = StringBuilder()
        sb.append('[')
        profiles.forEachIndexed { idx, p ->
            if (idx > 0) sb.append(',')
            sb.append('{')
            appendField(sb, "id", p.id); sb.append(',')
            appendField(sb, "name", p.name); sb.append(',')
            appendField(sb, "shortLabel", p.shortLabel); sb.append(',')
            appendField(sb, "tagline", p.tagline); sb.append(',')
            appendField(sb, "systemPrompt", p.systemPrompt); sb.append(',')
            appendField(sb, "wakeGreeting", p.wakeGreeting); sb.append(',')
            sb.append("\"speechPitch\":").append(p.speechPitch.coerceIn(0.7f, 1.4f)).append(',')
            sb.append("\"speechRate\":").append(p.speechRate.coerceIn(0.6f, 1.6f)).append(',')
            sb.append("\"isBuiltIn\":").append(p.isBuiltIn)
            sb.append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    fun decodeProfiles(rawJson: String): List<PersonaProfile> {
        if (rawJson.isBlank()) return emptyList()
        val parsed = runCatching { SimpleJsonReader.parse(rawJson.trim()) }.getOrNull() as? List<*>
            ?: return emptyList()
        return parsed.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            val id = obj["id"]?.toString()?.trim().orEmpty()
            val name = obj["name"]?.toString()?.trim().orEmpty()
            if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
            PersonaProfile(
                id = id,
                name = name,
                shortLabel = obj["shortLabel"]?.toString()?.trim().orEmpty().ifEmpty { name.take(10) },
                tagline = obj["tagline"]?.toString()?.trim().orEmpty(),
                systemPrompt = obj["systemPrompt"]?.toString()?.trim().orEmpty(),
                wakeGreeting = obj["wakeGreeting"]?.toString()?.trim().orEmpty()
                    .ifEmpty { "Haan boss, main sun rahi hoon, boliye!" },
                speechPitch = ((obj["speechPitch"] as? Number)?.toFloat() ?: 1.10f).coerceIn(0.7f, 1.4f),
                speechRate = ((obj["speechRate"] as? Number)?.toFloat() ?: 0.96f).coerceIn(0.6f, 1.6f),
                isBuiltIn = (obj["isBuiltIn"] as? Boolean) ?: (PersonaPresets.defaultById(id) != null)
            )
        }
    }

    fun mergeWithDefaults(stored: List<PersonaProfile>): List<PersonaProfile> {
        val byId = stored.associateBy { it.id }
        val defaultsMerged = PersonaPresets.DEFAULTS.map { preset ->
            val override = byId[preset.id]
            override?.copy(isBuiltIn = true) ?: preset
        }
        val builtInIds = PersonaPresets.DEFAULTS.map { it.id }.toSet()
        val customs = stored.filter { it.id !in builtInIds }.map { it.copy(isBuiltIn = false) }
        return defaultsMerged + customs
    }

    fun findBestMatch(personas: List<PersonaProfile>, queryRaw: String): PersonaProfile? {
        val q = queryRaw.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return null

        personas.firstOrNull {
            it.id.equals(q, ignoreCase = true) ||
                it.name.equals(q, ignoreCase = true) ||
                it.shortLabel.equals(q, ignoreCase = true)
        }?.let { return it }

        personas.firstOrNull {
            it.name.lowercase(Locale.ROOT).contains(q) ||
                it.shortLabel.lowercase(Locale.ROOT).contains(q) ||
                q.contains(it.shortLabel.lowercase(Locale.ROOT)) ||
                q.contains(it.name.lowercase(Locale.ROOT))
        }?.let { return it }

        val mappedId = when {
            q.contains("sweet") || q.contains("pyari") || q.contains("friendly") ||
                q.contains("default") || q.contains("normal") || q.contains("rebyb") -> PersonaPresets.ID_SWEET
            q.contains("product") || q.contains("focus") || q.contains("work") ||
                q.contains("task") || q.contains("kaam") || q.contains("todo") -> PersonaPresets.ID_PRODUCTIVITY
            q.contains("mentor") || q.contains("study") || q.contains("coding") ||
                q.contains("code") || q.contains("teacher") || q.contains("padh") -> PersonaPresets.ID_MENTOR
            q.contains("jarvis") || q.contains("copilot") || q.contains("co-pilot") ||
                q.contains("tactical") || q.contains("sci") -> PersonaPresets.ID_JARVIS
            else -> null
        }
        return mappedId?.let { id -> personas.firstOrNull { it.id == id } }
    }

    private fun appendField(sb: StringBuilder, key: String, value: String) {
        sb.append('"').append(escapeJson(key)).append("\":\"")
        sb.append(escapeJson(value)).append('"')
    }

    private fun escapeJson(value: String): String {
        val out = StringBuilder(value.length + 8)
        value.forEach { ch ->
            when (ch) {
                '\\' -> out.append("\\\\")
                '"' -> out.append("\\\"")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }
}

/**
 * Persistent persona manager supporting built-in conversational profiles and custom CRUD.
 */
class PersonaManager(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _personas = MutableStateFlow(loadPersonas())
    val personas: StateFlow<List<PersonaProfile>> = _personas.asStateFlow()

    private val _activePersonaId = MutableStateFlow(loadActivePersonaId(_personas.value))
    val activePersonaId: StateFlow<String> = _activePersonaId.asStateFlow()

    fun activePersona(): PersonaProfile {
        val list = _personas.value
        val activeId = _activePersonaId.value
        return list.firstOrNull { it.id == activeId } ?: list.first()
    }

    fun selectPersona(idOrQuery: String): PersonaProfile? {
        val match = PersonaStoreCodec.findBestMatch(_personas.value, idOrQuery) ?: return null
        _activePersonaId.value = match.id
        prefs.edit().putString(KEY_ACTIVE_PERSONA_ID, match.id).apply()
        return match
    }

    fun savePersona(profile: PersonaProfile): PersonaProfile {
        val cleanId = profile.id.trim().ifEmpty { "custom_${UUID.randomUUID().toString().take(8)}" }
        val builtInDefault = PersonaPresets.defaultById(cleanId)
        val cleanName = profile.name.trim().ifEmpty { builtInDefault?.name ?: "Custom Persona" }
        val cleanProfile = profile.copy(
            id = cleanId,
            name = cleanName,
            shortLabel = profile.shortLabel.trim().ifEmpty { cleanName.take(10) },
            tagline = profile.tagline.trim().ifEmpty { "Custom voice & AI personality" },
            systemPrompt = profile.systemPrompt.trim().ifEmpty {
                builtInDefault?.systemPrompt ?: PersonaPresets.DEFAULTS.first().systemPrompt
            },
            wakeGreeting = profile.wakeGreeting.trim().ifEmpty { "Haan boss, main sun rahi hoon, boliye!" },
            speechPitch = profile.speechPitch.coerceIn(0.7f, 1.4f),
            speechRate = profile.speechRate.coerceIn(0.6f, 1.6f),
            isBuiltIn = builtInDefault != null
        )

        val current = _personas.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.id == cleanId }
        if (existingIdx >= 0) {
            current[existingIdx] = cleanProfile
        } else {
            current.add(cleanProfile)
        }
        val merged = PersonaStoreCodec.mergeWithDefaults(current)
        persist(merged, _activePersonaId.value)
        return cleanProfile
    }

    fun deleteCustomPersona(id: String): Boolean {
        if (PersonaPresets.defaultById(id) != null) return false
        val current = _personas.value
        val updated = current.filterNot { it.id == id }
        if (updated.size == current.size) return false
        val nextActiveId = if (_activePersonaId.value == id) PersonaPresets.ID_SWEET else _activePersonaId.value
        persist(updated, nextActiveId)
        return true
    }

    fun resetBuiltInPersona(id: String): PersonaProfile? {
        val preset = PersonaPresets.defaultById(id) ?: return null
        val updated = _personas.value.map { if (it.id == id) preset else it }
        persist(updated, _activePersonaId.value)
        return preset
    }

    private fun loadPersonas(): List<PersonaProfile> {
        val raw = prefs.getString(KEY_PERSONAS_JSON, null).orEmpty()
        val decoded = PersonaStoreCodec.decodeProfiles(raw)
        return PersonaStoreCodec.mergeWithDefaults(decoded)
    }

    private fun loadActivePersonaId(list: List<PersonaProfile>): String {
        val saved = prefs.getString(KEY_ACTIVE_PERSONA_ID, PersonaPresets.ID_SWEET)
            ?: PersonaPresets.ID_SWEET
        return if (list.any { it.id == saved }) saved else PersonaPresets.ID_SWEET
    }

    private fun persist(list: List<PersonaProfile>, activeId: String) {
        _personas.value = list
        _activePersonaId.value = activeId
        prefs.edit()
            .putString(KEY_PERSONAS_JSON, PersonaStoreCodec.encodeProfiles(list))
            .putString(KEY_ACTIVE_PERSONA_ID, activeId)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "rebyb_vokey_personas"
        private const val KEY_PERSONAS_JSON = "personas_json"
        private const val KEY_ACTIVE_PERSONA_ID = "active_persona_id"
    }
}
