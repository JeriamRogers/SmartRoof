package com.smartroof.iot.data

import kotlinx.coroutines.flow.StateFlow

enum class RoofMode { AUTOMATIC, MANUAL }
enum class LinkState { CONNECTING, ONLINE, OFFLINE }

data class Conditions(val temperatureC: Double, val illuminanceLux: Int, val raining: Boolean)

data class RoofState(
    val link: LinkState = LinkState.CONNECTING,
    val conditions: Conditions? = null,
    val mode: RoofMode = RoofMode.AUTOMATIC,
    val angle: Int = 0
) {
    val acceptsManualCommands get() = link == LinkState.ONLINE && mode == RoofMode.MANUAL
}

/** Frontera con el dispositivo. Una implementación para ESP32 podrá publicar el mismo estado.
 * observeDevice mantiene la conexión durante la sesión y admite cancelación estructurada.
 * angle se expresa desde la posición cerrada (0°) hasta la apertura completa (90°).
 */
interface RoofRepository {
    val state: StateFlow<RoofState>
    suspend fun observeDevice()
    fun selectMode(mode: RoofMode)
    fun setAngle(degrees: Int)
}
