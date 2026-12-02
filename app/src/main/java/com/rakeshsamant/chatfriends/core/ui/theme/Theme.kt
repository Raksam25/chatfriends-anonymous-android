package com.rakeshsamant.chatfriends.core.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Coral = Color(0xFFFF5A5F)
private val CoralDark = Color(0xFFE14B50)
private val Teal = Color(0xFF00A699)

private val LightColors = lightColorScheme(
    primary = Coral,
    secondary = Teal,
    background = Color(0xFFFDFDFD),
    surface = Color(0xFFFFFFFF),
)

private val DarkColors = darkColorScheme(
    primary = CoralDark,
    secondary = Teal,
    background = Color(0xFF121212),
    surface = Color(0xFF1E1E1E),
)

@Composable
fun ChatFriendsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = MaterialTheme.typography,
        content = content,
    )
}
