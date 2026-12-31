package com.example.data.local

import com.example.data.model.CollagePhotoItem
import com.squareup.moshi.JsonReader
import okio.Buffer
import java.io.File

/**
 * Stateless streaming extractor for collage photo file paths (`photos[].filePath`).
 *
 * Uses Moshi's [JsonReader] to skip `strokes`, `notes`, and photo metadata fields without
 * deserializing full [com.example.data.model.PageContent] object graphs.
 */
object PagePhotoPathExtractor {

    const val COLLAGE_DIR_NAME = "collage"

    /**
     * Extracts a single-layer canonical file name under [expectedDirName] from [rawPath].
     *
     * Fast-paths valid single-layer file names and `expectedDirName/<name>` relative paths without
     * invoking [File.canonicalFile] syscalls. For absolute paths, resolves [File.canonicalFile]
     * against the optional pre-resolved [canonicalExpectedDir] (or matching parent directory name)
     * to prevent path traversal outside [expectedDirName].
     */
    fun extractCanonicalMediaFileName(
        rawPath: String,
        expectedDirName: String,
        canonicalExpectedDir: File? = null
    ): String? {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return null
        val normalized = trimmed.replace('\\', '/').removePrefix("./")
        if (normalized.isEmpty()) return null
        if ('/' !in normalized) {
            return normalized.takeIf { it.isNotBlank() && it != "." && it != ".." }
        }
        val candidateName = if (normalized.startsWith('/')) {
            val canonical = runCatching { File(normalized).canonicalFile }.getOrElse { return null }
            val parent = canonical.parentFile
            if ((canonicalExpectedDir != null && parent == canonicalExpectedDir) ||
                parent?.name == expectedDirName
            ) {
                canonical.name
            } else {
                null
            }
        } else {
            val prefix = "$expectedDirName/"
            if (normalized.startsWith(prefix)) {
                val remainder = normalized.removePrefix(prefix)
                if ('/' !in remainder) remainder else null
            } else {
                null
            }
        }
        return candidateName?.takeIf { it.isNotBlank() && it != "." && it != ".." }
    }

    /**
     * Extracts a canonical single-layer file name under `collage/` from [rawPath].
     */
    fun extractCanonicalCollageFileName(
        rawPath: String,
        canonicalCollageDir: File? = null
    ): String? = extractCanonicalMediaFileName(
        rawPath = rawPath,
        expectedDirName = COLLAGE_DIR_NAME,
        canonicalExpectedDir = canonicalCollageDir
    )

    /**
     * Builds the persisted newline-delimited, deduplicated, sorted canonical `collage/` file name
     * summary from [photos].
     */
    fun buildPhotoFileNames(
        photos: List<CollagePhotoItem>,
        canonicalCollageDir: File? = null
    ): String {
        if (photos.isEmpty()) return ""
        return buildPhotoFileNamesFromPaths(
            rawPaths = photos.map { it.filePath },
            canonicalCollageDir = canonicalCollageDir
        )
    }

    /**
     * Builds the persisted newline-delimited, deduplicated, sorted canonical `collage/` file name
     * summary from raw photo path strings.
     */
    fun buildPhotoFileNamesFromPaths(
        rawPaths: Iterable<String>,
        canonicalCollageDir: File? = null
    ): String {
        val normalizedNames = sortedSetOf<String>()
        for (rawPath in rawPaths) {
            extractCanonicalCollageFileName(rawPath, canonicalCollageDir)
                ?.let { normalizedNames.add(it) }
        }
        return if (normalizedNames.isEmpty()) "" else normalizedNames.joinToString("\n")
    }

    /**
     * Builds the persisted newline-delimited, deduplicated, sorted canonical `collage/` file name
     * summary directly from [contentJson]. Safely degrades to `""` on null/blank/malformed JSON.
     */
    fun buildPhotoFileNamesFromJson(
        contentJson: String?,
        canonicalCollageDir: File? = null
    ): String {
        val rawPaths = extractPhotoFilePaths(contentJson)
        if (rawPaths.isEmpty()) return ""
        return buildPhotoFileNamesFromPaths(rawPaths, canonicalCollageDir)
    }

    /**
     * Splits a persisted newline-delimited `photoFileNames` summary back into valid single-layer
     * file names without performing any filesystem syscalls.
     */
    fun parsePhotoFileNames(photoFileNames: String?): List<String> {
        if (photoFileNames.isNullOrBlank()) return emptyList()
        return photoFileNames
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "." && it != ".." && '/' !in it && '\\' !in it }
            .toList()
    }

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
