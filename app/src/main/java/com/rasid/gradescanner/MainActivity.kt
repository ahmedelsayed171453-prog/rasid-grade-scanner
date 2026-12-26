package com.rasid.gradescanner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rasid.gradescanner.ui.MainViewModel
import com.rasid.gradescanner.ui.RasidApp
import com.rasid.gradescanner.ui.theme.RasidTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RasidTheme {
                val vm: MainViewModel = viewModel()
                RasidApp(viewModel = vm)
            }
        }
    }
}
