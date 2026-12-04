package com.smartroof.iot.data

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CloudSample(val temperature: Double, val lux: Int, val rain: Boolean,
    val mode: RoofMode, val angle: Int, val timestamp: Long)
data class CloudPanel(val email: String? = null, val busy: Boolean = false,
    val connected: Boolean = false, val fresh: Boolean = false,
    val sample: CloudSample? = null, val history: List<CloudSample> = emptyList(),
    val message: String = "")

/** Estado confirmado por el dispositivo. Un comando enviado nunca reemplaza la telemetría. */
class CloudRepository(private val scope: CoroutineScope) {
    private val auth = FirebaseAuth.getInstance()
    private val db = FirebaseDatabase.getInstance("https://smartroof-8f5c0-default-rtdb.firebaseio.com")
    private val roof = db.getReference("roof")
    private val listeners = mutableListOf<Pair<Query, ValueEventListener>>()
    private val panel = MutableStateFlow(CloudPanel())
    val state = panel.asStateFlow()
    private var generation = 0
    private var timer: Job? = null
    private var offset = 0L

    init { auth.currentUser?.email?.let { observe(it) } }

    fun login(email: String, password: String) {
        if (panel.value.busy) return
        panel.update { it.copy(busy = true, message = "") }
        auth.signInWithEmailAndPassword(email.trim(), password).addOnCompleteListener { result ->
            if (result.isSuccessful) observe(email.trim())
            else panel.update { it.copy(busy = false, message = "Revisa tus credenciales y la conexión.") }
        }
    }

    private fun listen(query: Query, receive: (DataSnapshot) -> Unit) {
        val epoch = generation
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (epoch == generation) receive(snapshot)
            }
            override fun onCancelled(error: DatabaseError) {
                if (epoch == generation) panel.update { it.copy(fresh = false,
                    message = "Acceso a datos interrumpido. Verifica el rol de operador.") }
            }
        }
        listeners.add(query to listener)
        query.addValueEventListener(listener)
    }

    private fun sample(s: DataSnapshot): CloudSample? {
        val values = s.value as? Map<*, *> ?: return null
        return CloudSample((values["temperatureC"] as? Number)?.toDouble() ?: return null,
            (values["illuminanceLux"] as? Number)?.toInt() ?: return null,
            values["raining"] as? Boolean ?: return null,
            RoofMode.entries.find { it.name == values["mode"] } ?: return null,
            (values["angle"] as? Number)?.toInt() ?: return null,
            (values["timestamp"] as? Number)?.toLong() ?: return null)
    }

    private fun observe(email: String) {
        detach()
        panel.value = CloudPanel(email = email)
        listen(db.getReference(".info/connected")) { s ->
            panel.update { it.copy(connected = s.value == true) }
        }
        listen(db.getReference(".info/serverTimeOffset")) { offset = (it.value as? Number)?.toLong() ?: 0 }
        listen(roof.child("state")) { s ->
            panel.update { it.copy(sample = sample(s)) }
            checkAge()
        }
        listen(roof.child("history").orderByKey().limitToLast(12)) { s ->
            panel.update { it.copy(history = s.children.mapNotNull(::sample).sortedByDescending { row -> row.timestamp }) }
        }
        timer = scope.launch { while (true) { checkAge(); delay(1000) } }
    }

    private fun checkAge() = panel.update {
        val age = it.sample?.let { s -> System.currentTimeMillis() + offset - s.timestamp }
        it.copy(fresh = age != null && age in -5000L..20000L)
    }

    fun command(mode: RoofMode, angle: Int) {
        val p = panel.value
        if (!p.connected || !p.fresh || p.busy) return
        val epoch = generation
        panel.update { it.copy(busy = true, message = "Enviando orden…") }
        roof.child("command").setValue(mapOf("mode" to mode.name, "angle" to angle.coerceIn(0,90)))
            .addOnCompleteListener { task ->
                if (generation == epoch) panel.update { it.copy(busy = false,
                    message = if (task.isSuccessful) "Orden registrada. Consulta el ángulo informado." else "No se pudo registrar la orden.") }
            }
    }

    fun detach() {
        generation++
        listeners.forEach { (q,l) -> q.removeEventListener(l) }
        listeners.clear()
        timer?.cancel()
    }

    fun logout() {
        detach()
        auth.signOut()
        panel.value = CloudPanel()
    }
}
