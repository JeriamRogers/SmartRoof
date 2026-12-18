package com.smartroof.iot.data

import android.os.SystemClock
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TIMEOUT_NOTICE = "Sin confirmación del ESP32. La orden aún podría aplicarse."
private const val HISTORY_LIMIT = 12L
private const val SERVER_CHECK_MS = 15_000L
private const val CONNECTION_TIMEOUT_MS = 20_000L
private const val DEVICE_TIMEOUT_MS = 45_000L
// Wokwi puede tardar varios ciclos en confirmar una orden con la simulación ralentizada.
private const val COMMAND_TIMEOUT_MS = 120_000L

data class CloudSample(
    val temperature: Double, val lux: Int, val rain: Boolean,
    val mode: RoofMode, val angle: Int, val timestamp: Long
)

data class PendingRoofCommand(val mode: RoofMode, val angle: Int, val sentAt: Long, val baseline: Long?) {
    fun matches(sample: CloudSample?) = sample != null && sample.mode == mode &&
        (mode == RoofMode.AUTOMATIC || sample.angle == angle)
}

data class CloudPanel(
    val email: String? = null, val busy: Boolean = false,
    val connected: Boolean = false, val fresh: Boolean = false,
    val sample: CloudSample? = null, val history: List<CloudSample> = emptyList(),
    val pendingCommand: PendingRoofCommand? = null,
    val message: String = ""
) {
    fun offlineSnapshot(cached: CloudSample?, records: List<CloudSample>): CloudPanel {
        if (email == null || connected) return this
        return copy(sample = sample ?: cached, history = history.ifEmpty { records }, fresh = false)
    }

    val previewAngle get() = pendingCommand?.takeIf { it.mode == RoofMode.MANUAL }?.angle ?: sample?.angle

    fun receive(reading: CloudSample): CloudPanel {
        if (reading.timestamp < (sample?.timestamp ?: 0)) return this
        // Una relectura del mismo documento no confirma una orden nueva.
        val confirmed = !busy && pendingCommand != null && pendingCommand.matches(reading) &&
            reading.timestamp > (pendingCommand.baseline ?: 0)
        return copy(sample = reading,
            message = if (message == TIMEOUT_NOTICE && sample != reading) "" else message,
            pendingCommand = if (confirmed) null else pendingCommand)
    }

    fun checkTimeout(now: Long): CloudPanel {
        val order = pendingCommand ?: return this
        if (now - order.sentAt < COMMAND_TIMEOUT_MS) return this
        return copy(busy = false, pendingCommand = null, message = TIMEOUT_NOTICE)
    }

    val canSendCommand get() = email != null && connected && !busy
}

/** La telemetría refleja los documentos confirmados por Firestore. */
class CloudRepository(private val scope: CoroutineScope, private val preferences: android.content.SharedPreferences) {
    private val auth = FirebaseAuth.getInstance()
    private val firestore = FirebaseFirestore.getInstance()
    private val roof = firestore.collection("roof")
    private val stateDocument = roof.document("state")
    private val listeners = mutableListOf<ListenerRegistration>()
    private val panel = MutableStateFlow(CloudPanel(email = auth.currentUser?.email))
    val state = panel.asStateFlow()

    // Firestore comparte caché local entre sesiones. Solo restaurar al último UID autorizado.
    private val cacheKey = "authorizedOperator"
    private fun canRestore() = auth.currentUser?.uid?.let {
        it == preferences.getString(cacheKey, null)
    } == true

    private var generation = 0
    private var monitoring: Job? = null
    private var foreground = false
    private var lastServerContact: Long? = null
    private var lastDeviceUpdate: Long? = null

