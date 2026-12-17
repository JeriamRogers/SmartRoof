package com.smartroof.iot.ui

import android.app.Application
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.smartroof.iot.data.*
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class WeatherViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = WeatherRepository(app.getSharedPreferences("weather", 0))
    var place by mutableStateOf(repo.location())
        private set
    var week by mutableStateOf(repo.cached())
        private set
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun refresh(force: Boolean = false) {
        if (loading) return
        val saved = week
        if (!force && saved != null && saved.current(System.currentTimeMillis(), LocalDate.now(saved.zone))) return
        loading = true
        viewModelScope.launch {
            try {
                week = repo.fetch(place)
                failed = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally {
                loading = false
            }
        }
    }

    suspend fun search(text: String) = repo.search(text)

    fun select(value: Locality) {
        if (loading) return
        repo.select(value)
        place = value
        week = null
        failed = false
        refresh(true)
    }
}

private val spanish = Locale.forLanguageTag("es-CL")
private val shortDay = DateTimeFormatter.ofPattern("EEE d", spanish)
private val updated = DateTimeFormatter.ofPattern("d MMM · HH:mm", spanish)

@Composable
internal fun WeatherCard(model: WeatherViewModel) {
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(model, choosing) {
        while (!choosing) {
            model.refresh()
            delay(15 * 60_000L)
        }
    }
    if (choosing) LocationDialog(model) { choosing = false }
    var details by remember { mutableStateOf(false) }
    val week = model.week
    val today = week?.let { LocalDate.now(it.zone) }
    val days = week?.days.orEmpty().filter { !it.date.isBefore(today) }
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { details = true }, shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Place, null, Modifier.size(14.dp), tint = colors.primary)
                Text(model.place.name, Modifier.weight(1f).padding(start = 3.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium, color = colors.primary)
                Text(if (model.failed) "Sin actualizar" else "Máx. · Open-Meteo",
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                Icon(Icons.Rounded.ChevronRight, "Ver detalle semanal", Modifier.size(16.dp))
            }
            if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            if (days.isEmpty() && !model.loading) {
                Text("Sin pronóstico · Toca para actualizar", style = MaterialTheme.typography.bodySmall)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                val cell = maxOf(maxWidth / 7, 37.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    days.forEach { day ->
                        val first = day.date == today
                        Surface(Modifier.width(cell), shape = MaterialTheme.shapes.small,
                            color = if (first) colors.primaryContainer else Color.Transparent) {
                            Column(Modifier.padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(if (first) "HOY" else day.date.format(weekday).take(3).uppercase(spanish),
                                    fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold,
                                    color = if (first) colors.onPrimaryContainer else colors.onSurfaceVariant)
                                SkyIcon(day.code)
                                Text("${day.high}°", fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
    if (details) {
        AlertDialog(onDismissRequest = { details = false }, containerColor = colors.surface,
            confirmButton = { TextButton(onClick = { details = false }) { Text("Cerrar") } },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                WeatherDetails(model) { details = false; choosing = true }
            } })
    }
}

private val weekday = DateTimeFormatter.ofPattern("EEE", spanish)

@Composable
private fun SkyIcon(code: Int) {
    if (code == 2 || code in 51..67 || code in 80..82) {
        Box(Modifier.size(21.dp)) {
            if (code == 2) {
                Icon(Icons.Rounded.WbSunny, null, Modifier.align(Alignment.TopEnd).size(14.dp),
                    tint = Color(0xFFF5A623))
            } else {
                Row(Modifier.align(Alignment.BottomCenter)) {
                    repeat(3) {
                        Icon(Icons.Rounded.WaterDrop, null, Modifier.size(5.dp), tint = Color(0xFF358AD4))
                    }
                }
            }
            Icon(Icons.Rounded.Cloud, weatherLabel(code),
                Modifier.align(if (code == 2) Alignment.BottomStart else Alignment.TopCenter).size(18.dp),
                tint = Color(0xFF7295AC))
        }
        return
    }
    val (icon, tint) = when (code) {
        0, 1 -> Icons.Rounded.WbSunny to Color(0xFFF5A623)
        3 -> Icons.Rounded.Cloud to Color(0xFF78909C)
        45, 48 -> Icons.Rounded.BlurOn to MaterialTheme.colorScheme.onSurfaceVariant
        in 71..77, 85, 86 -> Icons.Rounded.AcUnit to Color(0xFF47AFCB)
        95, 96, 99 -> Icons.Rounded.Thunderstorm to Color(0xFF9581D8)
        else -> Icons.Rounded.QuestionMark to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Icon(icon, weatherLabel(code), Modifier.size(21.dp), tint = tint)
}

@Composable
private fun WeatherDetails(model: WeatherViewModel, changePlace: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val uri = LocalUriHandler.current
    Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Pronóstico · 7 días", style = type.titleMedium)
                    Text(model.place.name, color = colors.primary, style = type.bodyMedium)
                }
                TextButton(onClick = changePlace, enabled = !model.loading) { Text("Cambiar") }
            }
            if (model.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (model.failed) {
                Text(if (model.week == null) "Pronóstico no disponible." else "Sin actualizar · Datos guardados",
                    color = colors.error, style = type.bodyMedium)
            }
            model.week?.let { week ->
                val today = LocalDate.now(week.zone)
                val days = week.days.filter { it.date >= today }
                if (days.isEmpty()) Text("El pronóstico guardado ya venció.")
                else {
                    val wet = days.maxByOrNull { it.rain ?: -1 }
                    if (wet?.rain != null && wet.rain >= 50) {
                        Surface(color = colors.primaryContainer, shape = MaterialTheme.shapes.small) {
                            Text("Mayor probabilidad de lluvia · ${wet.date.format(shortDay)} · ${wet.rain}%",
                                Modifier.fillMaxWidth().padding(10.dp), style = type.labelLarge)
                        }
                    }
                    Row(Modifier.padding(vertical = 8.dp)) {
                        Text("Día", Modifier.weight(1f), style = type.labelMedium)
                        Text("Cielo", Modifier.weight(1.65f), style = type.labelMedium)
                        Text("Mín / Máx", Modifier.weight(1.45f), style = type.labelMedium)
                        Text("Lluvia", style = type.labelMedium)
                    }
                    days.forEach { day ->
                        HorizontalDivider(color = colors.outline.copy(alpha = 0.15f))
                        Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (day.date == today) "Hoy" else day.date.format(shortDay),
                                Modifier.weight(1f), style = type.bodySmall, fontWeight = FontWeight.Bold)
                            Text(weatherLabel(day.code), Modifier.weight(1.65f), style = type.bodySmall)
                            Text("${day.low}° / ${day.high}°", Modifier.weight(1.45f), style = type.bodySmall)
                            Text(day.rain?.let { "$it%" } ?: "—", Modifier.width(40.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                color = colors.primary, style = type.labelLarge)
                        }
                    }
                }
                Text("Actualizado el ${Instant.ofEpochMilli(week.fetched).atZone(week.zone).format(updated)}",
                    style = type.labelSmall, color = colors.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { uri.openUri("https://open-meteo.com/") }) { Text("Open-Meteo") }
                TextButton(onClick = { model.refresh(true) }, enabled = !model.loading) {
                    Text(if (model.failed) "Reintentar" else "Actualizar")
                }
            }
        }
    }
}

@Composable
private fun LocationDialog(model: WeatherViewModel, dismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Locality>()) }
    var message by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = dismiss, title = { Text("Ubicación del cultivo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(query, { query = it.take(80); results = emptyList(); message = "" },
                    label = { Text("Localidad de Chile") }, singleLine = true, enabled = !searching)
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message)
                results.forEach { place ->
                    TextButton(onClick = { model.select(place); dismiss() }) {
                        Text("${place.name} · ${place.region}")
                    }
                }
                Text("Localidades de GeoNames", style = MaterialTheme.typography.labelSmall)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancelar") } },
        confirmButton = {
            TextButton(enabled = !searching && query.trim().length >= 2, onClick = {
                searching = true
                scope.launch {
                    try {
                        results = model.search(query)
                        message = if (results.isEmpty()) "Prueba con otra localidad cercana." else ""
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        message = "No se pudo buscar. Revisa la conexión."
                    } finally {
                        searching = false
                    }
                }
            }) { Text("Buscar") }
        })
}
