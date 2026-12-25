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
import kotlinx.coroutines.launch

class BarItem(val icon: String, val label: String, val enabled: Boolean = true, val onClick: () -> Unit)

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
    val lensX = remember { Animatable(0f) }
    var hover by remember { mutableIntStateOf(-1) }
    var pressed by remember { mutableStateOf(false) }
    val press by animateFloatAsState(if (pressed) 1f else 0f, spring(.55f, 500f), label = "tekan")

    BoxWithConstraints(modifier.fillMaxWidth().height(64.dp).pointerInput(items.size) {
        val pad = 4.dp.toPx()
        awaitEachGesture {
            val count = current.size
            val slot = (size.width - pad * 2) / count
            fun center(x: Float) = (x - pad).coerceIn(slot / 2, slot * count - slot / 2)
            fun index(x: Float) = ((x - pad) / slot).toInt().coerceIn(0, count - 1)

            val down = awaitFirstDown()
            down.consume()
            val start = center(down.position.x)
            hover = index(down.position.x)
            pressed = true
            scope.launch { lensX.snapTo(start) }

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
                    val target = center(p.x)
                    scope.launch { lensX.animateTo(target, spring(.7f, 900f)) }
                }
            } finally {
                pressed = false
                hover = -1
            }
            if (chosen >= 0) {
                scope.launch { lensX.animateTo(slot * (chosen + .5f), spring(.7f, 900f)) }
                current.getOrNull(chosen)?.takeIf { it.enabled }?.onClick?.invoke()
            }
        }
    }) {
        val slot = (maxWidth - 8.dp) / items.size
        val slotPx = with(LocalDensity.current) { slot.toPx() }

        // Badan kaca: blur, pantulan atas-bawah, dan tepi berkilau.
        Box(Modifier.matchParentSize()
            .graphicsLayer { scaleX = 1f + .02f * press; scaleY = 1f + .05f * press }
            // Bayangan membuat kaca tetap terlihat di atas latar putih.
            .shadow(12.dp, CircleShape, ambientColor = Color(0x44303A5C), spotColor = Color(0x66303A5C))
            .clip(CircleShape)
            .then(if (Opts.lowEnd) Modifier.background(if (dark) Color(0xE61C1C1E) else Color(0xDDF1F3F9))
            else Modifier.hazeEffect(haze, HazeStyle(backgroundColor = if (dark) Color(0xFF121212) else Color(0xFFF7F7F9),
                tint = HazeTint(Color.White.copy(alpha = if (dark) .07f else .30f)),
                blurRadius = 24.dp, noiseFactor = .02f)))
            .background(Brush.verticalGradient(
                0f to Color.White.copy(if (dark) .14f else .55f),
                .45f to Color.Transparent,
                1f to Color.White.copy(if (dark) .07f else .25f)))
            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(.70f), Color.White.copy(.06f),
                Color.White.copy(.40f))), CircleShape)
            .border(.5.dp, Color.Black.copy(if (dark) 0f else .10f), CircleShape))

        // Kapsul diam di belakang tab aktif.
        if (selected >= 0) Box(Modifier.padding(4.dp).offset(x = slot * selected).width(slot).fillMaxHeight()
            .alpha(1f - press.coerceIn(0f, 1f)).clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Accent.Blue.copy(.08f), Accent.Blue.copy(.18f))))
            .border(1.dp, Color.White.copy(if (dark) .25f else .80f), CircleShape))

        // Garis pemisah tipis antar tombol.
        for (i in 1 until items.size) Box(Modifier.align(Alignment.CenterStart)
            .offset(x = 4.dp + slot * i).width(1.dp).height(32.dp)
            .background(Color.Gray.copy(.22f)))

        // Lensa: muncul saat ditekan, melar mengikuti kecepatan geser.
        Box(Modifier.padding(4.dp).width(slot).fillMaxHeight()
            .graphicsLayer {
                val stretch = (abs(lensX.velocity) / 5000f).coerceAtMost(.3f)
                translationX = lensX.value - slotPx / 2
                scaleX = (1f + .10f * press) * (1f + stretch)
                scaleY = (1f + .16f * press) * (1f - stretch * .5f)
                alpha = press.coerceIn(0f, 1f)
            }
            .clip(CircleShape)
            .background(Brush.verticalGradient(
                if (dark) listOf(Color.White.copy(.26f), Color.White.copy(.08f), Color.White.copy(.18f))
                else listOf(Color.Black.copy(.04f), Color.Black.copy(.10f), Color.Black.copy(.05f))))
            .border(1.5.dp, Brush.sweepGradient(listOf(Color.White.copy(.9f), Color(0x668FE3FF),
                Color.White.copy(.15f), Color(0x66FFB3DA), Color.White.copy(.9f))), CircleShape))

        Row(Modifier.fillMaxSize().padding(4.dp)) {
            items.forEachIndexed { i, item ->
                val zoom by animateFloatAsState(if (hover == i && item.enabled) 1.2f else 1f,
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
                    val tint = if (i == selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface.copy(.82f)
                    Icon(ic(item.icon), null, tint = tint)
                    Text(item.label, color = tint, fontSize = 11.sp, maxLines = 1,
                        fontWeight = if (i == selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
    }
}
