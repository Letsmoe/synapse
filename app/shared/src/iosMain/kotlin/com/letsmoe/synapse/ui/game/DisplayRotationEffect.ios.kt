package com.letsmoe.synapse.ui.game

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceOrientation
import platform.UIKit.UIDeviceOrientationDidChangeNotification

@Composable
actual fun DisplayRotationEffect(onRotated: () -> Unit) {
    val currentOnRotated by rememberUpdatedState(onRotated)

    DisposableEffect(Unit) {
        val device = UIDevice.currentDevice
        val tracker = LandscapeSideTracker(device.orientation)
        device.beginGeneratingDeviceOrientationNotifications()
        val observer = NSNotificationCenter.defaultCenter.addObserverForName(
            UIDeviceOrientationDidChangeNotification,
            device,
            NSOperationQueue.mainQueue,
        ) { _ -> tracker.handle(device.orientation) { currentOnRotated() } }

        onDispose {
            NSNotificationCenter.defaultCenter.removeObserver(observer)
            device.endGeneratingDeviceOrientationNotifications()
        }
    }
}

/** Device orientation also reports face up and face down; only a switch of landscape side counts. */
private class LandscapeSideTracker(initialOrientation: UIDeviceOrientation) {
    private var lastLandscapeSide = initialOrientation

    fun handle(orientation: UIDeviceOrientation, onSideChanged: () -> Unit) {
        if (!isLandscape(orientation) || orientation == lastLandscapeSide) {
            return
        }
        val hadSide = isLandscape(lastLandscapeSide)
        lastLandscapeSide = orientation
        if (hadSide) {
            onSideChanged()
        }
    }

    private fun isLandscape(orientation: UIDeviceOrientation): Boolean {
        return orientation == UIDeviceOrientation.UIDeviceOrientationLandscapeLeft ||
            orientation == UIDeviceOrientation.UIDeviceOrientationLandscapeRight
    }
}
