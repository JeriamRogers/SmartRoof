package com.smartroof.iot

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.smartroof.iot.data.SimulatedRoofRepository
import com.smartroof.iot.ui.LoginScreen
import com.smartroof.iot.ui.SmartRoofApp
import com.smartroof.iot.ui.SmartRoofViewModel
import com.smartroof.iot.ui.theme.SmartRoofTheme
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class RoofFlowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun operatorLoginRequiresEmailAndPassword() {
        compose.setContent {
            SmartRoofTheme { LoginScreen(busy = false, onEnter = { _, _ -> }) }
        }
        compose.onNodeWithText("Alias de demostración").assertDoesNotExist()
        compose.onNodeWithText("Correo").assertExists()
        compose.onNodeWithText("Contraseña").assertExists()
        compose.onNodeWithText("Iniciar sesión").assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Correo")).performTextInput("operador@example.test")
        compose.onNodeWithText("Iniciar sesión").assertIsNotEnabled()
        compose.onNode(hasSetTextAction() and hasText("Contraseña")).performTextInput("prueba")
        compose.onNodeWithText("Iniciar sesión").assertIsEnabled()
    }

    @Test
    fun simulatedOperatorCanAdjustRoofReturnToDashboardAndSignOut() {
        val model = SmartRoofViewModel(SimulatedRoofRepository())
        compose.runOnUiThread { model.signIn("Terraza") }
        compose.setContent { SmartRoofTheme { SmartRoofApp(model) } }
        fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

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
        tap("Volver al panel")
        compose.onNodeWithText("Panel de la pérgola").assertExists()
        tap("Cerrar sesión")
        compose.runOnIdle { assertNull(model.session.value) }
    }
}