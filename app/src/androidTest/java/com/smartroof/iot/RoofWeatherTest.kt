package com.smartroof.iot

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.smartroof.iot.ui.RoofPanel
import com.smartroof.iot.ui.theme.SmartRoofTheme
import org.junit.Rule
import org.junit.Test

class RoofWeatherTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun roofShowsHotWeatherAndPrioritizesRainWhenReadingsChange() {
        val temperature = mutableStateOf(29.9)
        val raining = mutableStateOf(false)
        compose.setContent {
            SmartRoofTheme {
                RoofPanel(45, "Ángulo informado", "45°", "Modo manual",
                    raining = raining.value, temperatureC = temperature.value)
            }
        }

        compose.onNodeWithContentDescription("Día caluroso").assertDoesNotExist()
        compose.runOnIdle { temperature.value = 30.0 }
        compose.onNodeWithContentDescription("Día caluroso").assertExists()

        compose.runOnIdle { raining.value = true }
        compose.onNodeWithContentDescription("Lluvia sobre el techo").assertExists()
        compose.onNodeWithContentDescription("Día caluroso").assertDoesNotExist()
    }
}