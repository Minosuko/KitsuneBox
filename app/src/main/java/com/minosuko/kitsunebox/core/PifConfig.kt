package com.minosuko.kitsunebox.core

import com.minosuko.kitsunebox.i18n.tr
import org.json.JSONObject

/** On-disk format of a Play Integrity Fix configuration file. */
enum class PifFormat { PROP, JSON }

/** One `key=value` (or `"key": "value"`) line of a PIF configuration. */
data class PifEntry(
    val key: String,
    val value: String,
    /** Trailing `#` comment, kept when the file is rewritten. */
    val comment: String? = null,
)

/**
 * A parsed Play Integrity Fix configuration. [raw] is the original text; edits go through
 * [PifConfigEditor] so comments and key order survive a round trip.
 */
data class PifConfig(
    val path: String,
    val format: PifFormat,
    val raw: String,
    val entries: List<PifEntry>,
) {
    private val values: Map<String, String> =
        entries.associate { it.key to it.value }

    fun value(key: String): String? = values[key]?.takeIf { it.isNotBlank() }

    /**
     * A `spoof*` switch. PIF accepts `1/0`, `true/false` and quoted forms; a missing key reads as
     * null so the UI can distinguish "not configured" from "explicitly off".
     */
    fun toggle(key: String): Boolean? = values[key]?.let { PifConfigEditor.parseToggle(it) }

    fun has(key: String): Boolean = values.containsKey(key)

    val securityPatch: String? get() = value(PifConfigEditor.SecurityPatchKey)?.takeIf(PifConfigEditor::isValidDate)

    val securityPatchEnabled: Boolean get() = value(PifConfigEditor.SecurityPatchKey) != null
}

/** Parses, validates and rewrites `pif.prop` / `pif.json` without losing comments or key order. */
object PifConfigEditor {

    const val SecurityPatchKey = "SECURITY_PATCH"

    /** Boolean switches PIF understands (the forks use slightly different names). */
    val toggles: List<String> = listOf(
        "spoofBuild",
        "spoofProps",
        "spoofProvider",
        "spoofSignature",
        "spoofVendingBuild",
        "spoofVendingFinger",
        "spoofVendingSdk",
        "spoofPatch",
        "spoofPixel",
        "spoofPhotos",
        "spoofApps",
    )

    /** Build fields a fingerprint can be assembled from, in the order PIF documents them. */
    val buildFields: List<String> = listOf(
        "MANUFACTURER",
        "MODEL",
        "FINGERPRINT",
        "BRAND",
        "PRODUCT",
        "DEVICE",
        "RELEASE",
        "ID",
        "INCREMENTAL",
        "TYPE",
        "TAGS",
        SecurityPatchKey,
        "DEVICE_INITIAL_SDK_INT",
    )

    private val datePattern = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val buildDatePattern = Regex("""\.(\d{2})(\d{2})(\d{2})(?:\.|$)""")

    /**
     * Derives a Google-style security patch level (`YYYY-MM-05`) from the build id embedded in a
     * fingerprint, for example `google/panther/panther:17/CP4A.261205.008.B2/…` -> `2026-12-05`.
     * Used as the automatic date when the prop itself does not set SECURITY_PATCH.
     */
    fun securityPatchFromFingerprint(fingerprint: String): String? {
        val buildId = fingerprint.trim().split('/').getOrNull(3)?.substringBefore(':') ?: return null
        val match = buildDatePattern.find(buildId) ?: return null
        val year = match.groupValues[1].toIntOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        if (month !in 1..12) return null
        return String.format(java.util.Locale.US, "%04d-%02d-05", 2000 + year, month)
    }

    /** `YYYY-MM-DD`, and a real calendar date (rejects 2026-02-31). */
    fun isValidDate(value: String): Boolean {
        val text = value.trim()
        if (!datePattern.matches(text)) return false
        return runCatching {
            val (year, month, day) = text.split('-').map(String::toInt)
            val calendar = java.util.GregorianCalendar(year, month - 1, day)
            calendar.isLenient = false
            calendar.time
            true
        }.getOrDefault(false)
    }

