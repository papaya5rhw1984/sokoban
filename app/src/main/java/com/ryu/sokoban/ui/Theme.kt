package com.ryu.sokoban.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Brand {
    val Accent = Color(0xFFFF7043)
}

private val Dark = darkColorScheme(primary = Brand.Accent)
private val Light = lightColorScheme(primary = Brand.Accent)

@Composable
fun AppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // v1.1: 게임 화면을 항상 일관된 다크 팔레트로 고정 (시스템 설정과 무관)
    MaterialTheme(colorScheme = Dark, content = content)
}
