package com.example.data.local

import com.squareup.moshi.JsonReader
import okio.Buffer

/**
 * Stateless streaming extractor for collage photo file paths (`photos[].filePath`).
 *
 * Uses Moshi's [JsonReader] to skip `strokes`, `notes`, and photo metadata fields without
 * deserializing full [com.example.data.model.PageContent] object graphs.
 */
object PagePhotoPathExtractor {

    /**
     * Extracts all non-blank `filePath` strings from the top-level `photos` array of [contentJson].
     * Safely degrades to an empty list on null, blank, legacy, or malformed JSON.
     */
    fun extractPhotoFilePaths(contentJson: String?): List<String> {
        if (contentJson.isNullOrBlank()) return emptyList()
        if (!contentJson.contains("\"photos\"") || !contentJson.contains("\"filePath\"")) {
            return emptyList()
        }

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
                        "photos" -> {
                            if (reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                                        extractSinglePhotoFilePath(reader)?.let { path ->
                                            if (path.isNotBlank()) {
                                                result.add(path)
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

    private fun extractSinglePhotoFilePath(reader: JsonReader): String? {
        var filePath: String? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "filePath" -> {
                    if (reader.peek() == JsonReader.Token.STRING) {
                        filePath = reader.nextString()
                    } else {
                        reader.skipValue()
                    }
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return filePath
    }
}
