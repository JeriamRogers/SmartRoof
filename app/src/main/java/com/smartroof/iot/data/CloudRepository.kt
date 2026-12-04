package com.smartroof.iot.data

import android.os.SystemClock
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val DATABASE_URL = "https://smartroof-8f5c0-default-rtdb.firebaseio.com"
private const val REFRESH_INTERVAL_MS = 5_000L
private const val DEVICE_TIMEOUT_MS = 45_000L
private const val HTTP_TIMEOUT_MS = 4_000

data class CloudSample(val temperature: Double, val lux: Int, val rain: Boolean,
    val mode: RoofMode, val angle: Int, val timestamp: Long)
data class CloudPanel(val email: String? = null, val busy: Boolean = false,
    val connected: Boolean = false, val fresh: Boolean = false,
    val sample: CloudSample? = null, val history: List<CloudSample> = emptyList(),
    val message: String = "") {
    val canSendCommand get() = email != null && connected && !busy
}

/** El estado mostrado proviene de Firebase. Enviar una orden no modifica la telemetría local. */
class CloudRepository(private val scope: CoroutineScope) {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseDatabase.getInstance(DATABASE_URL)
    private val roof = db.getReference("roof")
    private val listeners = mutableListOf<Pair<Query, ValueEventListener>>()
    private val panel = MutableStateFlow(CloudPanel(email = auth.currentUser?.email))
    val state = panel.asStateFlow()
    private var generation = 0
    private var refresh: Job? = null
    private var clock: Job? = null
    private var foreground = false
    private var socketConnected = false
    private var lastHttpSuccess: Long? = null
    private var serverOffset = 0L
    private var historyTimestamp: Long? = null

    fun login(email: String, password: String) {
        if (panel.value.busy) return
        panel.update { it.copy(busy = true, message = "") }
        auth.signInWithEmailAndPassword(email.trim(), password).addOnCompleteListener { result ->
            if (result.isSuccessful) {
                panel.value = CloudPanel(email = email.trim())
                if (foreground) startMonitoring()
            } else {
                panel.update { it.copy(busy = false, message = "Revisa tus credenciales y la conexión.") }
            }
        }
    }

    fun setForeground(active: Boolean) {
        foreground = active
        if (active) startMonitoring() else detach()
    }

