package com.smartroof.iot.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartroof.iot.data.*
import com.smartroof.iot.ui.theme.SmartRoofTheme
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

class CloudViewModel : ViewModel() {
    val repository = CloudRepository(viewModelScope)
    override fun onCleared() = repository.detach()
}

class CloudActivity : ComponentActivity() {
    private lateinit var repository: CloudRepository

    override fun onStart() {
        super.onStart()
        repository.setForeground(true)
    }

    override fun onStop() {
        repository.setForeground(false)
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        repository = ViewModelProvider(this)[CloudViewModel::class.java].repository
        setContent { SmartRoofTheme { CloudScreen(repository) { finish() } } }
    }
}

@Composable
private fun CloudScreen(repo: CloudRepository, back: () -> Unit) {
    val p by repo.state.collectAsStateWithLifecycle()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BrandBar { TextButton(onClick = back) { Text("Volver") } }
            val operatorEmail = p.email
            if (operatorEmail == null) {
                var email by rememberSaveable { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                Heading("Acceso de operador")
                OutlinedTextField(email, { email = it }, label = { Text("Correo") }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("Contraseña") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                Button(onClick = { repo.login(email, password); password = "" },
                    enabled = !p.busy && email.isNotBlank() && password.isNotEmpty()) { Text("Conectar a Firebase") }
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
                Text("Últimas lecturas", style = MaterialTheme.typography.titleMedium)
                p.history.forEach { r ->
                    Text("${DateFormat.getDateTimeInstance().format(Date(r.timestamp))} · ${r.angle}° · ${r.temperature} °C · ${r.lux} lx · ${if (r.rain) "Lluvia" else "Seco"}")
                }
                TextButton(onClick = repo::logout) { Text("Cerrar sesión de operador") }
            }
            if (p.message.isNotEmpty()) Text(p.message)
        }
    }
}
