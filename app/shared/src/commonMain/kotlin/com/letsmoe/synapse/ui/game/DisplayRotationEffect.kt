package com.letsmoe.synapse.ui.game

import androidx.compose.runtime.Composable

/** Calls [onRotated] when the device flips between its two landscape orientations. */
@Composable
expect fun DisplayRotationEffect(onRotated: () -> Unit)
