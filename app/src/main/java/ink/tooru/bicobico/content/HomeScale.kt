package ink.tooru.bicobico.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Match the launch width and the minimum constraint of the main window.
internal class HomeScale(width: Dp) {
    private val boundedWidth = width.coerceIn(1100.dp, 1536.dp)
    val factor = boundedWidth / 1536.dp
    // Keep gaze targets close to their original size even at the narrowest width.
    val navigationFactor = 1f - .1f * ((1536.dp - boundedWidth) / (1536.dp - 1100.dp))
    val fontAdjustment = factor.coerceAtLeast(.85f) / factor

    fun control(size: Dp) = size.coerceAtLeast(36.dp / factor)
}

internal val LocalHomeScale = staticCompositionLocalOf { HomeScale(1536.dp) }

@Composable
internal fun HomeContent(scale: HomeScale, content: @Composable () -> Unit) {
    val window = LocalDensity.current
    val density = remember(window, scale) {
        if (scale.factor == 1f) window
        else Density(window.density * scale.factor, window.fontScale * scale.fontAdjustment)
    }
    CompositionLocalProvider(LocalDensity provides density, LocalHomeScale provides scale, content = content)
}
