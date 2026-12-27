package com.example.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GestureHintPersistenceTest {

    private lateinit var context: Context
    private lateinit var prefs: PreferencesRepository

    @Before
    fun setUp() {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            prefs = PreferencesRepository(context)
            prefs.clearGestureHintsSeenForTest()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            prefs.clearGestureHintsSeenForTest()
        }
    }

    @Test
    fun gestureHintsSeen_defaultsToAllFalseWhenUnset() = runBlocking {
        val state = prefs.getGestureHintsSeen()
        assertFalse(state.rewindSeen)
        assertFalse(state.pinchExitSeen)
        assertFalse(state.traySwipeSeen)
        assertFalse(state.allSeen)
        assertFalse(prefs.isGestureHintSeen(GestureHintType.REWIND))
        assertFalse(prefs.isGestureHintSeen(GestureHintType.PINCH_EXIT))
        assertFalse(prefs.isGestureHintSeen(GestureHintType.TRAY_SWIPE))
    }

    @Test
    fun markGestureHintSeen_persistsPerGestureIndependentlyAndAcrossInstances() = runBlocking {
        prefs.markGestureHintSeen(GestureHintType.REWIND)

        val afterRewind = prefs.getGestureHintsSeen()
        assertTrue(afterRewind.rewindSeen)
        assertFalse(afterRewind.pinchExitSeen)
        assertFalse(afterRewind.traySwipeSeen)
        assertFalse(afterRewind.allSeen)

        prefs.markGestureHintSeen(GestureHintType.TRAY_SWIPE)
        val flowState = prefs.gestureHintsSeenFlow.first()
        assertTrue(flowState.rewindSeen)
        assertFalse(flowState.pinchExitSeen)
        assertTrue(flowState.traySwipeSeen)

        // Verify persistence from a fresh PreferencesRepository instance
        val secondInstance = PreferencesRepository(context)
        assertTrue(secondInstance.isGestureHintSeen(GestureHintType.REWIND))
        assertFalse(secondInstance.isGestureHintSeen(GestureHintType.PINCH_EXIT))
        assertTrue(secondInstance.isGestureHintSeen(GestureHintType.TRAY_SWIPE))

        secondInstance.markGestureHintSeen(GestureHintType.PINCH_EXIT)
        val allSeen = prefs.getGestureHintsSeen()
        assertEquals(
            GestureHintsSeen(rewindSeen = true, pinchExitSeen = true, traySwipeSeen = true),
            allSeen
        )
        assertTrue(allSeen.allSeen)
    }

    @Test
    fun keys_matchRequiredDataStoreNames() {
        assertEquals("hint_rewind_seen", PreferencesRepository.Keys.HINT_REWIND_SEEN.name)
        assertEquals("hint_pinch_exit_seen", PreferencesRepository.Keys.HINT_PINCH_EXIT_SEEN.name)
        assertEquals("hint_tray_swipe_seen", PreferencesRepository.Keys.HINT_TRAY_SWIPE_SEEN.name)
    }
}
