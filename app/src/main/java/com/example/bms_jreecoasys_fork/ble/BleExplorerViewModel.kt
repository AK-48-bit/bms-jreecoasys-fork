package com.example.bms_jreecoasys_fork.ble

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow

class BleExplorerViewModel(app: Application) : AndroidViewModel(app) {

    private val explorer = BleExplorer(app.applicationContext)

    val state: StateFlow<BmsState> = explorer.state

    fun start() = explorer.start()

    fun disconnect() = explorer.disconnect()

    override fun onCleared() {
        explorer.disconnect()
    }
}
