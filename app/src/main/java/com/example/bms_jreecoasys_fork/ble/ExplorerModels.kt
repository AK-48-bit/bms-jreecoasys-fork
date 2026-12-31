package com.example.bms_jreecoasys_fork.ble

/** Состояние подключения и телеметрия. */
data class BmsState(
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val status: String = "не подключено",
    val telemetry: BmsProtocol.Telemetry? = null,
)
