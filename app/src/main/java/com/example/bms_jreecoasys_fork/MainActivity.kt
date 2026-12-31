package com.example.bms_jreecoasys_fork

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.bms_jreecoasys_fork.ble.BleExplorerViewModel
import com.example.bms_jreecoasys_fork.ui.BmsScreen
import com.example.bms_jreecoasys_fork.ui.theme.BMS_jreecoasys_forkTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BMS_jreecoasys_forkTheme {
                val vm: BleExplorerViewModel = viewModel()
                BmsScreen(vm)
            }
        }
    }
}
