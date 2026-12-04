package com.smartroof.iot.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.smartroof.iot.data.LinkState
import com.smartroof.iot.data.RoofMode
import com.smartroof.iot.data.RoofState
import java.text.NumberFormat
import java.util.Locale

internal fun modeName(mode: RoofMode) =
    if (mode == RoofMode.MANUAL) "Modo manual" else "Modo automático"

@Composable
internal fun DashboardScreen(alias: String, state: RoofState, onControl: () -> Unit, onLogout: () -> Unit) {
    BrandBar { TextButton(onClick = onLogout) { Text("Cerrar sesión") } }
    Heading("Panel de la pérgola")
    Text("Operador · $alias", color = MaterialTheme.colorScheme.onSurfaceVariant)
    RoofPreview(state)
    Button(onClick = onControl, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text("Controlar techo")
    }

    Text(if (state.link == LinkState.OFFLINE) "Última lectura recibida" else "Sensores del simulador",
        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    val data = state.conditions
    val number = NumberFormat.getNumberInstance(Locale.forLanguageTag("es-CL"))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Reading("Temperatura", data?.let { "${number.format(it.temperatureC)} °C" } ?: "—", Modifier.weight(1f))
        Reading("Luminosidad", data?.let { "${number.format(it.illuminanceLux)} lx" } ?: "—", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Reading("Lluvia", when (data?.raining) { true -> "Sí"; false -> "No"; null -> "—" }, Modifier.weight(1f))
        Reading("Conexión simulada", linkName(state.link), Modifier.weight(1f))
    }
}

internal fun linkName(link: LinkState) = when (link) {
    LinkState.CONNECTING -> "Conectando"
    LinkState.ONLINE -> "En línea"
    LinkState.OFFLINE -> "Sin conexión"
}

@Composable
private fun Reading(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}
