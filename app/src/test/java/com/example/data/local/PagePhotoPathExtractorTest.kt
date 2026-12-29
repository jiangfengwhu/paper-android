package com.example.data.local

import com.example.data.model.BrushTool
import com.example.data.model.CanvasStroke
import com.example.data.model.CanvasTextNote
import com.example.data.model.CollagePhotoItem
import com.example.data.model.PageContent
import com.example.data.model.StrokePoint
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PagePhotoPathExtractorTest {

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
    private val pageContentAdapter = moshi.adapter(PageContent::class.java)

    @Test
    fun extractPhotoFilePaths_extractsMultiplePhotosAndSkipsHeavyStrokesAndNotes() {
        val heavyStrokes = (1..200).map { idx ->
            CanvasStroke(
                id = "stroke_$idx",
                tool = BrushTool.FOUNTAIN_PEN.name,
                colorArgb = 0xFF1F1D1BL,
                baseSize = 3f,
                points = (1..50).map { p ->
                    StrokePoint(x = p / 50f, y = idx / 200f, pressure = 0.5f, timestamp = p.toLong())
                }
            )
        }
        val notes = listOf(
            CanvasTextNote(
                id = "n1",
                text = "这是一个包含 \"photos\" 和 \"filePath\" 字样的便签",
                x = 0.2f,
                y = 0.3f
            )
        )
        val photos = listOf(
            CollagePhotoItem(id = "ph1", filePath = "/data/user/0/app/files/collage/a.jpg", centerX = 0.3f, centerY = 0.4f),
            CollagePhotoItem(id = "ph2", filePath = "collage/b.png", centerX = 0.7f, centerY = 0.6f)
        )
        val json = pageContentAdapter.toJson(PageContent(strokes = heavyStrokes, notes = notes, photos = photos))

        val extracted = PagePhotoPathExtractor.extractPhotoFilePaths(json)
        assertEquals(
            listOf("/data/user/0/app/files/collage/a.jpg", "collage/b.png"),
            extracted
        )
    }

    @Test
    fun extractPhotoFilePaths_returnsEmptyForNullBlankEmptyArrayOrPhotosNull() {
        assertTrue(PagePhotoPathExtractor.extractPhotoFilePaths(null).isEmpty())
        assertTrue(PagePhotoPathExtractor.extractPhotoFilePaths("").isEmpty())
        assertTrue(PagePhotoPathExtractor.extractPhotoFilePaths("   ").isEmpty())
        assertTrue(PagePhotoPathExtractor.extractPhotoFilePaths("""{"strokes":[],"photos":[]}""").isEmpty())
        assertTrue(PagePhotoPathExtractor.extractPhotoFilePaths("""{"strokes":[],"photos":null}""").isEmpty())
    }

    @Test
    fun extractPhotoFilePaths_ignoresFalsePositiveInNotesText() {
        val json = """{"strokes":[],"notes":[{"id":"n1","text":"{\"photos\":[{\"filePath\":\"collage/fake.jpg\"}]}"}],"photos":[]}"""
        assertTrue(PagePhotoPathExtractor.extractPhotoFilePaths(json).isEmpty())
    }

    @Test
    fun extractPhotoFilePaths_skipsInvalidArrayElementsAndNonStringFilePaths() {
        val json = """
            {
              "strokes": [{"id":"s1","points":[]}],
              "photos": [
                null,
                123,
                "raw-string",
                {"id":"bad1","filePath":null},
                {"id":"bad2","filePath":456},
                {"id":"bad3","filePath":"   "},
                {"id":"ok1","filePath":"collage/valid_1.jpg","extra":{"nested":[1,2]}},
                {"id":"ok2","centerX":0.5,"filePath":"/files/collage/valid_2.webp"}
              ]
            }
        """.trimIndent()

        assertEquals(
            listOf("collage/valid_1.jpg", "/files/collage/valid_2.webp"),
            PagePhotoPathExtractor.extractPhotoFilePaths(json)
        )
    }

    @Test
    fun extractPhotoFilePaths_safelyDegradesToEmptyListOnMalformedJson() {
        val malformedInputs = listOf(
            "{not valid json \"photos\" \"filePath\"",
            """["photos","filePath"]""",
            """{"photos":[{"filePath":"collage/a.jpg"}""",
            """{"photos":[{"filePath":"collage/a.jpg", broken}]}"""
        )
        malformedInputs.forEach { badJson ->
            assertTrue(
                "Malformed JSON should safely degrade to empty list: $badJson",
                PagePhotoPathExtractor.extractPhotoFilePaths(badJson).isEmpty()
            )
        }
    }
}
