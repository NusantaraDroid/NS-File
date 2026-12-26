package id.web.azx.nsfile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat

val PATHS = mapOf(
    "archive" to "M3,3h18v4H3zM4,8h16v13H4zM9,11v2h6v-2z",
    "check" to "M9,16.2L4.8,12l-1.4,1.4L9,19 21,7l-1.4,-1.4z",
    "bookmark" to "M6,3h12v18l-6,-4 -6,4z",
    "open" to "M14,3h7v7h-2V6.4l-8.3,8.3 -1.4,-1.4L17.6,5H14zM5,5h5v2H7v10h10v-3h2v5H5z",
    "hex" to "M8.6,16.6L4,12l4.6,-4.6L10,8.8 6.8,12l3.2,3.2zM15.4,16.6L14,15.2l3.2,-3.2L14,8.8l1.4,-1.4L20,12z",
    "extract" to "M5,18h14v2H5zM9,16h6v-6h4l-7,-7 -7,7h4z",
    "home" to "M10,20v-6h4v6h5v-8h3L12,3 2,12h3v8z",
    "pie" to "M11,2.05V13h10.95C21.45,18 17.2,22 12,22 6.48,22 2,17.52 2,12 2,6.81 6,2.55 11,2.05zM13,2.05V11h8.95C21.47,6.28 17.72,2.53 13,2.05z",
    "cube" to "M12,2l9,5 -9,5 -9,-5zM3,8.7l8.4,4.7v8.9L3,17.6zM21,8.7l-8.4,4.7v8.9l8.4,-4.7z",
    "server" to "M3,3h18v8H3zM6,6v2h2V6zM3,13h18v8H3zM6,16v2h2v-2z",
    "gear" to "M10,2h4l.5,2.7 1.8,.8 2.3,-1.6 2.8,2.8 -1.6,2.3 .8,1.8 2.7,.5v4l-2.7,.5 -.8,1.8 1.6,2.3 -2.8,2.8 -2.3,-1.6 -1.8,.8 -.5,2.7h-4l-.5,-2.7 -1.8,-.8 -2.3,1.6 -2.8,-2.8 1.6,-2.3 -.8,-1.8 -2.7,-.5v-4l2.7,-.5 .8,-1.8 -1.6,-2.3 2.8,-2.8 2.3,1.6 1.8,-.8zM12,8.5a3.5,3.5 0 1 0 0,7 3.5,3.5 0 1 0 0,-7z",
    "drive" to "M4,2h16v20H4zM6,4v12h12V4zM9,18v2h6v-2z",
    "download" to "M19,9h-4V3H9v6H5l7,7zM5,18h14v2H5z",
    "bluetooth" to "M17.7,7.7L12,2h-1v7.6L6.4,5 5,6.4 10.6,12 5,17.6 6.4,19 11,14.4V22h1l5.7,-5.7 -4.3,-4.3zM13,5.8l1.9,1.9L13,9.6zM14.9,16.3L13,18.2v-3.8z",
    "undo" to "M12.5,8C9.85,8 7.45,9 5.6,10.6L2,7v9h9l-3.6,-3.6c1.4,-1.2 3.1,-1.9 5.1,-1.9 3.5,0 6.5,2.3 7.6,5.5l2.4,-.8C21.1,11 17.2,8 12.5,8z",
    "redo" to "M11.5,8c2.65,0 5.05,1 6.9,2.6L22,7v9h-9l3.6,-3.6c-1.4,-1.2 -3.1,-1.9 -5.1,-1.9 -3.5,0 -6.5,2.3 -7.6,5.5l-2.4,-.8C2.9,11 6.8,8 11.5,8z",
    "save" to "M17,3H5a2,2 0 0 0 -2,2v14a2,2 0 0 0 2,2h14a2,2 0 0 0 2,-2V7zM12,19a3,3 0 1 1 0,-6 3,3 0 0 1 0,6zM15,9H5V5h10z",
    "edit" to "M3,17.25V21h3.75L17.8,9.9l-3.75,-3.75zM20.7,7a1,1 0 0 0 0,-1.4l-2.3,-2.3a1,1 0 0 0 -1.4,0l-1.8,1.8 3.75,3.75z",
    "menu" to "M3,6h18v2H3zM3,11h18v2H3zM3,16h18v2H3z",
    "back" to "M15.4,7.4L14,6l-6,6 6,6 1.4,-1.4L10.8,12z",
    "chevron" to "M8.6,16.6L10,18l6,-6 -6,-6 -1.4,1.4 4.6,4.6z",
    "up" to "M7.4,15.4L12,10.8l4.6,4.6L18,14l-6,-6 -6,6z",
    "down" to "M7.4,8.6L12,13.2l4.6,-4.6L18,10l-6,6 -6,-6z",
    "search" to "M15.5,14h-.8l-.3,-.3A6.5,6.5 0 1 0 14,14.4l.3,.3v.8l5,5 1.5,-1.5zM9.5,14a4.5,4.5 0 1 1 0,-9 4.5,4.5 0 0 1 0,9z",
    "more" to "M10,5a2,2 0 1 0 4,0 2,2 0 1 0 -4,0M10,12a2,2 0 1 0 4,0 2,2 0 1 0 -4,0M10,19a2,2 0 1 0 4,0 2,2 0 1 0 -4,0",
    "close" to "M19,6.4L17.6,5 12,10.6 6.4,5 5,6.4 10.6,12 5,17.6 6.4,19 12,13.4 17.6,19 19,17.6 13.4,12z",
    "add" to "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6z",
    "folder" to "M10,4H4a2,2 0 0 0 -2,2v12a2,2 0 0 0 2,2h16a2,2 0 0 0 2,-2V8a2,2 0 0 0 -2,-2h-8z",
    "file" to "M6,2a2,2 0 0 0 -2,2v16a2,2 0 0 0 2,2h12a2,2 0 0 0 2,-2V8l-6,-6zM13,9V3.5L18.5,9z",
    "image" to "M21,19V5a2,2 0 0 0 -2,-2H5a2,2 0 0 0 -2,2v14a2,2 0 0 0 2,2h14a2,2 0 0 0 2,-2zM8.5,13.5l2.5,3 3.5,-4.5 4.5,6H5z",
    "music" to "M12,3v10.6A4,4 0 1 0 14,17V7h4V3z",
    "video" to "M4,4h16a2,2 0 0 1 2,2v12a2,2 0 0 1 -2,2H4a2,2 0 0 1 -2,-2V6a2,2 0 0 1 2,-2zM10,8v8l6,-4z",
    "copy" to "M16,1H4a2,2 0 0 0 -2,2v14h2V3h12zM19,5H8a2,2 0 0 0 -2,2v14a2,2 0 0 0 2,2h11a2,2 0 0 0 2,-2V7a2,2 0 0 0 -2,-2zM19,21H8V7h11z",
    "move" to "M3,11h12l-4,-4 1.4,-1.4L19,12l-6.6,6.4L11,17l4,-4H3z",
    "delete" to "M6,19a2,2 0 0 0 2,2h8a2,2 0 0 0 2,-2V7H6zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14z",
    "share" to "M18,2a3,3 0 1 1 -.1,0zM6,9a3,3 0 1 1 -.1,0zM18,16a3,3 0 1 1 -.1,0zM7,11l10,-6 1,1.6 -10,6zM8,11.4l10,6 -1,1.6 -10,-6z",
    "sort" to "M3,18h6v-2H3zM3,6v2h18V6zM3,13h12v-2H3z",
    "terminal" to "M3,5l7,7 -7,7 -1.4,-1.4L7.2,12 1.6,6.4zM12,17h10v2H12z",
    "paste" to "M8,2h8v4H8zM5,4h1v4h12V4h1a2,2 0 0 1 2,2v14a2,2 0 0 1 -2,2H5a2,2 0 0 1 -2,-2V6a2,2 0 0 1 2,-2z",
    "keyboard" to "M2,5h20v14H2zM5,8v2h2V8zM9,8v2h2V8zM13,8v2h2V8zM17,8v2h2V8zM7,14v2h10v-2z",
    "info" to "M12,2a10,10 0 1 0 0,20a10,10 0 1 0 0,-20zM11,10h2v7h-2zM11,7h2v2h-2z",
    "eye" to "M12,4.5C7,4.5 2.7,7.6 1,12c1.7,4.4 6,7.5 11,7.5s9.3,-3.1 11,-7.5C21.3,7.6 17,4.5 12,4.5zM12,17a5,5 0 1 1 0,-10 5,5 0 0 1 0,10zM12,9a3,3 0 1 0 0,6 3,3 0 0 0 0,-6z",
    "reload" to "M17.65,6.35A8,8 0 1 0 19.73,14h-2.08A6,6 0 1 1 12,6c1.66,0 3.14,0.69 4.22,1.78L13,11h7V4z",
)
private val icons = HashMap<String, ImageVector>()

