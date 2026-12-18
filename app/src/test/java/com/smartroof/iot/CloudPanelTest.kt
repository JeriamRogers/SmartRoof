package com.smartroof.iot

import com.smartroof.iot.data.*
import org.junit.Assert.*
import org.junit.Test

class CloudPanelTest {
    private val old = CloudSample(24.0, 500, false, RoofMode.MANUAL, 66, 100)
    private val order = PendingRoofCommand(RoofMode.MANUAL, 0, 1000, 100)
    private val waiting = CloudPanel(sample = old, pendingCommand = order)
    private val applied = old.copy(angle = 0, timestamp = 102)

    @Test fun offlineReadingsNeverConfirmOrEnableControl() {
        val cached = waiting.copy(email = "test", sample = null).offlineSnapshot(applied, listOf(old))
        assertEquals(applied, cached.sample)
        assertEquals(listOf(old), cached.history)
        assertEquals(order, cached.pendingCommand)
        assertFalse(cached.canSendCommand)
        assertFalse(cached.fresh)
        assertNull(CloudPanel().offlineSnapshot(applied, listOf(old)).sample)
        val online = waiting.copy(email = "test", connected = true)
        assertEquals(online, online.offlineSnapshot(applied, listOf(old)))
    }

    @Test fun previewDoesNotChangeTelemetry() {
        val sending = waiting.copy(busy = true)
        assertEquals(0, sending.previewAngle)
        assertEquals(66, sending.sample?.angle)
        assertEquals(order, sending.receive(applied).pendingCommand)
    }

    @Test fun onlyNewMatchingTelemetryConfirms() {
        assertEquals(order, waiting.receive(old.copy(angle = 0)).pendingCommand)
        assertEquals(order, waiting.receive(old.copy(timestamp = 101)).pendingCommand)
        assertEquals(order, waiting.receive(applied.copy(mode = RoofMode.AUTOMATIC)).pendingCommand)
        val confirmed = waiting.receive(applied)
        assertNull(confirmed.pendingCommand)
        assertEquals(0, confirmed.sample?.angle)
        assertEquals(confirmed, confirmed.receive(old))
    }

    @Test fun slowDeviceCanStillConfirmAfterTelemetryGoesStale() {
        val slow = waiting.checkTimeout(51_000)
        assertEquals(order, slow.pendingCommand)
        assertEquals(0, slow.previewAngle)
        assertEquals(66, slow.sample?.angle)
        assertNull(slow.receive(applied).pendingCommand)
        assertEquals(order, slow.checkTimeout(120_999).pendingCommand)
    }

    @Test fun timeoutRestoresReportedAngle() {
        val expired = waiting.checkTimeout(121_000)
        assertEquals(66, expired.previewAngle)
        assertTrue(expired.message.isNotBlank())
        assertEquals(0, expired.receive(applied).previewAngle)
    }

    @Test fun automaticWaitsForDeviceAngle() {
        val auto = waiting.copy(pendingCommand = order.copy(mode = RoofMode.AUTOMATIC))
        assertEquals(66, auto.previewAngle)
        assertNull(auto.receive(applied.copy(mode = RoofMode.AUTOMATIC)).pendingCommand)
    }
}
