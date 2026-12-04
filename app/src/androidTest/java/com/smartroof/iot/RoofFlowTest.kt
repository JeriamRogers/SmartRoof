package com.smartroof.iot

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class RoofFlowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun operatorCanAdjustRoofReturnToDashboardAndSignOut() {
        fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()
        compose.onNodeWithText("Entrar al panel").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("Terraza")
        tap("Entrar al panel")
        compose.onNodeWithText("Temperatura").assertExists()
        tap("Controlar techo")
        compose.waitUntil(10000) {
            compose.onAllNodes(hasText("Manual") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        tap("Manual")
        tap("Abrir")
        compose.onNodeWithText("90°").assertExists()
        tap("Cerrar")
        compose.onNodeWithText("0°").assertExists()
        tap("Automático")
        compose.onNodeWithText("Abrir").assertIsNotEnabled()
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Panel de la pérgola").assertExists()
        tap("Cerrar sesión")
        compose.onNodeWithText("Entrar al panel").assertIsNotEnabled()
    }
}