fun ic(name: String, bold: Boolean = false): ImageVector = icons.getOrPut(if (bold) "$name+" else name) {
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = addPathNodes(PATHS.getValue(name)),
        pathFillType = if (name in setOf("server", "gear", "drive", "bluetooth") || name == "keyboard" || name == "eye" || name == "info") PathFillType.EvenOdd else PathFillType.NonZero,
        fill = SolidColor(Color.Black),
        // Versi tebal: garis luar sewarna isi.
        stroke = if (bold) SolidColor(Color.Black) else null,
        strokeLineWidth = if (bold) .9f else 0f,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}

@Composable
fun IconBtn(icon: String, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick, enabled = enabled) { Icon(ic(icon), label) }
}

@Composable
fun NsTheme(dark: Boolean = isDark(), content: @Composable () -> Unit) {
    val ink = if (dark) Color(0xFFF2F2F2) else Color(0xFF161616)
    val tintSoft = if (dark) Color(0xFF2C2C2C) else Color(0xFFE0E0E0)
    val soft = if (dark) Color(0xFF2A2A2A) else Color(0xFFE6E6E6)
    val muted = if (dark) Color(0xFFABABAB) else Color(0xFF666666)
    val panel = if (dark) Color(0xF71C1C1C) else Color(0xFAFFFFFF)
    val page = if (dark) Color(0xFF0E0E0E) else Color(0xFFF6F6F6)
    val base = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = ink, onPrimary = if (dark) Color(0xFF111111) else Color.White,
        primaryContainer = tintSoft, onPrimaryContainer = ink,
        secondary = muted, onSecondary = page, tertiary = muted,
        background = page, onBackground = ink, surface = page, onSurface = ink,
        surfaceVariant = soft, onSurfaceVariant = muted, surfaceContainerHighest = soft,
        outline = muted, outlineVariant = soft, surfaceTint = Color.Transparent,
    )
    MaterialTheme(
        base.copy(surfaceContainer = panel, surfaceContainerHigh = panel, surfaceContainerLow = panel,
            secondaryContainer = tintSoft, onSecondaryContainer = ink),
        // Teks tombol ditebalkan sebagai penanda bisa ditekan, bukan diwarnai.
        typography = Typography().let { it.copy(labelLarge = it.labelLarge.copy(fontWeight = FontWeight.Bold)) },
        shapes = Shapes(extraSmall = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(32.dp)),
        content = content,
    )
}

/** Lebar menu samping: 75% layar, maksimal 320dp, jadi layar di belakang tetap terlihat. */
@Composable
fun drawerWidth(): Modifier =
    Modifier.width((androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * .75f).coerceAtMost(320f).dp)

@Composable
fun Separator() = HorizontalDivider(Modifier.padding(horizontal = 16.dp))

private fun barIcons(view: android.view.View, darkIcons: Boolean) {
    val window = (view.context as? android.app.Activity)?.window ?: return
    WindowCompat.getInsetsController(window, view).run {
        isAppearanceLightStatusBars = darkIcons
        isAppearanceLightNavigationBars = darkIcons
    }
}

/** Ikon status bar mengikuti tema aplikasi, bukan tema HP. */
@Composable
fun SystemBars(forceDark: Boolean = false) {
    val view = LocalView.current
    val appDark = isDark()
    DisposableEffect(appDark, forceDark) {
        barIcons(view, !(appDark || forceDark))
        onDispose { barIcons(view, !appDark) }
    }
}
