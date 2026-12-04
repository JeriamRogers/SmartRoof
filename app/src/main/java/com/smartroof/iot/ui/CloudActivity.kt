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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val repository = ViewModelProvider(this)[CloudViewModel::class.java].repository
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
            if (p.email == null) {
                var email by rememberSaveable { mutableStateOf("") }
                var password by remember { mutableStateOf("") }
                Heading("Acceso de operador")
                OutlinedTextField(email, { email = it }, label = { Text("Correo") }, singleLine = true)
                OutlinedTextField(password, { password = it }, label = { Text("Contraseña") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                Button(onClick = { repo.login(email, password); password = "" },
                    enabled = !p.busy && email.isNotBlank() && password.isNotEmpty()) { Text("Conectar a Firebase") }
            } else {
                Heading("Pérgola conectada")
                Text(when { !p.connected -> "Sin conexión a Firebase"; !p.fresh -> "Esperando al ESP32"; else -> "ESP32 en línea" })
                val s = p.sample
                if (s != null) {
                    RoofPanel(s.angle, "Ángulo informado", "${s.angle}°", modeName(s.mode))
                    Text("${s.temperature} °C  ·  ${s.lux} lx  ·  Lluvia: ${if (s.rain) "sí" else "no"}")
                    var target by rememberSaveable { mutableIntStateOf(s.angle) }
                    val enabled = p.connected && p.fresh && !p.busy
                    Slider(value = target.toFloat(), onValueChange = { target = it.roundToInt() },
                        valueRange = 0f..90f, steps = 89, enabled = enabled)
                    Button(onClick = { repo.command(RoofMode.MANUAL,target) }, enabled = enabled) { Text("Aplicar manual · $target°") }
                    OutlinedButton(onClick = { repo.command(RoofMode.AUTOMATIC,s.angle) }, enabled = enabled) { Text("Activar automático") }
                }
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
