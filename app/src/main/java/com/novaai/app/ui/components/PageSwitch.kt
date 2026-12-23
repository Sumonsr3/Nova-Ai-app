package com.novaai.app.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.tween

/** Same slide + fade as the NavHost in AppNav, for pages that switch inside one screen. */
fun pageTransition(forward: Boolean): ContentTransform {
    val dir = if (forward) 1 else -1
    return (slideInHorizontally(tween(280)) { dir * it / 3 } + fadeIn(tween(280))) togetherWith
        (slideOutHorizontally(tween(280)) { -dir * it / 3 } + fadeOut(tween(280)))
}
