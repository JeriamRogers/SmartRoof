package com.smartroof.iot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.smartroof.iot.data.SimulatedRoofRepository
import com.smartroof.iot.ui.SmartRoofApp
import com.smartroof.iot.ui.SmartRoofViewModel
import com.smartroof.iot.ui.theme.SmartRoofTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val factory = viewModelFactory {
            initializer { SmartRoofViewModel(SimulatedRoofRepository()) }
        }
        val model = ViewModelProvider(this, factory)[SmartRoofViewModel::class.java]
        setContent { SmartRoofTheme { SmartRoofApp(model) } }
    }
}
