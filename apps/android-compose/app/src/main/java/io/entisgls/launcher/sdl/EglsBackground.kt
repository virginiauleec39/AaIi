package io.entisgls.launcher.sdl

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Flat page background. */
@Composable
fun EglsBackground(modifier: Modifier = Modifier) {
    Box(modifier.background(Egls.palette.background))
}
