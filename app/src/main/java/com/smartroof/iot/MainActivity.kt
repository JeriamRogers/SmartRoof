package com.smartroof.iot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import com.smartroof.iot.data.CloudRepository
import com.smartroof.iot.ui.CloudScreen
import com.smartroof.iot.ui.CloudViewModel
import com.smartroof.iot.ui.WeatherViewModel
import com.smartroof.iot.ui.theme.SmartRoofTheme

class MainActivity : ComponentActivity() {
    private lateinit var repository: CloudRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        repository = ViewModelProvider(this)[CloudViewModel::class.java].repository
        val weather = ViewModelProvider(this)[WeatherViewModel::class.java]
        setContent { SmartRoofTheme { CloudScreen(repository, weather) } }
    }

    override fun onStart() {
        super.onStart()
        repository.setForeground(true)
    }

    override fun onStop() {
        repository.setForeground(false)
        super.onStop()
    }
}