package com.smartroof.iot.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartroof.iot.data.LinkState
import com.smartroof.iot.data.RoofMode
import com.smartroof.iot.data.RoofState
import kotlin.math.roundToInt

@Composable
internal fun ControlScreen(state: RoofState, selectMode: (RoofMode) -> Unit, setAngle: (Int) -> Unit,
    onBack: () -> Unit) {
    BrandBar { TextButton(onClick = onBack) { Text("Volver al panel") } }
    Heading("Control del techo")
    RoofPreview(state)
    Text("Modo de operación", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (mode in RoofMode.entries) {
            FilterChip(selected = mode == state.mode, onClick = { selectMode(mode) },
                enabled = state.link == LinkState.ONLINE,
                label = { Text(if (mode == RoofMode.MANUAL) "Manual" else "Automático") })
        }
    }
    Text(when {
        state.link != LinkState.ONLINE -> "${linkName(state.link)} · Controles en pausa."
        state.mode == RoofMode.AUTOMATIC -> "Con lluvia se cierra. Con luz intensa se inclina a 25° y con luz moderada a 65°."
        else -> "Ajusta la inclinación de las aletas."
    }, color = MaterialTheme.colorScheme.onSurfaceVariant)

    Text("Apertura", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    Slider(value = state.angle.toFloat(), onValueChange = { setAngle(it.roundToInt()) },
        valueRange = 0f..90f, steps = 89, enabled = state.acceptsManualCommands,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Inclinación en grados" })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("0° · Cerrado", style = MaterialTheme.typography.labelLarge)
        Text("90° · Abierto", style = MaterialTheme.typography.labelLarge)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { setAngle(0) }, enabled = state.acceptsManualCommands,
            modifier = Modifier.weight(1f)) { Text("Cerrar") }
        Button(onClick = { setAngle(90) }, enabled = state.acceptsManualCommands,
            modifier = Modifier.weight(1f)) { Text("Abrir") }
    }
}
