package com.example.ui.canvas

import com.example.data.model.SpotlightMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight shared selection state synchronizing the active [SpotlightMode] between
 * [PhysicalToolTray] and [DrawingSurfaceView] without altering CanvasScreen signatures.
 */
object SpotlightModeSelection {
    private val _activeMode = MutableStateFlow(SpotlightMode.DEFAULT)
    val activeMode: StateFlow<SpotlightMode> = _activeMode.asStateFlow()

    val current: SpotlightMode
        get() = _activeMode.value

    fun select(mode: SpotlightMode) {
        _activeMode.value = mode
    }

    internal fun resetForTest() {
        _activeMode.value = SpotlightMode.DEFAULT
    }
}
