package id.web.azx.nsfile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*

/** Warna aksen yang lembut, dipakai seragam di semua layar. */
object Accent {
    val Blue = Color(0xFF2F62F5)
    val Violet = Color(0xFF8268EE)
    val Green = Color(0xFF2FBE6A)
    val Orange = Color(0xFFFA8C32)
    val Red = Color(0xFFEF4B4B)
    val Amber = Color(0xFFF5B521)
    val Teal = Color(0xFF17AFC2)
    val Slate = Color(0xFF8289A0)
    val all = listOf(Blue, Violet, Green, Orange, Red, Amber, Teal, Slate)
}

private val FOLDERS = listOf(Accent.Blue, Accent.Violet, Accent.Green, Accent.Amber, Accent.Orange)

/** Warna folder tetap untuk nama yang sama. */
fun folderColor(name: String): Color = FOLDERS[Math.floorMod(name.lowercase().hashCode(), FOLDERS.size)]

/** Folder dua lapis: punggung berwarna pekat, sampul depan lebih terang. */
@Composable
fun FolderGlyph(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val r = CornerRadius(w * .11f)
        drawRoundRect(color, Offset(w * .06f, h * .13f), Size(w * .46f, h * .28f), r)
        drawRoundRect(color, Offset(w * .06f, h * .23f), Size(w * .88f, h * .63f), r)
        drawRoundRect(lerp(color, Color.White, .32f), Offset(w * .06f, h * .37f), Size(w * .88f, h * .49f), r)
    }
}

/** Permukaan kartu: putih dengan bayangan tipis, atau abu gelap pada tema gelap. */
@Composable
fun surfaceColor(): Color = if (isDark()) Color(0xFF17191F) else Color.White

@Composable
fun Modifier.elevatedCard(shape: Shape): Modifier {
    val dark = isDark()
    return shadow(if (dark) 0.dp else 6.dp, shape, ambientColor = Color(0x22303A5C), spotColor = Color(0x33303A5C))
        .clip(shape).background(surfaceColor())
        .border(1.dp, if (dark) Color.White.copy(.08f) else Color(0x0F1B2440), shape)
}

/** Grafik donat dengan ujung bulat; bagian kosong dilewati. */
@Composable
fun DonutChart(values: List<Long>, title: String, subtitle: String, modifier: Modifier = Modifier) {
    val track = Accent.Slate.copy(.16f)
    Box(modifier.size(200.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 26.dp.toPx()
            val arc = Size(size.width - stroke, size.height - stroke)
            val at = Offset(stroke / 2, stroke / 2)
            drawArc(track, 0f, 360f, false, at, arc, style = Stroke(stroke))
            val total = values.sum().toFloat()
            if (total <= 0f) return@Canvas
            val cap = Math.toDegrees((stroke / arc.width).toDouble()).toFloat()
            var start = -90f
            values.forEachIndexed { i, v ->
                val sweep = v / total * 360f
                // Irisan yang terlalu kecil cukup terwakili di keterangan.
                if (sweep > cap * 2) drawArc(Accent.all[i % Accent.all.size], start + cap, sweep - cap * 2, false,
                    at, arc, style = Stroke(stroke, cap = StrokeCap.Round))
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, fontSize = 12.sp, color = Accent.Slate)
        }
    }
}