    /** `1/0`, `true/false`, `yes/no`, `on/off` (quoted or bare) -> Boolean; null when unparseable. */
    fun parseToggle(value: String): Boolean? = when (value.trim().lowercase().trim('"')) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> null
    }

    fun parse(path: String, text: String, format: PifFormat): PifConfig =
        PifConfig(path = path, format = format, raw = text, entries = parseEntries(text, format))

    private fun parseEntries(text: String, format: PifFormat): List<PifEntry> =
        if (format == PifFormat.JSON) parseJsonEntries(text) else parsePropEntries(text)

    private fun parsePropEntries(text: String): List<PifEntry> {
        val entries = mutableListOf<PifEntry>()
        text.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) return@forEach
            val eq = trimmed.indexOf('=')
            if (eq <= 0) return@forEach
            val key = trimmed.substring(0, eq).trim()
            val rest = trimmed.substring(eq + 1)
            // Split an inline comment, but keep a '#' inside a quoted value intact.
            val commentAt = inlineCommentIndex(rest)
            val value = (if (commentAt >= 0) rest.substring(0, commentAt) else rest).trim()
            val comment = if (commentAt >= 0) rest.substring(commentAt).trim() else null
            if (entries.none { it.key == key }) entries += PifEntry(key, value, comment)
        }
        return entries
    }

    private fun parseJsonEntries(text: String): List<PifEntry> {
        val stripped = stripJsonComments(text)
        val objectValue = runCatching { org.json.JSONObject(stripped) }.getOrNull() ?: return emptyList()
        val entries = mutableListOf<PifEntry>()
        objectValue.keys().forEach { key ->
            val value = objectValue.opt(key)
            val text = when (value) {
                null, org.json.JSONObject.NULL -> ""
                is String -> value
                else -> value.toString()
            }
            entries += PifEntry(key, text)
        }
        return entries
    }

    private fun inlineCommentIndex(text: String): Int {
        // Matches PIF's own prop parser, which truncates a value at the first '#' with no
        // quote awareness: `MODEL=Pixel 7 # note` reads as "Pixel 7" on the device as well.
        return text.indexOf('#')
    }

    /** Removes `//` and `/* */` comments outside strings so a commented JSON file still parses. */
    private fun stripJsonComments(text: String): String {
        val out = StringBuilder(text.length)
        var index = 0
        var inString = false
        var escaped = false
        while (index < text.length) {
            val char = text[index]
            when {
                inString -> {
                    out.append(char)
                    when {
                        escaped -> escaped = false
                        char == '\\' -> escaped = true
                        char == '"' -> inString = false
                    }
                    index++
                }
                char == '"' -> {
                    inString = true
                    out.append(char)
                    index++
                }
                char == '/' && index + 1 < text.length && text[index + 1] == '/' -> {
                    while (index < text.length && text[index] != '\n') index++
                }
                char == '/' && index + 1 < text.length && text[index + 1] == '*' -> {
                    index += 2
                    while (index + 1 < text.length && !(text[index] == '*' && text[index + 1] == '/')) index++
                    index += 2
                }
                else -> {
                    out.append(char)
                    index++
                }
            }
        }
        return out.toString()
    }

    /**
     * Sets [key] to [value], replacing the existing assignment in place. A missing key is appended
     * (PROP) or inserted before the closing brace (JSON), so comments and ordering survive.
     */
    fun setValue(raw: String, format: PifFormat, key: String, value: String): String =
        if (format == PifFormat.JSON) setJsonValue(raw, key, value) else setPropValue(raw, key, value)

    private fun setPropValue(raw: String, key: String, value: String): String {
        val lines = raw.split('\n').toMutableList()
        var replaced = false
        for (index in lines.indices) {
            val line = lines[index]
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";")) continue
            val eq = trimmed.indexOf('=')
            if (eq <= 0) continue
            if (trimmed.substring(0, eq).trim() != key) continue
            val indent = line.takeWhile { it == ' ' || it == '\t' }
            val after = trimmed.substring(eq + 1)
            val commentAt = inlineCommentIndex(after)
            val comment = if (commentAt >= 0) after.substring(commentAt).trim() else null
            lines[index] = buildString {
                append(indent).append(key).append('=').append(value)
                if (comment != null) append(' ').append(comment)
            }
            replaced = true
            break
        }
        if (!replaced) {
            val text = lines.joinToString("\n")
            val needsNewline = text.isNotEmpty() && !text.endsWith("\n")
            return text + (if (needsNewline) "\n" else "") + "$key=$value\n"
        }
        return lines.joinToString("\n")
    }

    private fun setJsonValue(raw: String, key: String, value: String): String {
        val serialized = jsonValueFor(key, value)
        val escaped = Regex.escape(key)
        val pattern = Regex(
            """("$escaped"\s*:\s*)("(?:[^"\\]|\\.)*"|true|false|null|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""",
        )
        val existing = pattern.find(raw)
        if (existing != null) {
            val replaced = raw.substring(0, existing.range.first) +
                existing.groupValues[1] + serialized +
                raw.substring(existing.range.last + 1)
            if (isValidJsonWithComments(replaced)) return replaced
        } else {
            val inserted = insertJsonMember(raw, key, serialized)
            if (inserted != null && isValidJsonWithComments(inserted)) return inserted
        }
        // Safe fallback: rewrite through a real JSON parser when the textual edit cannot
        // produce a valid document (comments are dropped only in this fallback).
        val json = runCatching { JSONObject(stripJsonComments(raw)) }.getOrNull() ?: JSONObject()
        if (key in toggles) {
            val toggle = parseToggle(value)
            if (toggle != null) json.put(key, toggle) else json.put(key, value)
        } else {
            json.put(key, value)
        }
        return json.toString(2) + "\n"
    }

    /** JSON representation for a property: spoof switches become real booleans, others strings. */
    private fun jsonValueFor(key: String, value: String): String {
        if (key in toggles) parseToggle(value)?.let { return it.toString() }
        return JSONObject.quote(value)
    }

    private fun isValidJsonWithComments(text: String): Boolean =
        runCatching { JSONObject(stripJsonComments(text)) }.isSuccess

    /** Inserts a new member before the top-level closing brace while keeping comments/layout. */
    private fun insertJsonMember(raw: String, key: String, serialized: String): String? {
        val closing = findClosingBrace(raw) ?: return null
        val opening = raw.indexOf('{')
        if (opening < 0 || opening > closing) return null
        val last = lastSignificantJsonIndex(raw, closing)
        val quotedKey = JSONObject.quote(key)
        val member = "$quotedKey: $serialized"
        return when {
            last <= opening -> raw.substring(0, opening + 1) + "\n  " + member + raw.substring(opening + 1)
            raw[last] == ',' -> raw.substring(0, last + 1) + "\n  " + member + raw.substring(last + 1)
            else -> raw.substring(0, last + 1) + ",\n  " + member + raw.substring(last + 1)
        }
    }

    /** Index of the last `}` outside strings and comments (the root object's closing brace). */
    private fun findClosingBrace(raw: String): Int? {
        var inString = false
        var escaped = false
        var lineComment = false
        var blockComment = false
        var last = -1
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (lineComment) {
                if (c == '\n') lineComment = false
                i++
                continue
            }
            if (blockComment) {
                if (c == '*' && i + 1 < raw.length && raw[i + 1] == '/') {
                    blockComment = false
                    i += 2
                } else {
                    i++
                }
                continue
            }
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                i++
                continue
            }
            when {
                c == '"' -> inString = true
                c == '/' && i + 1 < raw.length && raw[i + 1] == '/' -> {
                    lineComment = true
                    i += 2
                    continue
                }
                c == '/' && i + 1 < raw.length && raw[i + 1] == '*' -> {
                    blockComment = true
                    i += 2
                    continue
                }
                c == '}' -> last = i
            }
            i++
        }
        return last.takeIf { it >= 0 }
    }

    /** Last non-whitespace token index before [endExclusive], ignoring comments and string contents. */
    private fun lastSignificantJsonIndex(raw: String, endExclusive: Int): Int {
        var inString = false
        var escaped = false
        var lineComment = false
        var blockComment = false
        var last = -1
        var i = 0
        while (i < endExclusive) {
            val c = raw[i]
            if (lineComment) {
                if (c == '\n') lineComment = false
                i++
                continue
            }
            if (blockComment) {
                if (c == '*' && i + 1 < endExclusive && raw[i + 1] == '/') {
                    blockComment = false
                    i += 2
                } else {
                    i++
                }
                continue
            }
            if (inString) {
                last = i
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                i++
                continue
            }
            when {
                c == '"' -> {
                    inString = true
                    last = i
                }
                c == '/' && i + 1 < endExclusive && raw[i + 1] == '/' -> {
                    lineComment = true
                    i += 2
                    continue
                }
                c == '/' && i + 1 < endExclusive && raw[i + 1] == '*' -> {
                    blockComment = true
                    i += 2
                    continue
                }
                !c.isWhitespace() -> last = i
            }
            i++
        }
        return last
    }

    /** Removes a key from a JSON object while keeping the file valid and its comments intact. */
    fun removeValue(raw: String, key: String): String {
        val escaped = Regex.escape(key)
        val pattern = Regex(
            """"$escaped"\s*:\s*("(?:[^"\\]|\\.)*"|true|false|null|-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?)""",
        )
        val match = pattern.find(raw) ?: return raw
        val start = match.range.first
        val end = match.range.last + 1
        var after = end
        while (after < raw.length && raw[after].isWhitespace()) after++
        val removed = if (after < raw.length && raw[after] == ',') {
            raw.substring(0, start) + raw.substring(after + 1)
        } else {
            var before = start - 1
            while (before >= 0 && raw[before].isWhitespace()) before--
            if (before >= 0 && raw[before] == ',') {
                raw.substring(0, before) + raw.substring(end)
            } else {
                raw.substring(0, start) + raw.substring(end)
            }
        }
        if (isValidJsonWithComments(removed)) return removed
        // Fallback: structural remove through a real JSON parser when unusual comments/layout
        // prevented the textual edit from staying valid.
        val json = runCatching { JSONObject(stripJsonComments(raw)) }.getOrNull() ?: return raw
        if (!json.has(key)) return raw
        json.remove(key)
        return json.toString(2) + "\n"
    }

    /** A minimal but valid configuration for a module that ships none. */
    fun template(format: PifFormat, securityPatch: String? = null): String =
        if (format == PifFormat.JSON) {
            buildString {
                appendLine("{")
                appendLine("  // KitsuneBox: minimal PIF configuration.")
                appendLine("  // Fill in FINGERPRINT (and the other build fields) before use.")
                if (securityPatch != null) {
                    appendLine("  \"FINGERPRINT\": \"\",")
                    appendLine("  \"SECURITY_PATCH\": ${JSONObject.quote(securityPatch)}")
                } else {
                    appendLine("  \"FINGERPRINT\": \"\"")
                }
                appendLine("}")
            }
        } else {
            buildString {
                appendLine("# KitsuneBox: minimal PIF configuration.")
                appendLine("# Fill in FINGERPRINT (and the other build fields) before use.")
                appendLine("FINGERPRINT=")
                if (securityPatch != null) appendLine("$SecurityPatchKey=$securityPatch")
            }
        }

    /** Human-readable validation summary shown above the editor. */
    fun validate(config: PifConfig): String? = when {
        config.value("FINGERPRINT") == null -> tr("FINGERPRINT is empty; PIF will not spoof a build")
        config.entries.isEmpty() -> tr("The file has no key=value entries")
        else -> null
    }
}
