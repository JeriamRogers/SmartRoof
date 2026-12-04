package com.smartroof.iot.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smartroof.iot.data.RoofState

private enum class Destination { DASHBOARD, CONTROL }

@Composable
fun SmartRoofApp(model: SmartRoofViewModel) {
    val operator by model.session.collectAsStateWithLifecycle()
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
            val alias = operator
            if (alias == null) {
                ScreenColumn { LoginScreen(model::signIn) }
            } else {
                val roof by model.roof.collectAsStateWithLifecycle()
                var destination by rememberSaveable(alias) { mutableStateOf(Destination.DASHBOARD) }
                BackHandler(enabled = destination == Destination.CONTROL) {
                    destination = Destination.DASHBOARD
                }
                key(destination) {
                    ScreenColumn {
                        when (destination) {
                            Destination.DASHBOARD -> DashboardScreen(alias, roof,
                                onControl = { destination = Destination.CONTROL }, onLogout = model::signOut)
                            Destination.CONTROL -> ControlScreen(roof, model::selectMode, model::setAngle,
                                onBack = { destination = Destination.DASHBOARD })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content
    )
}

@Composable
internal fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
}

@Composable
internal fun BrandBar(action: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text("SmartRoof", style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary)
        action()
    }
}

@Composable
internal fun RoofPreview(state: RoofState) {
    RoofPanel(angle = state.angle, title = "Inclinación de las aletas",
        value = "${state.angle}°", detail = modeName(state.mode),
        raining = state.conditions?.raining == true,
        temperatureC = state.conditions?.temperatureC)
}
