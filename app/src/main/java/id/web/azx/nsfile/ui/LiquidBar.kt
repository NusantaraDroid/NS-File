package id.web.azx.nsfile.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class BarItem(val icon: String, val label: String, val enabled: Boolean = true, val onClick: () -> Unit)

/**
 * Posisi lensa navigasi (satuan: nomor tombol), dipakai bersama semua halaman supaya
 * perpindahan antarhalaman meluncur mulus, tidak loncat.
 */
private val navLens = Animatable(0f)

/**
 * Bar kaca cair: tekan lalu geser, lensa mengikuti jari.
 * Aksi baru dijalankan saat jari dilepas, pada tombol di bawah jari.
 * Geser jauh ke atas/bawah lalu lepas = batal.
 */
@Composable
fun LiquidBar(items: List<BarItem>, haze: HazeState, modifier: Modifier = Modifier, selected: Int = -1) {
    val dark = isDark()
    val current by rememberUpdatedState(items)
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val ownLens = remember { Animatable(0f) }
    val lens = if (selected >= 0) navLens else ownLens
    val at by remember(lens) { derivedStateOf { lens.value.roundToInt() } }
    LaunchedEffect(selected) {
        if (selected >= 0) navLens.animateTo(selected.toFloat(), spring(.72f, 260f))
    }
    var hover by remember { mutableIntStateOf(-1) }
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (pressed) 1f else 0f, spring(.55f, 500f), label = "tekan")

    BoxWithConstraints(modifier.fillMaxWidth().height(64.dp).pointerInput(items.size, selected) {
        val pad = 4.dp.toPx()
        awaitEachGesture {
            val count = current.size
            val slot = (size.width - pad * 2) / count
            fun position(x: Float) = ((x - pad) / slot - .5f).coerceIn(0f, count - 1f)
            fun index(x: Float) = ((x - pad) / slot).toInt().coerceIn(0, count - 1)

            val down = awaitFirstDown()
            down.consume()
            hover = index(down.position.x)
            pressed = true
            scope.launch {
                if (selected < 0) lens.snapTo(position(down.position.x))
                else lens.animateTo(position(down.position.x), spring(.75f, 600f))
            }

            var chosen = -1
            try {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val p = change.position
                    val over = if (p.y > -size.height && p.y < size.height * 2) index(p.x) else -1
                    if (!change.pressed) {
                        if (change.changedToUp()) chosen = over
                        change.consume()
                        break
                    }
                    change.consume()
                    if (over != hover) {
                        hover = over
                        if (over >= 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    val target = position(p.x)
                    scope.launch { lens.animateTo(target, spring(.7f, 900f)) }
                }
            } finally {
                pressed = false
                hover = -1
            }
            // Aksi di halaman yang sama (atau batal): lensa kembali ke tab aktif.
            // Kalau pindah halaman, animasi halaman baru yang mengambil alih.
            scope.launch {
                if (chosen >= 0) lens.animateTo(chosen.toFloat(), spring(.75f, 500f))
                if (selected >= 0 && chosen != selected) {
                    if (chosen >= 0) delay(120)
                    lens.animateTo(selected.toFloat(), spring(.72f, 260f))
                }
            }
            if (chosen >= 0) current.getOrNull(chosen)?.takeIf { it.enabled }?.onClick?.invoke()
        }
    }) {
        val slot = (maxWidth - 8.dp) / items.size
        val slotPx = with(LocalDensity.current) { slot.toPx() }

        // Badan kaca: blur, pantulan atas-bawah, dan tepi berkilau.
        Box(Modifier.matchParentSize()
            .graphicsLayer { scaleX = 1f + .02f * press; scaleY = 1f + .05f * press }
            // Bayangan membuat kaca tetap terlihat di atas latar putih.
            .shadow(12.dp, CircleShape, ambientColor = Color(0x44000000), spotColor = Color(0x66000000))
            .clip(CircleShape)
            .then(if (!Opts.blur) Modifier.background(if (dark) Color(0xE61E1E1E) else Color(0xDDF4F4F4))
            else Modifier.hazeEffect(haze, HazeStyle(backgroundColor = if (dark) Color(0xFF121212) else Color(0xFFF7F7F7),
                tint = HazeTint(Color.White.copy(alpha = if (dark) .07f else .30f)),
                blurRadius = 24.dp, noiseFactor = .02f)))
            .background(Brush.verticalGradient(
                0f to Color.White.copy(if (dark) .14f else .55f),
                .45f to Color.Transparent,
                1f to Color.White.copy(if (dark) .07f else .25f)))
            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.70f), Color.White.copy(.06f),
                Color.White.copy(.40f))), CircleShape)
            .border(.5.dp, Color.Black.copy(if (dark) 0f else .10f), CircleShape))

        // Garis pemisah tipis antar tombol.
        for (i in 1 until items.size) Box(Modifier.align(Alignment.CenterStart)
            .offset(x = 4.dp + slot * i).width(1.dp).height(32.dp)
            .background(Color.Gray.copy(.22f)))

        // Lensa: diam di tab aktif, membesar saat ditekan, melar saat meluncur.
        Box(Modifier.padding(4.dp).width(slot).fillMaxHeight()
            .graphicsLayer {
                val stretch = (abs(lens.velocity) * slotPx / 5000f).coerceAtMost(.3f)
                translationX = lens.value * slotPx
                scaleX = (1f + .10f * press) * (1f + stretch)
                scaleY = (1f + .16f * press) * (1f - stretch * .5f)
                alpha = if (selected >= 0) 1f else press.coerceIn(0f, 1f)
            }
            .clip(CircleShape)
            .background(Brush.verticalGradient(
                if (dark) listOf(Color.White.copy(.22f), Color.White.copy(.08f), Color.White.copy(.16f))
                else listOf(Color.Black.copy(.04f), Color.Black.copy(.09f), Color.Black.copy(.05f))))
            .border(1.5.dp, Brush.linearGradient(listOf(Color.White.copy(if (dark) .55f else .95f),
                Color.White.copy(.10f), Color.White.copy(if (dark) .35f else .75f))), CircleShape))

        // Tombol yang sedang dikenai kaca: ikon dan teks menebal.
        val focus = if (pressed) hover else if (selected >= 0) at else -1
        Row(Modifier.fillMaxSize().padding(4.dp)) {
            items.forEachIndexed { i, item ->
                val bold = focus == i && item.enabled
                val zoom by animateFloatAsState(if (bold && pressed) 1.18f else if (bold) 1.06f else 1f,
                    spring(.5f, 500f), label = "ikon")
                Column(Modifier.weight(1f).fillMaxHeight()
                    .graphicsLayer { scaleX = zoom; scaleY = zoom }
                    .alpha(if (item.enabled) 1f else .38f)
                    .semantics(mergeDescendants = true) {
                        role = Role.Button
                        if (!item.enabled) disabled()
                        onClick { if (item.enabled) item.onClick(); true }
                    },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    val tint = MaterialTheme.colorScheme.onSurface.copy(if (bold) 1f else .72f)
                    Icon(ic(item.icon, bold), null, tint = tint)
                    Text(item.label, color = tint, fontSize = 11.sp, maxLines = 1, softWrap = false,
                        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}