    fun login(email: String, password: String) {
        if (panel.value.busy) return
        panel.update { it.copy(busy = true, message = "") }
        auth.signInWithEmailAndPassword(email.trim(), password).addOnCompleteListener { result ->
            if (result.isSuccessful) {
                panel.value = CloudPanel(email = auth.currentUser?.email ?: email.trim())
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
        if (monitoring != null || auth.currentUser == null) return
        val epoch = generation
        listeners += stateDocument.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
            if (epoch != generation) return@addSnapshotListener
            if (error != null) {
                reportAccessError(error)
            } else if (snapshot != null && !snapshot.metadata.isFromCache) {
                acceptState(snapshot)
            } else if (snapshot != null && canRestore()) {
                panel.update { it.offlineSnapshot(sample(snapshot), emptyList()) }
            }
        }
        listeners += roof.document("state").collection("history")
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(HISTORY_LIMIT)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (epoch != generation) return@addSnapshotListener
                if (error != null) {
                    reportAccessError(error)
                } else if (snapshot != null && !snapshot.metadata.isFromCache) {
                    panel.update { it.copy(history = snapshot.documents.mapNotNull(::sample)) }
                } else if (snapshot != null && canRestore()) {
                    panel.update { it.offlineSnapshot(null, snapshot.documents.mapNotNull(::sample)) }
                }
            }
        monitoring = scope.launch {
            var lastCheck = SystemClock.elapsedRealtime()
            while (true) {
                delay(1_000)
                val now = SystemClock.elapsedRealtime()
                updateAvailability()
                // Si el ESP32 está apagado, comprueba igualmente si se pueden guardar órdenes.
                if (now - lastCheck >= SERVER_CHECK_MS &&
                    (lastServerContact?.let { now - it >= SERVER_CHECK_MS } ?: true)
                ) {
                    lastCheck = now
                    stateDocument.get(Source.SERVER).addOnCompleteListener { result ->
                        if (epoch != generation) return@addOnCompleteListener
                        if (result.isSuccessful) acceptState(result.result)
                        else reportAccessError(result.exception)
                    }
                }
            }
        }
    }

    private fun sample(document: DocumentSnapshot): CloudSample? {
        return CloudSample(
            temperature = (document.get("temperatureC") as? Number)?.toDouble() ?: return null,
            lux = (document.get("illuminanceLux") as? Number)?.toInt() ?: return null,
            rain = document.get("raining") as? Boolean ?: return null,
            mode = RoofMode.entries.find { it.name == document.get("mode") } ?: return null,
            angle = (document.get("angle") as? Number)?.toInt() ?: return null,
            timestamp = (document.get("timestamp") as? Timestamp)?.toDate()?.time ?: return null
        )
    }

    private fun acceptState(snapshot: DocumentSnapshot) {
        if (!canRestore()) preferences.edit().putString(cacheKey, auth.currentUser?.uid).apply()
        lastServerContact = SystemClock.elapsedRealtime()
        val reading = sample(snapshot)
        val previous = panel.value.sample
        // La hora de captura de Wokwi puede avanzar más despacio que el reloj de Android.
        if (reading != null && previous != null && reading != previous &&
            reading.timestamp >= previous.timestamp
        ) {
            lastDeviceUpdate = lastServerContact
        }
        if (reading != null) panel.update { it.receive(reading) }
        updateAvailability()
    }

    private fun reportAccessError(error: Exception?) {
        if ((error as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            preferences.edit().remove(cacheKey).apply()
            detach()
            panel.update { CloudPanel(email = it.email, message = "Firestore denegó el acceso. Verifica el rol de operador.") }
        }
        updateAvailability()
    }

    private fun updateAvailability() = panel.update { current ->
        val connected = lastServerContact?.let {
            SystemClock.elapsedRealtime() - it < CONNECTION_TIMEOUT_MS
        } ?: false
        val age = current.sample?.let { System.currentTimeMillis() - it.timestamp }
        val recentlyReceived = lastDeviceUpdate?.let {
            SystemClock.elapsedRealtime() - it < DEVICE_TIMEOUT_MS
        } ?: false
        current.checkTimeout(SystemClock.elapsedRealtime()).copy(connected = connected,
            fresh = recentlyReceived || (age != null && age in -5_000L..DEVICE_TIMEOUT_MS))
    }

    fun command(mode: RoofMode, angle: Int) {
        if (!panel.value.canSendCommand) return
        val target = angle.coerceIn(0, 90)
        val order = PendingRoofCommand(mode, target, SystemClock.elapsedRealtime(), panel.value.sample?.timestamp)
        panel.update { it.copy(busy = true, pendingCommand = order, message = "") }
        roof.document("command").set(mapOf("mode" to mode.name, "angle" to target))
            .addOnCompleteListener { result ->
                panel.update { current ->
                    if (current.pendingCommand !== order) current
                    else if (result.isSuccessful) {
                        // Esperar una publicación posterior a la escritura, incluso al repetir el ángulo.
                        current.copy(busy = false, pendingCommand = order.copy(
                            sentAt = SystemClock.elapsedRealtime(), baseline = current.sample?.timestamp
                        ))
                    } else current.copy(busy = false, pendingCommand = null,
                        message = "No se pudo enviar la orden. Comprueba la conexión y el rol.")
                }
            }
    }

    fun detach() {
        generation++
        listeners.forEach { it.remove() }
        listeners.clear()
        monitoring?.cancel()
        monitoring = null
        lastServerContact = null
        lastDeviceUpdate = null
        panel.update { it.copy(connected = false, fresh = false) }
    }

    fun logout() {
        detach()
        preferences.edit().remove(cacheKey).apply()
        auth.signOut()
        panel.value = CloudPanel()
    }
}