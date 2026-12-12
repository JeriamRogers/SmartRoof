package com.smartroof.iot.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartroof.iot.data.*
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

class CloudViewModel : ViewModel() {
    val repository = CloudRepository(viewModelScope)
    override fun onCleared() = repository.detach()
}

@Composable
internal fun CloudScreen(repo: CloudRepository) {
    val p by repo.state.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
            BrandBar {
                if (p.email != null) {
                    TextButton(onClick = repo::logout) { Text("Cerrar sesión") }
                }
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val operatorEmail = p.email
                if (operatorEmail == null) {
                    LoginScreen(p.busy, repo::login)
                } else {
                    Heading("Control del techo")
                    val accountName = operatorEmail.substringBefore('@')
                    val operatorLabel = when {
                        accountName.equals("operador-a", ignoreCase = true) ||
                            accountName.startsWith("operador-a-", ignoreCase = true) -> "Operador A"
                        accountName.equals("operador-b", ignoreCase = true) ||
                            accountName.startsWith("operador-b-", ignoreCase = true) -> "Operador B"
                        else -> "Operador"
                    }
                    Text(operatorLabel, style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                    Text(when { !p.connected -> "Sin conexión a Firebase"; !p.fresh -> "Sin lecturas recientes del ESP32"; else -> "ESP32 en línea" })
                    val s = p.sample
                    if (s != null) {
                        RoofPanel(
                            angle = s.angle, title = "Ángulo informado", value = "${s.angle}°",
                            detail = modeName(s.mode),
                            raining = p.connected && p.fresh && s.rain,
                            temperatureC = s.temperature.takeIf { p.connected && p.fresh }
                        )
                        Text("${s.temperature} °C  ·  ${s.lux} lx  ·  Lluvia: ${if (s.rain) "sí" else "no"}")
                    } else {
                        Text("Todavía no hay un ángulo informado por Wokwi.")
                    }
                    if (p.connected && !p.fresh) {
                        Text("Puedes enviar órdenes. Wokwi las aplicará cuando consulte Firebase.")
                    }
                    var requestedAngle by rememberSaveable { mutableStateOf<Int?>(null) }
                    val target = requestedAngle ?: s?.angle ?: 0
                    Slider(
                        value = target.toFloat(),
                        onValueChange = { requestedAngle = it.roundToInt() },
                        valueRange = 0f..90f,
                        steps = 89,
                        enabled = p.canSendCommand
                    )
                    Button(onClick = { repo.command(RoofMode.MANUAL, target) },
                        enabled = p.canSendCommand) { Text("Aplicar manual · $target°") }
                    OutlinedButton(onClick = { repo.command(RoofMode.AUTOMATIC, s?.angle ?: 0) },
                        enabled = p.canSendCommand) { Text("Activar automático") }
                    Text("Historial de mediciones", style = MaterialTheme.typography.titleMedium)
                    if (p.history.isEmpty()) {
                        Text("Aún no hay mediciones históricas disponibles.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    p.history.forEach { r ->
                        Text("${DateFormat.getDateTimeInstance().format(Date(r.timestamp))} · ${r.angle}° · ${r.temperature} °C · ${r.lux} lx · ${if (r.rain) "Lluvia" else "Seco"}")
                    }
                }
                if (p.message.isNotEmpty()) Text(p.message)
            }
        }
    }
}
