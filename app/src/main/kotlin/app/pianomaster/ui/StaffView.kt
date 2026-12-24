package app.pianomaster.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import app.pianomaster.R
import app.pianomaster.score.guessTpc
import app.pianomaster.score.spell
import app.pianomaster.score.t

/** 课程和识谱练习用的小五线谱，只画几个音。56 以上用高音谱号，否则用低音谱号。 */
@Composable
fun StaffView(
    midis: List<Int>, modifier: Modifier = Modifier, colors: Map<Int, Color> = emptyMap(), chord: Boolean = false, names: Boolean = false, treble: Boolean? = null,
) {
    val context = LocalContext.current
    val font = remember { ResourcesCompat.getFont(context, R.font.bravura) }
    val measurer = rememberTextMeasurer()
    Canvas(modifier.semantics { contentDescription = t("五线谱") }) {
        val high = treble ?: (midis.isEmpty() || midis.average() > 56)
        val space = size.height / 13f
        val bottom = size.height / 2 + space * 2                       // 最下面一条线
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = space * 4 }
        fun glyph(code: String, x: Float, y: Float, color: Color) { paint.color = color.toArgb(); drawContext.canvas.nativeCanvas.drawText(code, x, y, paint) }

        for (i in 0..4) line(0f, size.width, bottom - i * space, space * 0.11f)
        glyph(if (high) "\uE050" else "\uE062", space * 0.8f, bottom - space * if (high) 1 else 3, Palette.Ink)

        // 音级位置：最下面一条线为 0，每级半个间
        val base = if (high) 4 * 7 + 2 else 2 * 7 + 4                  // E4 / G2
        val start = space * 5.5f
        val gap = if (midis.size <= 1 || chord) 0f else ((size.width - start - space * 2) / midis.size).coerceAtMost(space * 6)
        midis.forEachIndexed { i, m ->
            val s = spell(m, guessTpc(m, 0))
            val step = s.octave * 7 + "CDEFGAB".indexOf(s.step) - base
            val y = bottom - step * space / 2
            val x = if (midis.size == 1 || chord) (start + size.width - space * 2) / 2 else start + gap * i
            val color = colors[m] ?: Palette.Ink
            var ledger = -2
            while (step <= ledger) { line(x - space * 0.45f, x + space * 1.65f, bottom - ledger * space / 2, space * 0.16f); ledger -= 2 }
            ledger = 10
            while (step >= ledger) { line(x - space * 0.45f, x + space * 1.65f, bottom - ledger * space / 2, space * 0.16f); ledger += 2 }
            glyph("\uE0A4", x, y, color)
            if (s.alter != 0) glyph(if (s.alter > 0) "\uE262" else "\uE260", x - space * 1.3f, y, color)
            if (!chord) {
                val up = step < 4
                val sx = if (up) x + space * 1.12f else x + space * 0.06f
                drawLine(color, Offset(sx, y), Offset(sx, if (up) y - space * 3.5f else y + space * 3.5f), space * 0.13f)
            }
            if (names) {
                val t = measurer.measure("${s.step}", TextStyle(color = Palette.Muted, fontSize = 14.sp))
                drawText(t, topLeft = Offset(x + space * 0.6f - t.size.width / 2, size.height - t.size.height))
            }
        }
    }
}

private fun DrawScope.line(x0: Float, x1: Float, y: Float, w: Float) = drawLine(Palette.Muted, Offset(x0, y), Offset(x1, y), w)
