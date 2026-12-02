package app.quandian.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

enum class ThemeMode { LIGHT, DARK, SYSTEM }

@Composable
fun QuandianTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    textScale: TextScale = TextScale.S,
    content: @Composable () -> Unit,
) {
    val dark = when (mode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val paper = if (dark) DarkPaper else LightPaper

    val scheme = if (dark) {
        darkColorScheme(
            primary = paper.ink,
            onPrimary = paper.paper,
            secondary = paper.ju,
            background = paper.paper,
            onBackground = paper.ink,
            surface = paper.raised,
            onSurface = paper.ink,
            surfaceVariant = paper.sunken,
            onSurfaceVariant = paper.inkSoft,
            outline = paper.rule,
            error = paper.ju,
        )
    } else {
        lightColorScheme(
            primary = paper.ink,
            onPrimary = paper.paper,
            secondary = paper.ju,
            background = paper.paper,
            onBackground = paper.ink,
            surface = paper.raised,
            onSurface = paper.ink,
            surfaceVariant = paper.sunken,
            onSurfaceVariant = paper.inkSoft,
            outline = paper.rule,
            error = paper.ju,
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
    }

    CompositionLocalProvider(LocalPaper provides paper, LocalTextScale provides textScale) {
        MaterialTheme(
            colorScheme = scheme,
            typography = MaterialTheme.typography.paper(),
            shapes = MaterialTheme.shapes.copy(
                extraSmall = Shapes.hair,
                small = Shapes.small,
                medium = Shapes.medium,
            ),
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = paper.paper, content = content)
        }
    }
}
