package com.smartroof.iot

import com.smartroof.iot.data.LinkState
import com.smartroof.iot.data.RoofMode
import com.smartroof.iot.data.SimulatedRoofRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SimulatedRoofRepositoryTest {
    @Test
    fun automaticModeFollowsSunAndRainAndRecoversAfterAnOutage() = runTest {
        val repo = SimulatedRoofRepository()
        backgroundScope.launch { repo.observeDevice() }
        fun tick(ms: Long) {
            advanceTimeBy(ms)
            runCurrent()
        }

        tick(700)
        assertEquals(65, repo.state.value.angle)
        repo.setAngle(90)
        assertEquals(65, repo.state.value.angle)
        tick(5000)
        assertEquals(25, repo.state.value.angle)
        tick(10000)
        assertTrue(repo.state.value.conditions!!.raining)
        assertEquals(0, repo.state.value.angle)
        tick(10000)
        assertEquals(LinkState.OFFLINE, repo.state.value.link)
        repo.selectMode(RoofMode.MANUAL)
        assertEquals(RoofMode.AUTOMATIC, repo.state.value.mode)
        tick(5000)
        assertEquals(LinkState.ONLINE, repo.state.value.link)
        assertEquals(65, repo.state.value.angle)
    }

    @Test
    fun manualCommandsRespectLimitsAndKeepTheirPositionAcrossReadings() = runTest {
        val repo = SimulatedRoofRepository()
        backgroundScope.launch { repo.observeDevice() }
        advanceTimeBy(701)
        repo.selectMode(RoofMode.MANUAL)
        repo.setAngle(-10)
        assertEquals(0, repo.state.value.angle)
        repo.setAngle(120)
        assertEquals(90, repo.state.value.angle)
        repo.setAngle(43)
        advanceTimeBy(25000)
        assertEquals(LinkState.OFFLINE, repo.state.value.link)
        repo.setAngle(80)
        assertEquals(43, repo.state.value.angle)
        advanceTimeBy(5000)
        assertEquals(43, repo.state.value.angle)
        repo.selectMode(RoofMode.AUTOMATIC)
        assertEquals(65, repo.state.value.angle)
    }
}
