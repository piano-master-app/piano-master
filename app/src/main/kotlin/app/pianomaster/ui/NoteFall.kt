package app.pianomaster.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import app.pianomaster.practice.PracticeController
import app.pianomaster.score.Hand

/** 下落音符。音符落到底边的时刻就是该按下的时刻。 */
@Composable
fun NoteFall(c: PracticeController, layout: KeyLayout, modifier: Modifier = Modifier, showFingers: Boolean = true) {
    var position by remember(c) { mutableDoubleStateOf(c.position) }
    LaunchedEffect(c) { while (true) withFrameNanos { position = c.position } }
    val notes = remember(c) { c.timeline.notes.sortedBy { it.startMs } }
    val longest = remember(c) { notes.maxOfOrNull { it.endMs - it.startMs } ?: 0.0 }
    val measurer = rememberTextMeasurer(cacheSize = 16)
    Canvas(modifier.clipToBounds()) {
        drawRect(Color(0xFF1B2130))
        // 速度越慢，同样高度容纳的曲谱时间越短，看起来下落速度保持一致
        val window = 3600.0 * c.speed.coerceIn(0.4, 1.0)
        val scale = size.height / window
        for (m in layout.range) if (m % 12 == 0 || m % 12 == 5) {
            val x = layout.left(m) * size.width
            drawLine(Color.White.copy(alpha = if (m % 12 == 0) 0.12f else 0.05f), Offset(x, 0f), Offset(x, size.height), density)
        }
        for (pm in c.timeline.measures) {
            if (pm.startMs < position - 50 || pm.startMs > position + window) continue
            val y = (size.height - (pm.startMs - position) * scale).toFloat()
            drawLine(Color.White.copy(alpha = 0.22f), Offset(0f, y), Offset(size.width, y), density)
            val t = measurer.measure("${pm.written.number}", TextStyle(color = Color.White.copy(alpha = 0.45f), fontSize = 11.sp))
            drawText(t, topLeft = Offset(6 * density, y - t.size.height - 2 * density))
        }
        var i = notes.binarySearchBy(position - longest) { it.startMs }.let { if (it < 0) -it - 1 else it }
        while (i < notes.size) {
            val n = notes[i++]
            if (n.startMs > position + window) break
            if (n.endMs < position) continue
            val black = isBlack(n.midi)
            val x = layout.left(n.midi) * size.width
            val w = layout.width(n.midi) * size.width
            val bottom = (size.height - (n.startMs - position) * scale).toFloat()
            val top = (size.height - (n.endMs - position) * scale).toFloat() + 2 * density
            val active = n.hand in c.hands
            var color = if (n.hand == Hand.RIGHT) Palette.Right else Palette.Left
            if (black) color = Color(color.red * 0.78f, color.green * 0.78f, color.blue * 0.78f)
            val h = (bottom - top).coerceAtLeast(6 * density)
            val inset = if (black) 0f else w * 0.06f
            drawRoundRect(color.copy(alpha = if (active) 1f else 0.35f), Offset(x + inset, bottom - h), Size(w - inset * 2, h), CornerRadius(5 * density))
            val finger = n.shownFinger
            if (showFingers && finger != null && h > 20 * density) {
                val t = measurer.measure(finger, TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold))
                if (t.size.width < w) drawText(t, topLeft = Offset(x + (w - t.size.width) / 2, bottom - t.size.height - 3 * density))
            }
        }
    }
}
