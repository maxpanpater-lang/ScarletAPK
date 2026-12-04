package de.maxgraue.scarlettrecorder

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.log10

internal val Ice = Color(0xFF95BAFF)
internal val Mint = Color(0xFF6DE2C1)
internal val Ruby = Color(0xFFFF5273)
internal val Amber = Color(0xFFFCC47E)
internal val DarkCanvas = Color(0xFF080B13)
internal val Panel = Color(0xFF151C2D)
internal val GlassLine = Color(0xFF98B5F2).copy(alpha = .21f)
internal val Quiet = Color(0xFF9DAFCB)
internal val Bright = Color(0xFFF4F7FF)

@Composable internal fun GlassBackground(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF141E35), DarkCanvas, Color(0xFF0C1120))))) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(Brush.radialGradient(listOf(Color(0xFF315CA1).copy(alpha = .30f), Color.Transparent),
                Offset(size.width * .93f, size.height * .18f), size.width * .65f), size.width * .65f, Offset(size.width * .93f, size.height * .18f))
            drawCircle(Brush.radialGradient(listOf(Color(0xFF672957).copy(alpha = .23f), Color.Transparent),
                Offset(0f, size.height * .7f), size.width * .66f), size.width * .66f, Offset(0f, size.height * .7f))
        }
        content()
    }
}

@Composable internal fun GlassPanel(
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    padding: Int = 16,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(if (highlight) 30.dp else 22.dp)
    val colors = if (highlight) listOf(Color(0xE42A3855), Color(0xD9182339), Color(0xE3131A2C))
    else listOf(Color(0xC2212D46), Color(0xD8161F33))
    Column(
        modifier.background(Brush.verticalGradient(colors), shape).border(1.dp, GlassLine, shape).padding(padding.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content
    )
}

@Composable internal fun Eyebrow(text: String, color: Color = Quiet) =
    Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.65.sp)

@Composable internal fun StatusPill(label: String, color: Color, modifier: Modifier = Modifier) {
    Row(modifier.background(color.copy(alpha = .13f), CircleShape)
        .border(1.dp, color.copy(alpha = .24f), CircleShape)
        .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(6.dp).background(color, CircleShape))
        Text(label, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable internal fun ChannelMeter(name: String, level: Float, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Eyebrow(name)
            Text(if (level > 0) "%.0f dB".format(20 * log10(level)) else "−∞", color = Bright,
                fontSize = 10.sp, fontWeight = FontWeight.Medium)
        }
        val gain = if (level > 0f) ((20 * log10(level) + 60) / 60).coerceIn(0f, 1f) else 0f
        Canvas(Modifier.fillMaxWidth().height(9.dp)) {
            val count = 18
            val gap = 2.dp.toPx()
            val width = (size.width - (count - 1) * gap) / count
            repeat(count) { i ->
                val color = when {
                    (i + 1) / count.toFloat() > gain -> Color(0xFF4A5D80).copy(alpha = .45f)
                    i > 15 -> Ruby
                    i > 12 -> Amber
                    else -> Mint
                }
                drawRoundRect(color, Offset(i * (width + gap), 0f), Size(width, size.height),
                    androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
            }
        }
    }
}

@Composable internal fun Glyph(name: String, tint: Color, modifier: Modifier = Modifier.size(20.dp)) {
    Canvas(modifier) {
        val x = size.width; val y = size.height; val w = 1.65.dp.toPx()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(tint, Offset(x * x1, y * y1), Offset(x * x2, y * y2), w, StrokeCap.Round)
        when (name) {
            "Record" -> {
                listOf(.32f,.63f,.84f,.52f,.29f).forEachIndexed { index, h ->
                    val p = .13f + index * .185f; line(p, (.99f-h)/2, p, (.99f+h)/2)
                }
            }
            "Loops" -> {
                drawArc(tint, -72f, 303f, false, Offset(x*.17f,y*.16f), Size(x*.66f,y*.66f), style=Stroke(w,cap=StrokeCap.Round))
                line(.35f,.2f,.55f,.13f); line(.55f,.13f,.49f,.31f)
            }
            "Mixer" -> {
                listOf(.27f,.5f,.73f).forEachIndexed { i,p ->
                    line(p,.17f,p,.83f); val q = listOf(.39f,.64f,.46f)[i]; line(p-.1f,q,p+.1f,q)
                }
            }
            "Effects" -> {
                line(.5f,.14f,.5f,.86f); line(.14f,.5f,.86f,.5f)
                line(.26f,.26f,.74f,.74f); line(.26f,.74f,.74f,.26f)
            }
            "Library" -> {
                drawRoundRect(tint,Offset(x*.19f,y*.31f),Size(x*.63f,y*.49f),androidx.compose.ui.geometry.CornerRadius(x*.07f),style=Stroke(w))
                line(.27f,.21f,.73f,.21f); line(.36f,.51f,.64f,.51f)
            }
        }
    }
}
