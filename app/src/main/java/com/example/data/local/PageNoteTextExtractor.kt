package com.example.data.local

import com.squareup.moshi.JsonReader
import okio.Buffer

/**
 * Stateless streaming extractor for user-visible canvas text notes (`notes[].text`).
 *
 * Uses Moshi's [JsonReader] to skip `strokes`, `photos`, and note metadata fields without
 * deserializing full [com.example.data.model.PageContent] graphs, eliminating false positives
 * from JSON field names, brush enum identifiers, and local photo paths.
 */
object PageNoteTextExtractor {

    /**
     * Extracts all non-blank `text` strings from the top-level `notes` array of [contentJson].
     * Safely degrades to an empty list on null, blank, legacy, or malformed JSON.
     */
    fun extractNoteTexts(contentJson: String?): List<String> {
        if (contentJson.isNullOrBlank()) return emptyList()
        // Fast path: if the JSON does not even mention "notes", skip reader setup.
        if (!contentJson.contains("\"notes\"")) return emptyList()

        return runCatching {
            val buffer = Buffer().writeUtf8(contentJson)
            JsonReader.of(buffer).use { reader ->
                reader.isLenient = true
                if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
                    return@runCatching emptyList()
                }
                val result = mutableListOf<String>()
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "notes" -> {
                            if (reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                                        extractSingleNoteText(reader)?.let { text ->
                                            if (text.isNotBlank()) {
                                                result.add(text)
                                            }
                                        }
                                    } else {
                                        reader.skipValue()
                                    }
                                }
                                reader.endArray()
                            } else {
                                reader.skipValue()
                            }
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                result
            }
        }.getOrDefault(emptyList())
    }

    private fun extractSingleNoteText(reader: JsonReader): String? {
        var text: String? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "text" -> {
                    if (reader.peek() == JsonReader.Token.STRING) {
                        text = reader.nextString()
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return text
    }

    /**
     * Builds a single-line context excerpt around the first case-insensitive occurrence of [query]
     * in [noteTexts], adding leading/trailing ellipses when truncated.
     */
    fun buildSnippet(
        noteTexts: List<String>,
        query: String,
        radiusChars: Int = 26
    ): String? {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty() || noteTexts.isEmpty()) return null
        val safeRadius = radiusChars.coerceAtLeast(8)

        for (rawNote in noteTexts) {
            val normalized = rawNote
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
            if (normalized.isEmpty()) continue
            val matchIndex = normalized.indexOf(trimmedQuery, ignoreCase = true)
            if (matchIndex >= 0) {
                val start = (matchIndex - safeRadius).coerceAtLeast(0)
                val end = (matchIndex + trimmedQuery.length + safeRadius).coerceAtMost(normalized.length)
                val prefix = if (start > 0) "…" else ""
                val suffix = if (end < normalized.length) "…" else ""
                return "$prefix${normalized.substring(start, end)}$suffix"
            }
        }
        return null
    }
}
