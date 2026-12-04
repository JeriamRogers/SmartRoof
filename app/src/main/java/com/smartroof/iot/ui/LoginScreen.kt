package com.smartroof.iot.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp

@Composable
internal fun LoginScreen(onEnter: (String) -> Unit) {
    var alias by rememberSaveable { mutableStateOf("") }
    BrandBar()
    RoofPanel(angle = 32, title = "Pérgola bioclimática", value = "SmartRoof", detail = "Simulador local")
    Heading("Iniciar sesión")
    Text("Elige un alias ficticio para controlar la pérgola en esta sesión.",
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(value = alias, onValueChange = { alias = it.take(32) },
        label = { Text("Alias de demostración") }, singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (alias.isNotBlank()) onEnter(alias) }),
        modifier = Modifier.fillMaxWidth())
    Button(onClick = { onEnter(alias) }, enabled = alias.isNotBlank(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Entrar al panel") }
    val context = androidx.compose.ui.platform.LocalContext.current
    OutlinedButton(onClick = { context.startActivity(android.content.Intent(context, CloudActivity::class.java)) },
        modifier = Modifier.fillMaxWidth()) { Text("Acceso de operador · Firebase") }
}
