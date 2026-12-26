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
    val Slate = Color(0xFF8A8A8A)
}

/** Satu warna untuk semua folder. */
val FolderColor = Accent.Amber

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
fun surfaceColor(): Color = if (isDark()) Color(0xFF1A1A1A) else Color.White

@Composable
fun Modifier.elevatedCard(shape: Shape): Modifier {
    val dark = isDark()
    return shadow(if (dark) 0.dp else 6.dp, shape, ambientColor = Color(0x22000000), spotColor = Color(0x33000000))
        .clip(shape).background(surfaceColor())
        .border(1.dp, if (dark) Color.White.copy(.08f) else Color(0x0F000000), shape)
}

/** Warna tiap kategori, sama di beranda dan analisis. */
fun categoryColor(name: String): Color = when (name) {
    "Gambar" -> Accent.Green
    "Video" -> Accent.Red
    "Audio" -> Accent.Orange
    "Dokumen" -> Accent.Blue
    "APK" -> Accent.Teal
    "Arsip" -> Accent.Amber
    "Lainnya" -> Accent.Violet
    else -> Accent.Slate
}

/** Grafik donat; setiap bagian yang ada isinya selalu terlihat. */
@Composable
fun DonutChart(values: List<Long>, colors: List<Color>, title: String, subtitle: String, modifier: Modifier = Modifier) {
    val track = Accent.Slate.copy(.16f)
    Box(modifier.size(200.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 26.dp.toPx()
            val arc = Size(size.width - stroke, size.height - stroke)
            val at = Offset(stroke / 2, stroke / 2)
            drawArc(track, 0f, 360f, false, at, arc, style = Stroke(stroke))
            // Irisan kecil diberi lebar minimum, sisanya dibagi ke irisan besar sesuai ukurannya.
            val total = values.sum().toFloat()
            if (total <= 0f) return@Canvas
            val min = 6f
            val small = values.map { it > 0 && it / total * 360f < min }
            val rest = values.filterIndexed { i, _ -> !small[i] }.sum().toFloat()
            val room = 360f - small.count { it } * min
            var start = -90f
            values.forEachIndexed { i, v ->
                if (v <= 0) return@forEachIndexed
                val sweep = if (small[i]) min else v / rest * room
                drawArc(colors[i], start, (sweep - 2f).coerceAtLeast(1f), false, at, arc, style = Stroke(stroke))
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(subtitle, fontSize = 12.sp, color = Accent.Slate)
        }
    }
}
