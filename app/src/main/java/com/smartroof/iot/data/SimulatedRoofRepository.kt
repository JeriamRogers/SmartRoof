package com.smartroof.iot.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Secuencia repetible para demostrar los sensores, la pérdida de enlace y la recuperación. */
class SimulatedRoofRepository : RoofRepository {
    private val readings = listOf(
        Conditions(22.4, 12500, false),
        Conditions(25.8, 32000, false),
        Conditions(27.1, 48000, false),
        Conditions(21.6, 7400, true),
        Conditions(20.9, 5800, true),
        null,
        Conditions(22.0, 9200, false)
    )
    private val current = MutableStateFlow(RoofState())
    override val state = current.asStateFlow()

    override suspend fun observeDevice() {
        current.value = RoofState()
        try {
            delay(700)
            while (true) {
                for (reading in readings) {
                    current.update { previous ->
                        if (reading == null) previous.copy(link = LinkState.OFFLINE)
                        else previous.copy(link = LinkState.ONLINE, conditions = reading).applyAutomaticMode()
                    }
                    delay(5000)
                }
            }
        } finally {
            current.update { it.copy(link = LinkState.OFFLINE) }
        }
    }

    override fun selectMode(mode: RoofMode) {
        current.update {
            if (it.link == LinkState.ONLINE) it.copy(mode = mode).applyAutomaticMode() else it
        }
    }

    override fun setAngle(degrees: Int) {
        current.update {
            if (it.acceptsManualCommands) it.copy(angle = degrees.coerceIn(0, 90)) else it
        }
    }

    private fun RoofState.applyAutomaticMode(): RoofState {
        val sample = conditions ?: return this
        if (mode == RoofMode.MANUAL) return this
        val target = when {
            sample.raining -> 0
            sample.illuminanceLux >= 30000 -> 25
            else -> 65
        }
        return copy(angle = target)
    }
}
