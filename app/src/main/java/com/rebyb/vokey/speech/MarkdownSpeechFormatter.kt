package com.rebyb.vokey.speech

/**
 * Pure Kotlin converter that strips Markdown syntax into natural plain text
 * so Android Text-to-Speech does not read formatting symbols aloud.
 */
object MarkdownSpeechFormatter {

    private val FENCED_CODE_BLOCK_REGEX = Regex("```[a-zA-Z0-9_-]*\\s*([\\s\\S]*?)```")
    private val INLINE_CODE_REGEX = Regex("`([^`]+)`")
    private val IMAGE_REGEX = Regex("!\\[([^\\]]*)\\]\\([^)]+\\)")
    private val LINK_REGEX = Regex("\\[([^\\]]+)\\]\\([^)]+\\)")
    private val HEADING_REGEX = Regex("(?m)^\\s{0,3}#{1,6}\\s+")
    private val BLOCKQUOTE_REGEX = Regex("(?m)^\\s*>+\\s?")
    private val HORIZONTAL_RULE_REGEX = Regex("(?m)^\\s*([-*_])(?:\\s*\\1){2,}\\s*$")
    private val TABLE_DIVIDER_REGEX = Regex("(?m)^\\s*\\|?(?:\\s*:?-{2,}:?\\s*\\|)+\\s*$")
    private val BULLET_REGEX = Regex("(?m)^\\s*[-*+•]\\s+")
    private val BOLD_ASTERISK_REGEX = Regex("\\*\\*(.+?)\\*\\*")
    private val BOLD_UNDER_REGEX = Regex("(?<!\\w)__(.+?)__(?!\\w)")
    private val ITALIC_ASTERISK_REGEX = Regex("\\*(.+?)\\*")
    private val ITALIC_UNDER_REGEX = Regex("(?<!\\w)_(.+?)_(?!\\w)")
    private val STRIKE_REGEX = Regex("~~(.+?)~~")
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")
    private val MULTI_NEWLINE_REGEX = Regex("\\n{3,}")
    private val WARM_OPENER_REGEX = Regex("^(Haan ji Boss|Haan boss|Bilkul boss|Bilkul|Accha|Achha|Theek hai boss|Theek hai|Sun rahi hoon|Sure boss)\\s+(?=[\\p{L}0-9])", RegexOption.IGNORE_CASE)

    /**
     * Converts [markdown] into clean plain text with gentle conversational pauses
     * for sweeter, human-like TTS delivery.
     */
    fun toConversationalSpeechText(markdown: String, addNaturalPauses: Boolean = true): String {
        val plain = toPlainSpeechText(markdown)
        if (!addNaturalPauses || plain.isBlank()) return plain
        return polishNaturalPauses(plain)
    }

    /**
     * Adds soft breathing pauses at paragraph breaks and natural Hinglish openers.
     */
    fun polishNaturalPauses(plainText: String): String {
        if (plainText.isBlank()) return ""
        var out = plainText
            .replace(Regex("\\n{2,}"), ". ")
            .replace("\n", ", ")
            .replace(Regex(",\\s*,"), ",")
        out = WARM_OPENER_REGEX.replace(out) { match ->
            "${match.groupValues[1]}, "
        }
        return MULTI_SPACE_REGEX.replace(out, " ").trim()
    }

    /**
     * Converts [markdown] into clean plain text suitable for spoken TTS output.
     */
    fun toPlainSpeechText(markdown: String): String {
        if (markdown.isBlank()) return ""

        var text = markdown
            .replace("\r\n", "\n")
            .replace("\r", "\n")

        // Strip code fences while retaining inner readable text
        text = FENCED_CODE_BLOCK_REGEX.replace(text) { match ->
            " ${match.groupValues[1].trim()} "
        }
        text = text.replace("```", " ")
        text = INLINE_CODE_REGEX.replace(text) { it.groupValues[1] }

        // Replace markdown images and links with their readable label
        text = IMAGE_REGEX.replace(text) { it.groupValues[1].ifBlank { "image" } }
        text = LINK_REGEX.replace(text) { it.groupValues[1] }

        // Remove structural markdown markers
        text = TABLE_DIVIDER_REGEX.replace(text, "")
        text = HORIZONTAL_RULE_REGEX.replace(text, "")
        text = HEADING_REGEX.replace(text, "")
        text = BLOCKQUOTE_REGEX.replace(text, "")
        text = BULLET_REGEX.replace(text, "")

        // Convert markdown table rows "| a | b |" -> "a, b"
        text = text.lines().joinToString("\n") { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("|") && trimmed.endsWith("|") && trimmed.length > 2) {
                trimmed.trim('|')
                    .split('|')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString(", ")
            } else {
                line
            }
        }

        // Remove emphasis markers
        text = STRIKE_REGEX.replace(text) { it.groupValues[1] }
        text = BOLD_ASTERISK_REGEX.replace(text) { it.groupValues[1] }
        text = BOLD_UNDER_REGEX.replace(text) { it.groupValues[1] }
        text = ITALIC_ASTERISK_REGEX.replace(text) { it.groupValues[1] }
        text = ITALIC_UNDER_REGEX.replace(text) { it.groupValues[1] }

        // Clean stray unclosed markdown characters & normalize whitespace
        text = text.replace("*", "").replace("`", "")
        text = MULTI_SPACE_REGEX.replace(text, " ")
        text = MULTI_NEWLINE_REGEX.replace(text, "\n\n")
        return text.trim()
    }
}
