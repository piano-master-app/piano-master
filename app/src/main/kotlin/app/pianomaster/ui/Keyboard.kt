package app.pianomaster.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import app.pianomaster.practice.KeyBoardState
import app.pianomaster.practice.KeyState
import app.pianomaster.score.Hand
import app.pianomaster.score.Naming
import app.pianomaster.score.t

private val BLACK = booleanArrayOf(false, true, false, true, false, false, true, false, true, false, true, false)
/** 手机横放这类很矮的屏幕：琴键变矮、说明收短，把高度留给曲谱。 */
@Composable
fun shortScreen() = LocalConfiguration.current.screenHeightDp < 480

@Composable
fun keyboardHeight() = if (shortScreen()) 116.dp else 168.dp

fun isBlack(midi: Int) = BLACK[midi % 12]

/** 键盘几何：下落音符和键盘共用，保证上下对齐。横坐标以 0..1 表示。 */
class KeyLayout(val range: IntRange) {
    private val whites = range.filter { !isBlack(it) }
    val whiteWidth = 1f / whites.size
    private val whiteIndex = whites.withIndex().associate { (i, m) -> m to i }

    fun left(midi: Int): Float =
        if (!isBlack(midi)) (whiteIndex[midi] ?: 0) * whiteWidth
        else ((whiteIndex[midi - 1] ?: -1) + 1) * whiteWidth - width(midi) * SHIFT[midi % 12]!!

    fun width(midi: Int): Float = if (isBlack(midi)) whiteWidth * 0.6f else whiteWidth

    fun hit(x: Float, y: Float): Int? {
        if (y < BLACK_HEIGHT) range.firstOrNull { isBlack(it) && x >= left(it) && x < left(it) + width(it) }?.let { return it }
        return whites.getOrNull((x / whiteWidth).toInt())
    }

    companion object {
        const val BLACK_HEIGHT = 0.62f
        // 真实琴键上，黑键并不都居中：两边的稍微靠外
        private val SHIFT = mapOf(1 to 0.6f, 3 to 0.4f, 6 to 0.64f, 8 to 0.5f, 10 to 0.36f)

        /** 按曲子音域取整八度，至少 [minKeys] 个键，放不下时用完整的 88 键。 */
        fun fitting(low: Int, high: Int, minKeys: Int = 36): KeyLayout {
            var a = low / 12 * 12
            var b = high / 12 * 12 + 11
            val center = (low + high) / 2f
            while (b - a + 1 < minKeys) if (center - a < b - center) a -= 12 else b += 12
            a = a.coerceAtLeast(21); b = b.coerceAtMost(108)
            return if (b - a + 1 >= 80) KeyLayout(21..108) else KeyLayout(a..b)
        }
    }
}

@Composable
fun PianoKeyboard(
    layout: KeyLayout, state: KeyBoardState, modifier: Modifier = Modifier,
    showNames: Boolean = true, showFingers: Boolean = true, labels: Map<Int, String> = emptyMap(), naming: Naming = Naming.LETTER,
    onDown: ((Int) -> Unit)? = null, onUp: ((Int) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val down by rememberUpdatedState(onDown)
    val up by rememberUpdatedState(onUp)
    val touch = if (onDown == null) Modifier else Modifier.pointerInput(layout) {
        awaitEachGesture {
            val held = HashMap<PointerId, Int>()
            do {
                val event = awaitPointerEvent()
                for (c in event.changes) {
                    val key = if (c.pressed) layout.hit(c.position.x / size.width, c.position.y / size.height) else null
                    val old = held[c.id]
                    if (key != old) {                     // 手指滑到相邻的键也算弹下
                        old?.let { up?.invoke(it); held.remove(c.id) }
                        key?.let { down?.invoke(it); held[c.id] = it }
                    }
                    if (c.changedToUpIgnoreConsumed()) held.remove(c.id)?.let { up?.invoke(it) }
                    c.consume()
                }
            } while (event.changes.any { it.pressed })
            held.values.forEach { up?.invoke(it) }
        }
    }
    Canvas(modifier.then(touch).semantics { contentDescription = t("钢琴键盘") }) {
        state.version
        drawRect(Color(0xFF15181F))
        for (m in layout.range) if (!isBlack(m)) key(m, layout, state, measurer, showNames, showFingers, labels, naming)
        for (m in layout.range) if (isBlack(m)) key(m, layout, state, measurer, showNames, showFingers, labels, naming)
        drawRect(Color(0xFF8C1D2B), size = Size(size.width, 2.5f * density))      // 键盘顶端的红绒条
    }
}

private fun DrawScope.key(
    m: Int, layout: KeyLayout, state: KeyBoardState, measurer: TextMeasurer, names: Boolean, fingers: Boolean, labels: Map<Int, String>, naming: Naming,
) {
    val black = isBlack(m)
    val x = layout.left(m) * size.width
    val w = layout.width(m) * size.width
    val h = if (black) size.height * KeyLayout.BLACK_HEIGHT else size.height
    val gap = if (black) 0f else 0.6f * density
    val base = if (black) Color(0xFF22252E) else Color(0xFFFDFCF9)
    val hint = state.hints[m]
    val hintColor = hint?.let { if (it.hand == Hand.RIGHT) Fixed.Right else Fixed.Left }
    val active = when (state.keys[m]) {
        KeyState.NONE -> null
        KeyState.USER -> Color(0xFF8A93A8)
        KeyState.OK -> Fixed.Ok
        KeyState.BAD -> Fixed.Bad
        KeyState.AUTO_RIGHT -> Fixed.Right
        KeyState.AUTO_LEFT -> Fixed.Left
    }
    val fill = when {
        active != null -> active
        hintColor != null -> lerp(base, hintColor, if (black) 0.75f else 0.42f)
        else -> base
    }
    val r = CornerRadius((if (black) 3f else 4f) * density)
    drawRoundRect(fill, Offset(x + gap, -r.y), Size(w - gap * 2, h + r.y - (if (active != null) 0f else 2f * density)), r)
    if (black && active == null) drawRoundRect(Color.White.copy(alpha = 0.10f), Offset(x + w * 0.14f, 0f), Size(w * 0.72f, h * 0.88f), r)

    val label = labels[m] ?: if (fingers) hint?.shownFinger else null
    if (label != null) {
        val color = if (black || active != null) Color.White else Fixed.Ink
        val t = measurer.measure(label, TextStyle(color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold))
        if (t.size.width < w * 1.6f) drawText(t, topLeft = Offset(x + (w - t.size.width) / 2, h - t.size.height * (if (black) 1.4f else 2.3f)))
    }
    if (!black && names && (w > 20 * density || m % 12 == 0)) {
        // 八度编号对初学者没有用处，只把中央 C 单独标出来
        val style = TextStyle(color = if (active != null) Color.White else Color(0xFF9A978E), fontSize = if (w > 26 * density) 12.sp else 9.sp)
        val full = if (m == 60 && naming == Naming.LETTER) measurer.measure(t("中央C"), style) else null
        val t = full?.takeIf { it.size.width <= w } ?: measurer.measure(naming.of(m), style)
        drawText(t, topLeft = Offset(x + (w - t.size.width) / 2, h - t.size.height - 6 * density))
    }
}

@Composable
fun rememberLayout(low: Int, high: Int, minKeys: Int = 36) = remember(low, high, minKeys) { KeyLayout.fitting(low, high, minKeys) }
