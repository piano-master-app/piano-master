package app.pianomaster.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import app.pianomaster.R
import app.pianomaster.score.content.Picture
import app.pianomaster.score.t

private val Skin = Color(0xFFF4E2CE)
private val Ink = Fixed.Ink

/** 课程插图，全部现画，不依赖图片素材。 */
@Composable
fun LessonPicture(p: Picture, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val context = LocalContext.current
    val font = remember { ResourcesCompat.getFont(context, R.font.bravura) }
    val label = when (p) {
        Picture.POSTURE -> t("坐姿示意图"); Picture.HAND_SHAPE -> t("手型示意图"); Picture.RIGHT_FINGERS -> t("右手手指编号"); Picture.LEFT_FINGERS -> t("左手手指编号")
        Picture.BOTH_HANDS -> t("双手手指编号"); Picture.GRAND_STAFF -> t("大谱表"); else -> t("音符时值图")
    }
    if (p == Picture.GRAND_STAFF) {
        // 五线谱跟随主题，底色也跟随
        Column(modifier.clip(MaterialTheme.shapes.large).background(Palette.Card).padding(20.dp).semantics { contentDescription = label }) {
            Text(t("右手"), color = Palette.Right, fontWeight = FontWeight.Bold)
            StaffView(listOf(60, 64, 67), Modifier.fillMaxWidth().height(150.dp), treble = true)
            Text(t("左手"), color = Palette.Left, fontWeight = FontWeight.Bold)
            StaffView(listOf(48, 52, 55), Modifier.fillMaxWidth().height(150.dp), treble = false)
        }
        return
    }
    // 图里的颜色是固定的，画在浅色纸面上，深色主题下也看得清
    Canvas(modifier.clip(MaterialTheme.shapes.large).background(Fixed.Paper).padding(16.dp).semantics { contentDescription = label }) {
        when (p) {
            Picture.RIGHT_FINGERS -> hand(center(0.95f), false, measurer)
            Picture.LEFT_FINGERS -> hand(center(0.95f), true, measurer)
            Picture.BOTH_HANDS -> {
                val w = minOf(size.width / 2.1f, size.height * 0.92f)
                val y = (size.height - w * 1.02f) / 2
                hand(Rect(Offset(size.width / 2 - w * 1.03f, y), Size(w, w)), true, measurer)
                hand(Rect(Offset(size.width / 2 + w * 0.03f, y), Size(w, w)), false, measurer)
            }
            Picture.HAND_SHAPE -> handShape(center(1.35f), measurer)
            Picture.POSTURE -> posture(center(1.25f), measurer)
            else -> values(p, measurer, font)
        }
    }
}

/** 在画布中央取宽高比为 [ratio] 的最大区域。 */
private fun DrawScope.center(ratio: Float): Rect {
    val w = minOf(size.width, size.height * ratio)
    val h = w / ratio
    return Rect(Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h))
}

private fun DrawScope.label(m: TextMeasurer, text: String, at: Offset, color: Color = Fixed.Muted, bold: Boolean = false, centered: Boolean = true, sp: Int = 15) {
    val t = m.measure(text, TextStyle(color = color, fontSize = sp.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium))
    drawText(t, topLeft = Offset(if (centered) at.x - t.size.width / 2 else at.x, at.y - t.size.height / 2))
}

/** 俯视的手，手指用圆头粗线画，指尖标编号。 */
private fun DrawScope.hand(r: Rect, left: Boolean, m: TextMeasurer) {
    fun at(x: Float, y: Float) = Offset(r.left + r.width * (if (left) 1 - x else x), r.top + r.height * y)
    val u = r.width
    // 起点、指尖、粗细：依次为拇指到小指
    val fingers = listOf(
        Triple(at(.34f, .72f), at(.11f, .50f), .125f), Triple(at(.37f, .52f), at(.31f, .20f), .112f), Triple(at(.505f, .50f), at(.50f, .11f), .116f),
        Triple(at(.635f, .52f), at(.68f, .17f), .110f), Triple(at(.755f, .58f), at(.865f, .32f), .096f),
    )
    val palm = Path().apply {
        val a = at(.29f, .52f); val b = at(.80f, .92f)
        addRoundRect(androidx.compose.ui.geometry.RoundRect(minOf(a.x, b.x), a.y, maxOf(a.x, b.x), b.y, CornerRadius(u * .15f)))
    }
    val o = u * .012f
    fingers.forEach { (a, b, t) -> drawLine(Ink, a, b, u * t + o * 2, StrokeCap.Round) }
    drawPath(palm, Ink, style = Stroke(o * 2, join = StrokeJoin.Round))
    fingers.forEach { (a, b, t) -> drawLine(Skin, a, b, u * t, StrokeCap.Round) }
    drawPath(palm, Skin)
    val color = if (left) Fixed.Left else Fixed.Right
    fingers.forEachIndexed { i, (_, b, _) -> drawCircle(color, u * .058f, b); label(m, "${i + 1}", b, Color.White, true, sp = 18) }
    label(m, if (left) t("左手") else t("右手"), at(.545f, .74f), Ink, true, sp = 18)
}

