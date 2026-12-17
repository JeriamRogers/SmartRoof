package com.smartroof.iot

import com.smartroof.iot.data.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WeatherTest {
    private val today = LocalDate.of(2026, 12, 16)
    private val day = ForecastDay(today, 61, 8, 18, 80)
    private val week = Week(listOf(day), ZoneId.of("America/Santiago"), 1000L)

    @Test fun cachedWeekExpiresAfterOneHourOrDateChange() {
        assertTrue(week.current(1001, today))
        assertFalse(week.current(3601000, today))
        assertFalse(week.current(1001, today.plusDays(1)))
        assertFalse(week.current(999, today))
    }

    @Test fun labelsCoverRainSnowStormAndMissingData() {
        assertEquals("Lluvia", weatherLabel(61))
        assertEquals("Nieve", weatherLabel(85))
        assertEquals("Tormenta", weatherLabel(95))
        assertEquals("Sin dato", weatherLabel(-1))
    }
}
