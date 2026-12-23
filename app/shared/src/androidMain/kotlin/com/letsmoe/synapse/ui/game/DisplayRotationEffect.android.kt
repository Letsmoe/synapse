package com.letsmoe.synapse.ui.game

import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

// A 180° flip under sensorLandscape changes no configuration, so the display rotation is watched directly.
@Composable
actual fun DisplayRotationEffect(onRotated: () -> Unit) {
    val context = LocalContext.current
    val currentOnRotated by rememberUpdatedState(onRotated)

    DisposableEffect(context) {
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val listener = DisplayRotationListener(displayManager) { currentOnRotated() }
        displayManager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose { displayManager.unregisterDisplayListener(listener) }
    }
}

private class DisplayRotationListener(
    private val displayManager: DisplayManager,
    private val onRotated: () -> Unit,
) : DisplayManager.DisplayListener {
    private var lastRotation = currentRotation()

    override fun onDisplayChanged(displayId: Int) {
        if (displayId != Display.DEFAULT_DISPLAY) {
            return
        }
        val rotation = currentRotation()
        if (rotation == lastRotation) {
            return
        }
        lastRotation = rotation
        onRotated()
    }

    override fun onDisplayAdded(displayId: Int) {
    }

    override fun onDisplayRemoved(displayId: Int) {
    }

    private fun currentRotation(): Int {
        return displayManager.getDisplay(Display.DEFAULT_DISPLAY).rotation
    }
}