/** 侧面看手型：手指弯曲，手心像握着球，手腕放平。 */
private fun DrawScope.handShape(r: Rect, m: TextMeasurer) {
    fun at(x: Float, y: Float) = Offset(r.left + r.width * x, r.top + r.height * y)
    val u = r.height
    drawRoundRect(Color.White, at(.06f, .80f), Size(r.width * .88f, u * .10f), CornerRadius(u * .02f))
    drawRoundRect(Ink, at(.06f, .80f), Size(r.width * .88f, u * .10f), CornerRadius(u * .02f), style = Stroke(u * .010f))
    val arm = Path().apply { moveTo(at(.97f, .47f).x, at(.97f, .47f).y); lineTo(at(.70f, .46f).x, at(.70f, .46f).y); lineTo(at(.54f, .40f).x, at(.54f, .40f).y) }
    val finger = Path().apply {
        moveTo(at(.54f, .40f).x, at(.54f, .40f).y)
        cubicTo(at(.42f, .30f).x, at(.42f, .30f).y, at(.29f, .38f).x, at(.29f, .38f).y, at(.265f, .73f).x, at(.265f, .73f).y)
    }
    val thumb = Path().apply { moveTo(at(.60f, .52f).x, at(.60f, .52f).y); quadraticTo(at(.52f, .66f).x, at(.52f, .66f).y, at(.42f, .74f).x, at(.42f, .74f).y) }
    listOf(arm to .17f, finger to .095f, thumb to .085f).let { parts ->
        parts.forEach { (p, t) -> drawPath(p, Ink, style = Stroke(u * (t + .022f), cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        parts.forEach { (p, t) -> drawPath(p, Skin, style = Stroke(u * t, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    }
    val dash = PathEffect.dashPathEffect(floatArrayOf(u * .025f, u * .02f))
    drawCircle(Fixed.Amber, u * .115f, at(.435f, .575f), style = Stroke(u * .012f, pathEffect = dash))
    label(m, t("球"), at(.435f, .575f), Color(0xFF8A5A12), true)
    drawLine(Fixed.Ok, at(.62f, .345f), at(.97f, .345f), u * .012f, pathEffect = dash)
    label(m, t("手腕放平"), at(.80f, .27f), Fixed.Ok, true)
    label(m, t("指尖触键"), at(.14f, .68f), Fixed.Right, true)
}

/** 侧面看坐姿。 */
private fun DrawScope.posture(r: Rect, m: TextMeasurer) {
    fun at(x: Float, y: Float) = Offset(r.left + r.width * x, r.top + r.height * y)
    val u = r.height
    fun limb(color: Color, t: Float, p: List<Offset>) {
        val path = Path().apply { moveTo(p[0].x, p[0].y); p.drop(1).forEach { lineTo(it.x, it.y) } }
        drawPath(path, color, style = Stroke(u * t, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    // 琴
    drawRoundRect(Ink, at(.03f, .34f), Size(r.width * .15f, u * .60f), CornerRadius(u * .02f))
    drawRoundRect(Ink, at(.16f, .545f), Size(r.width * .19f, u * .05f), CornerRadius(u * .01f))
    drawRect(Color.White, at(.185f, .53f), Size(r.width * .16f, u * .022f))
    // 琴凳
    drawRoundRect(Color(0xFFB08A5B), at(.575f, .672f), Size(r.width * .24f, u * .045f), CornerRadius(u * .02f))
    limb(Color(0xFFB08A5B), .022f, listOf(at(.61f, .72f), at(.60f, .94f))); limb(Color(0xFFB08A5B), .022f, listOf(at(.785f, .72f), at(.795f, .94f)))
    // 人：腿、躯干、头、手臂
    val cloth = Color(0xFF5B79B8)
    limb(Color(0xFF3B4663), .085f, listOf(at(.645f, .64f), at(.445f, .66f), at(.455f, .90f))); limb(Ink, .045f, listOf(at(.455f, .925f), at(.385f, .93f)))
    limb(cloth, .12f, listOf(at(.645f, .61f), at(.63f, .33f)))
    limb(Skin, .05f, listOf(at(.625f, .27f), at(.622f, .21f)))
    drawCircle(Skin, u * .075f, at(.62f, .165f)); drawCircle(Ink, u * .075f, at(.62f, .165f), style = Stroke(u * .010f))
    limb(cloth.copy(red = .26f, green = .37f, blue = .62f), .058f, listOf(at(.63f, .33f), at(.585f, .515f))); limb(Skin, .042f, listOf(at(.585f, .515f), at(.33f, .505f)))
    val dash = PathEffect.dashPathEffect(floatArrayOf(u * .022f, u * .018f))
    drawLine(Fixed.Ok, at(.20f, .515f), at(.93f, .515f), u * .008f, pathEffect = dash)
    label(m, t("手肘和琴键同高"), at(.86f, .465f), Fixed.Ok, true)
    label(m, t("背挺直"), at(.79f, .33f), Fixed.Right, true)
    label(m, t("只坐前半部分"), at(.91f, .69f), Fixed.Right, true)
    label(m, t("双脚平放"), at(.30f, .87f), Fixed.Right, true)
}

/** 时值：左边音符，右边用色块表示占几拍。 */
private fun DrawScope.values(p: Picture, m: TextMeasurer, font: android.graphics.Typeface?) {
    val rows: List<Triple<String, String, Float>> = when (p) {
        Picture.EIGHTHS -> listOf(Triple("\uE1D5", t("四分音符"), 1f), Triple("\uE1D7", t("八分音符"), .5f), Triple("\uE1D7", "", .5f))
        Picture.DOTTED -> listOf(Triple("\uE1D5\u2009\uE1E7", t("附点四分音符"), 1.5f), Triple("\uE1D7", t("八分音符"), .5f))
        else -> listOf(Triple("\uE1D5", t("四分音符"), 1f), Triple("\uE1D3", t("二分音符"), 2f), Triple("\uE1D2", t("全音符"), 4f))
    }
    val beats = if (p == Picture.NOTE_VALUES) 4 else 2
    // 行高有上限，行数少时不会把音符放得过大
    val h = minOf(size.height / (rows.size + 1), size.width * .2f)
    val top = (size.height - h * (rows.size + 1)) / 2
    val x0 = size.width * .42f
    val unit = (size.width * .55f) / beats
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = h * .85f; color = Ink.toArgb() }
    for (b in 0 until beats) label(m, listOf(t("一‖数拍子"), t("二‖数拍子"), t("三‖数拍子"), t("四‖数拍子"))[b], Offset(x0 + unit * (b + if (beats == 2) .25f else .5f), top + h * .35f), Ink, true)
    if (beats == 2) for (b in 0 until 2) label(m, t("和‖数拍子"), Offset(x0 + unit * (b + .75f), top + h * .35f), Fixed.Muted, true)
    var start = 0f
    rows.forEachIndexed { i, (g, name, len) ->
        val y = top + h * (i + 1.25f)
        drawContext.canvas.nativeCanvas.drawText(g, size.width * .05f, y + h * .28f, paint)
        if (name.isNotEmpty()) label(m, name, Offset(size.width * .19f, y), Ink, centered = false)
        // 时值图里各行从头比较长短；八分音符和附点按实际先后摆放
        val at = when { p == Picture.NOTE_VALUES || (p == Picture.EIGHTHS && i == 0) -> 0f; p == Picture.EIGHTHS -> (i - 1) * .5f; else -> start }
        drawRoundRect(Fixed.Right, Offset(x0 + unit * at + 2, y - h * .2f), Size(unit * len - 4, h * .4f), CornerRadius(h * .1f))
        start += len
    }
    for (b in 0..beats) drawLine(Fixed.Line, Offset(x0 + unit * b, top + h * .7f), Offset(x0 + unit * b, top + h * (rows.size + .85f)), 1.dp.toPx())
}
