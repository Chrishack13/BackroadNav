package gr.chrishack.backroadnav.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val NavNavy = Color(0xFF0D1520)
val NavSurface = Color(0xFF142030)
val NavSurfaceHigh = Color(0xFF1D2C40)
val NavPrimary = Color(0xFF38BDF8)
val NavEmerald = Color(0xFF10B981)
val NavPurple = Color(0xFFA855F7)
val NavAmber = Color(0xFFF59E0B)
val NavDanger = Color(0xFFEF4444)

private val BackroadDarkColors = darkColorScheme(
    primary = NavPrimary,
    secondary = NavEmerald,
    tertiary = NavPurple,
    background = NavNavy,
    surface = NavSurface,
    surfaceVariant = NavSurfaceHigh,
    onPrimary = Color(0xFF04131E),
    onSecondary = Color(0xFF031B12),
    onBackground = Color(0xFFF1F5F9),
    onSurface = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = NavDanger,
)

@Composable
fun BackroadNavTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BackroadDarkColors,
        content = content,
    )
}
