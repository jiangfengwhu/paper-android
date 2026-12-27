package com.example.ui.canvas

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Lightweight shared state synchronizing the physical canvas ruler toggle and photo-edit
 * suppression between [PhysicalToolTray] and [DrawingSurfaceView] without altering
 * CanvasScreen signatures.
 */
object CanvasRulerSelection {

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    val current: Boolean
        get() = _isActive.value

    private val _isPhotoEditMode = MutableStateFlow(false)
    val isPhotoEditMode: StateFlow<Boolean> = _isPhotoEditMode.asStateFlow()

    val currentPhotoEditMode: Boolean
        get() = _isPhotoEditMode.value

    private val listeners = CopyOnWriteArrayList<WeakReference<() -> Unit>>()

    fun setActive(active: Boolean) {
        if (_isActive.value != active) {
            _isActive.value = active
            notifyListeners()
        }
    }

    fun toggle() {
        setActive(!_isActive.value)
    }

    fun setPhotoEditMode(active: Boolean) {
        if (_isPhotoEditMode.value != active) {
            _isPhotoEditMode.value = active
            notifyListeners()
        }
    }

    internal fun addListener(listener: () -> Unit) {
        cleanupDeadListeners()
        if (listeners.none { it.get() === listener }) {
            listeners.add(WeakReference(listener))
        }
    }

    internal fun removeListener(listener: () -> Unit) {
        listeners.removeIf { ref ->
            val target = ref.get()
            target == null || target === listener
        }
    }

    private fun notifyListeners() {
        var hasDead = false
        for (ref in listeners) {
            val target = ref.get()
            if (target != null) {
                target.invoke()
            } else {
                hasDead = true
            }
        }
        if (hasDead) {
            cleanupDeadListeners()
        }
    }

    private fun cleanupDeadListeners() {
        listeners.removeIf { it.get() == null }
    }

    internal fun resetForTest() {
        _isActive.value = false
        _isPhotoEditMode.value = false
        notifyListeners()
    }
}