    private fun startMonitoring() {
        if (refresh != null || auth.currentUser == null) return
        val epoch = generation
        listen(db.getReference(".info/connected")) {
            socketConnected = it.value == true
            updateAvailability()
        }
        listen(db.getReference(".info/serverTimeOffset")) {
            serverOffset = (it.value as? Number)?.toLong() ?: 0
            updateAvailability()
        }
        listen(roof.child("state")) { acceptSample(sample(it.value as? Map<*, *>)) }
        listen(roof.child("history").orderByKey().limitToLast(12)) { snapshot ->
            val readings = snapshot.children.mapNotNull { sample(it.value as? Map<*, *>) }
            acceptHistory(readings)
        }
            // Consulta el servidor si la conexión del SDK deja de entregar cambios.
        refresh = scope.launch {
            while (true) {
                try {
                    val token = idToken()
                    val response = request(token, "state")
                    if (epoch != generation) return@launch
                    response.serverTime?.let { serverOffset = it - System.currentTimeMillis() }
                    lastHttpSuccess = SystemClock.elapsedRealtime()
                    val reading = sample(response.json?.toMap())
                    acceptSample(reading)
                    val timestamp = panel.value.sample?.timestamp
                    if (timestamp != historyTimestamp || panel.value.history.isEmpty()) {
                        val history = request(token, "history", "orderBy=%22%24key%22&limitToLast=12").json
                        if (epoch != generation) return@launch
                        acceptHistory(history?.keys()?.asSequence()?.mapNotNull { key ->
                            sample(history.optJSONObject(key)?.toMap())
                        }?.toList().orEmpty())
                        historyTimestamp = timestamp
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (epoch != generation) return@launch
                    updateAvailability()
                }
                delay(REFRESH_INTERVAL_MS)
            }
        }
        clock = scope.launch {
            while (true) {
                updateAvailability()
                delay(1_000)
            }
        }
    }

    private fun listen(query: Query, receive: (DataSnapshot) -> Unit) {
        val epoch = generation
        val callback = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (epoch == generation) receive(snapshot)
            }

            override fun onCancelled(error: DatabaseError) {
                if (epoch == generation && error.code == DatabaseError.PERMISSION_DENIED) {
                    panel.update { it.copy(message = "Firebase denegó el acceso. Verifica el rol de operador.") }
                }
            }
        }
        listeners.add(query to callback)
        query.addValueEventListener(callback)
    }

    private fun sample(values: Map<*, *>?): CloudSample? {
        values ?: return null
        return CloudSample((values["temperatureC"] as? Number)?.toDouble() ?: return null,
            (values["illuminanceLux"] as? Number)?.toInt() ?: return null,
            values["raining"] as? Boolean ?: return null,
            RoofMode.entries.find { it.name == values["mode"] } ?: return null,
            (values["angle"] as? Number)?.toInt() ?: return null,
            (values["timestamp"] as? Number)?.toLong() ?: return null)
    }

    private fun JSONObject.toMap(): Map<String, Any> = keys().asSequence().associateWith { get(it) }

    private fun acceptSample(reading: CloudSample?) {
        panel.update { current ->
            if (reading != null && reading.timestamp >= (current.sample?.timestamp ?: 0)) {
                current.copy(sample = reading)
            } else current
        }
        updateAvailability()
    }

    private fun acceptHistory(readings: List<CloudSample>) {
        panel.update { current ->
            if ((readings.maxOfOrNull { it.timestamp } ?: 0) >=
                (current.history.firstOrNull()?.timestamp ?: 0)) {
                current.copy(history = readings.sortedByDescending { it.timestamp })
            } else current
        }
    }

    private fun updateAvailability() = panel.update { current ->
        val httpConnected = lastHttpSuccess?.let {
            SystemClock.elapsedRealtime() - it < 15_000L
        } ?: false
        val age = current.sample?.let { System.currentTimeMillis() + serverOffset - it.timestamp }
        current.copy(connected = socketConnected || httpConnected,
            fresh = age != null && age in -5_000L..DEVICE_TIMEOUT_MS)
    }

    fun command(mode: RoofMode, angle: Int) {
        val current = panel.value
        if (!current.canSendCommand) return
        val epoch = generation
        panel.update { it.copy(busy = true, message = "Enviando orden…") }
        scope.launch {
            val message = try {
                val body = JSONObject().put("mode", mode.name).put("angle", angle.coerceIn(0, 90))
                request(idToken(), "command", body = body)
                "Orden guardada en Firebase. Wokwi la aplicará cuando la reciba."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                "No se pudo confirmar la orden. Comprueba la conexión."
            }
            if (generation == epoch) panel.update { it.copy(busy = false, message = message) }
        }
    }

    private suspend fun idToken(): String = suspendCancellableCoroutine { continuation ->
        val user = auth.currentUser
        if (user == null) {
            continuation.resumeWithException(IOException("Sesión cerrada"))
        } else {
            user.getIdToken(false).addOnCompleteListener { result ->
                if (!continuation.isActive) return@addOnCompleteListener
                val token = if (result.isSuccessful) result.result.token else null
                if (token == null) continuation.resumeWithException(IOException("Sin token de Firebase"))
                else continuation.resume(token)
            }
        }
    }

    private data class CloudResponse(val json: JSONObject?, val serverTime: Long?)

    private suspend fun request(token: String, path: String, query: String = "", body: JSONObject? = null)
        : CloudResponse = withContext(Dispatchers.IO) {
        val suffix = if (query.isEmpty()) "" else "&$query"
        val connection = URL("$DATABASE_URL/roof/$path.json?auth=$token$suffix")
            .openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = HTTP_TIMEOUT_MS
            connection.readTimeout = HTTP_TIMEOUT_MS
            connection.useCaches = false
            if (body != null) {
                connection.requestMethod = "PUT"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            if (connection.responseCode !in 200..299) throw IOException("Firebase rechazó la solicitud")
            val payload = connection.inputStream.bufferedReader().use { it.readText() }
            CloudResponse(if (payload.trim() == "null") null else JSONObject(payload),
                connection.getHeaderFieldDate("Date", 0).takeIf { it > 0 })
        } finally {
            connection.disconnect()
        }
    }

    fun detach() {
        generation++
        listeners.forEach { (query, listener) -> query.removeEventListener(listener) }
        listeners.clear()
        refresh?.cancel()
        refresh = null
        clock?.cancel()
        clock = null
        socketConnected = false
        lastHttpSuccess = null
        panel.update { it.copy(connected = false, busy = if (it.email == null) it.busy else false) }
    }

    fun logout() {
        detach()
        auth.signOut()
        historyTimestamp = null
        panel.value = CloudPanel()
    }
}
