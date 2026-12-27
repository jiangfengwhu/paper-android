package com.example.engine3d

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES30
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.RenderErrorRecoveryOverlay
import com.example.data.model.PageContent
import com.example.ui.theme.InkPaperTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlShaderProgramsAndRenderErrorTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeGlShaderOps(
        private val failCompileAtCall: Int? = null,
        private val failLinkAtProgram: Int? = null
    ) : GlShaderOps {
        private var nextShaderId = 10
        private var nextProgramId = 100
        private var compileCallIndex = 0
        private var linkCallIndex = 0

        val createdShaders = mutableListOf<Int>()
        val deletedShaders = mutableListOf<Int>()
        val createdPrograms = mutableListOf<Int>()
        val deletedPrograms = mutableListOf<Int>()

        override fun createShader(type: Int): Int {
            val id = nextShaderId++
            createdShaders.add(id)
            return id
        }

        override fun shaderSource(shader: Int, source: String) = Unit
        override fun compileShader(shader: Int) = Unit

        override fun getShaderCompileStatus(shader: Int): Int {
            compileCallIndex++
            return if (failCompileAtCall == compileCallIndex) 0 else GLES30.GL_TRUE
        }

        override fun getShaderInfoLog(shader: Int): String = "mock compile error"

        override fun deleteShader(shader: Int) {
            deletedShaders.add(shader)
        }

        override fun createProgram(): Int {
            val id = nextProgramId++
            createdPrograms.add(id)
            return id
        }

        override fun attachShader(program: Int, shader: Int) = Unit
        override fun linkProgram(program: Int) = Unit

        override fun getProgramLinkStatus(program: Int): Int {
            linkCallIndex++
            return if (failLinkAtProgram == linkCallIndex) 0 else GLES30.GL_TRUE
        }

        override fun getProgramInfoLog(program: Int): String = "mock link error"

        override fun deleteProgram(program: Int) {
            deletedPrograms.add(program)
        }

        override fun getUniformLocation(program: Int, name: String): Int = 1
    }

    @Test
    fun `GlShaderPrograms init returns true when all three programs compile and link`() {
        val ops = FakeGlShaderOps()
        val shaders = GlShaderPrograms(ops)

        assertTrue(shaders.init())
        assertTrue(shaders.backdropProgram > 0)
        assertTrue(shaders.studioProgram > 0)
        assertTrue(shaders.shadowProgram > 0)
        assertEquals("All 6 temporary shader objects must be deleted after linking", 6, ops.deletedShaders.size)
        assertTrue("No programs should be deleted on successful init", ops.deletedPrograms.isEmpty())

        shaders.release()
        assertEquals(0, shaders.backdropProgram)
        assertEquals(0, shaders.studioProgram)
        assertEquals(0, shaders.shadowProgram)
        assertEquals(3, ops.deletedPrograms.size)
    }

    @Test
    fun `GlShaderPrograms init returns false and deletes failed handles on shader compile error`() {
        // Fail fragment shader of second program (4th compileShader call)
        val ops = FakeGlShaderOps(failCompileAtCall = 4)
        val shaders = GlShaderPrograms(ops)

        assertFalse(shaders.init())
        assertEquals(0, shaders.backdropProgram)
        assertEquals(0, shaders.studioProgram)
        assertEquals(0, shaders.shadowProgram)
        assertEquals(
            "Every created shader must be deleted on compile failure",
            ops.createdShaders.toSet(),
            ops.deletedShaders.toSet()
        )
        assertEquals(
            "Previously linked backdropProgram must be deleted when a later program fails",
            ops.createdPrograms.toSet(),
            ops.deletedPrograms.toSet()
        )
    }

    @Test
    fun `GlShaderPrograms init returns false and deletes all handles on program link error`() {
        // Fail linking on the 3rd program (shadowProgram)
        val ops = FakeGlShaderOps(failLinkAtProgram = 3)
        val shaders = GlShaderPrograms(ops)

        assertFalse(shaders.init())
        assertEquals(0, shaders.backdropProgram)
        assertEquals(0, shaders.studioProgram)
        assertEquals(0, shaders.shadowProgram)
        assertEquals(
            "Every created shader must be deleted on link failure",
            ops.createdShaders.toSet(),
            ops.deletedShaders.toSet()
        )
        assertEquals(
            "Failed program and all earlier programs must be deleted on link failure",
            ops.createdPrograms.toSet(),
            ops.deletedPrograms.toSet()
        )
    }

    @Test
    fun `Paper3DTextureView transfers SurfaceTexture ownership by returning false and reports retry error when surface unavailable`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = Unified3DSceneController(
            onHudSnapshotChanged = {},
            onJournalOpened = {},
            onReturnedToShelf = {},
            onCanvasAligned = { _, _ -> },
            onHapticTick = {},
            onRequestFrame = {}
        )
        var reportedError: String? = null
        val view = Paper3DTextureView(
            context = context,
            controller = controller,
            parsePageContent = { PageContent() },
            onRenderErrorChanged = { reportedError = it }
        )

        val surface = SurfaceTexture(0)
        // onSurfaceTextureDestroyed must return false (never hand release back to Android UI thread)
        val shouldSystemRelease = view.onSurfaceTextureDestroyed(surface)
        assertFalse("onSurfaceTextureDestroyed must return false", shouldSystemRelease)
        assertFalse("isSurfaceReady must remain false after destroy", view.isSurfaceReadyForTest)

        // Retrying without an active SurfaceTexture keeps isSurfaceReady false and notifies error callback
        view.retryInitialization()
        assertFalse(view.isSurfaceReadyForTest)
        assertNotNull("Expected user-facing error message when surface is unavailable", reportedError)
        assertEquals(Paper3DTextureView.SURFACE_UNAVAILABLE_ERROR_MESSAGE, reportedError)
    }

    @Test
    fun `RenderErrorRecoveryOverlay renders Simplified Chinese prompt and invokes retry callback`() {
        var retryClicks = 0
        composeRule.setContent {
            InkPaperTheme {
                RenderErrorRecoveryOverlay(
                    errorMessage = Paper3DTextureView.SHADER_INIT_ERROR_MESSAGE,
                    onRetry = { retryClicks++ }
                )
            }
        }

        composeRule.onNodeWithText("3D 视图加载失败").assertIsDisplayed()
        composeRule.onNodeWithText(Paper3DTextureView.SHADER_INIT_ERROR_MESSAGE).assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed().performClick()
        assertEquals(1, retryClicks)
    }
}
