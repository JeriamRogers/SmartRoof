package com.smartroof.iot.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartroof.iot.ui.theme.Aqua
import com.smartroof.iot.ui.theme.Navy
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
internal fun RoofPanel(
    angle: Int,
    title: String,
    value: String,
    detail: String,
    raining: Boolean = false,
    temperatureC: Double? = null
) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = Navy, contentColor = Color.White) {
        Column(Modifier.padding(20.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = Aqua)
            Text(value, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Box(Modifier.fillMaxWidth().height(138.dp)) {
                PergolaDiagram(angle, Modifier.matchParentSize())
                if (raining || (temperatureC != null && temperatureC >= HOT_TEMPERATURE_C)) {
                    RoofWeather(raining, Modifier.matchParentSize())
                }
            }
            Text(detail, style = MaterialTheme.typography.labelLarge, color = Color.White)
        }
    }
}

/** Proyección oblicua. Cada lama gira sobre su eje longitudinal al cambiar el ángulo. */
@Composable
private fun PergolaDiagram(angle: Int, modifier: Modifier) {
    val degrees by animateFloatAsState(angle.toFloat(), label = "Apertura")
    Canvas(modifier) {
        val scale = min(size.width / 308f, size.height / 144f)
        fun point(x: Float, depth: Float, height: Float = 0f) = Offset(
            center.x + (x + depth * 0.62f - 146f) * scale,
            center.y + (x * 0.14f - depth * 0.72f - height * 0.30f + 20f) * scale
        )
        val frame = Color(0xFF7FA6B2)
        val length = 220f
        val depth = 114f
        for (x in listOf(0f, length)) {
            for (z in listOf(0f, depth)) {
                drawLine(frame.copy(alpha = 0.65f), point(x, z), point(x, z, -60f), scale * 2f)
            }
        }
        drawLine(frame, point(0f, depth), point(length, depth), scale * 2f)
        val radians = Math.toRadians(degrees.toDouble())
        val halfStep = depth / 20f
        val halfWidth = cos(radians).toFloat() * halfStep
        val rise = sin(radians).toFloat() * halfStep
        for (i in 9 downTo 0) {
            val axis = (2 * i + 1) * halfStep
            val rear = point(0f, axis + halfWidth, rise)
            val rearEnd = point(length, axis + halfWidth, rise)
            val frontEnd = point(length, axis - halfWidth, -rise)
            val front = point(0f, axis - halfWidth, -rise)
            val blade = Path().apply {
                moveTo(rear.x, rear.y)
                lineTo(rearEnd.x, rearEnd.y)
                lineTo(frontEnd.x, frontEnd.y)
                lineTo(front.x, front.y)
                close()
            }
            drawPath(blade, Color(0xFF328B90))
            drawLine(Aqua, rear, rearEnd, scale * 1.3f)
            drawLine(Navy, front, frontEnd, scale)
        }
        drawLine(frame, point(0f, 0f), point(0f, depth), scale * 2.5f)
        drawLine(frame, point(length, 0f), point(length, depth), scale * 2.5f)
        drawLine(frame, point(0f, 0f), point(length, 0f), scale * 3f)
    }
}

private const val HOT_TEMPERATURE_C = 30.0
private val RainBlue = Color(0xFF93DAFF)
private val SunGold = Color(0xFFFFCD66)

@Composable
private fun RoofWeather(raining: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "Clima sobre el techo")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(if (raining) 850 else 3200, easing = LinearEasing)
        ),
        label = if (raining) "Caída de gotas" else "Pulso del sol"
    )
    Canvas(modifier.semantics { contentDescription = if (raining) "Lluvia sobre el techo" else "Día caluroso" }) {
        val scale = min(size.width / 308f, size.height / 144f)
        if (raining) {
            for (index in 0 until 13) {
                val progress = (phase + index * 0.37f) % 1f
                val x = center.x + (index * 19f - 112f - 12f * progress) * scale
                val bottom = center.y + (index * 2.2f - 25f) * scale
                val y = bottom - (1f - progress) * 45f * scale
                val opacity = min(progress * 7f, (1f - progress) * 7f).coerceAtMost(0.85f)
                drawLine(
                    color = RainBlue.copy(alpha = opacity),
                    start = Offset(x, y),
                    end = Offset(x - 3f * scale, y + 9f * scale),
                    strokeWidth = 2f * scale,
                    cap = StrokeCap.Round
                )
            }
        } else {
            val pulse = (1f + cos(phase * 2f * PI.toFloat())) / 2f
            val sunCenter = center + Offset(77f * scale, -49f * scale)
            drawCircle(SunGold.copy(alpha = 0.10f + 0.10f * pulse), (20f + 4f * pulse) * scale, sunCenter)
            drawCircle(SunGold, 10f * scale, sunCenter)
            for (index in 0 until 8) {
                val direction = index * PI / 4
                val ray = Offset(cos(direction).toFloat(), sin(direction).toFloat()) * scale
                drawLine(SunGold, sunCenter + ray * 14f, sunCenter + ray * (18f + 2f * pulse),
                    strokeWidth = 2f * scale, cap = StrokeCap.Round)
            }
        }
    }
}
