package com.example.ui.canvas

import com.example.engine.RollerPattern
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight shared selection state synchronizing the active [RollerPattern] between
 * [PhysicalToolTray] and [DrawingSurfaceView] without altering CanvasScreen signatures.
 */
object RollerPatternSelection {
    private val _activePattern = MutableStateFlow(RollerPattern.DEFAULT)
    val activePattern: StateFlow<RollerPattern> = _activePattern.asStateFlow()

    @Volatile
    private var onPatternSelectedListener: ((RollerPattern) -> Unit)? = null

    val current: RollerPattern
        get() = _activePattern.value

    internal fun setOnPatternSelectedListener(listener: ((RollerPattern) -> Unit)?) {
        onPatternSelectedListener = listener
    }

    internal fun clearOnPatternSelectedListener(listener: (RollerPattern) -> Unit) {
        if (onPatternSelectedListener === listener) {
            onPatternSelectedListener = null
        }
    }

    fun select(pattern: RollerPattern) {
        _activePattern.value = pattern
        onPatternSelectedListener?.invoke(pattern)
    }

    internal fun restorePersisted(pattern: RollerPattern) {
        _activePattern.value = pattern
    }

    internal fun resetForTest() {
        onPatternSelectedListener = null
        _activePattern.value = RollerPattern.DEFAULT
    }
}
