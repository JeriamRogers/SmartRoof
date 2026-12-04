package com.smartroof.iot.ui

import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartroof.iot.ui.theme.Aqua
import com.smartroof.iot.ui.theme.Navy
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
internal fun RoofPanel(angle: Int, title: String, value: String, detail: String) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = Navy, contentColor = Color.White) {
        Column(Modifier.padding(20.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = Aqua)
            Text(value, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            PergolaDiagram(angle)
            Text(detail, style = MaterialTheme.typography.labelLarge, color = Color.White)
        }
    }
}

/** Proyección oblicua. Cada lama gira sobre su eje longitudinal al cambiar el ángulo. */
@Composable
private fun PergolaDiagram(angle: Int) {
    val degrees by animateFloatAsState(angle.toFloat(), label = "Apertura")
    Canvas(Modifier.fillMaxWidth().height(116.dp)) {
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
