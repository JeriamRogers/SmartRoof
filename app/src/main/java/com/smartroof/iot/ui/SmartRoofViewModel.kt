package com.smartroof.iot.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smartroof.iot.data.RoofMode
import com.smartroof.iot.data.RoofRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** La sesión de demostración vive en memoria. El alias es una etiqueta local de operador. */
class SmartRoofViewModel(private val repository: RoofRepository) : ViewModel() {
    private val operator = MutableStateFlow<String?>(null)
    val session = operator.asStateFlow()
    val roof = repository.state
    private var connection: Job? = null

    fun signIn(alias: String) {
        if (alias.isBlank() || operator.value != null) return
        connection = viewModelScope.launch { repository.observeDevice() }
        operator.value = alias.trim()
    }

    fun signOut() {
        connection?.cancel()
        operator.value = null
    }

    fun selectMode(mode: RoofMode) = repository.selectMode(mode)
    fun setAngle(degrees: Int) = repository.setAngle(degrees)
}
