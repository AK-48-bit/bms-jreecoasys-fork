package com.example.bms_jreecoasys_fork.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.util.UUID

/**
 * BLE-клиент платы BMS jreecosis.
 *
 * Сканирование не используется: адрес платы постоянный, подключение идёт
 * в фоновом режиме (autoConnect) и восстанавливается само при обрыве связи.
 */
@SuppressLint("MissingPermission")
class BleExplorer(private val appContext: Context) {

    private val _state = MutableStateFlow(BmsState())
    val state: StateFlow<BmsState> = _state.asStateFlow()

    private val adapter: BluetoothAdapter?
        get() = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null

    private val rxBuffer = ByteArrayOutputStream()
    private val txQueue = ArrayDeque<ByteArray>()
    private var txInFlight = false
    private val handler = Handler(Looper.getMainLooper())

    private var polling = false

    /** Отключились по кнопке — автоподключение больше не возобновляем. */
    private var stoppedByUser = false

    private val prefs = appContext.getSharedPreferences("bms_explorer", Context.MODE_PRIVATE)

    private fun deviceAddress(): String =
        prefs.getString(KEY_ADDRESS, null) ?: DEFAULT_ADDRESS

    // ------------------------------------------------------ жизненный цикл

    /** Вызывается при старте приложения: подключаемся к плате без сканирования. */
    fun start() {
        if (gatt != null) return
        stoppedByUser = false
        connect()
    }

    private fun connect() {
        val adapter = adapter ?: run {
            _state.update { it.copy(status = "Bluetooth недоступен", connecting = false) }
            return
        }
        if (!adapter.isEnabled) {
            _state.update { it.copy(status = "Bluetooth выключен", connecting = false) }
            return
        }

        val address = deviceAddress()
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return

        _state.update {
            it.copy(status = "подключение к $address…", connecting = true, connected = false)
        }

        // autoConnect = true: стек Android сам ждёт устройство, сканирование не нужно
        gatt = device.connectGatt(
            appContext,
            true,
            gattCallback,
            BluetoothDevice.TRANSPORT_LE,
        )
    }

    /** Кнопка «Отключиться». */
    fun disconnect() {
        stoppedByUser = true
        polling = false
        handler.removeCallbacksAndMessages(null)
        txQueue.clear()
        txInFlight = false

        gatt?.let { runCatching { it.disconnect() } }
        gatt?.let { runCatching { it.close() } }
        gatt = null
        writeChar = null
        notifyChar = null
        rxBuffer.reset()

        _state.update {
            it.copy(
                connected = false,
                connecting = false,
                status = "отключено",
                telemetry = null,
            )
        }
    }

    // -------------------------------------------------------------- колбэки

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    _state.update { it.copy(status = "подключено, настройка…", connecting = true) }
                    g.requestMtu(517)
                }

                BluetoothProfile.STATE_DISCONNECTED -> {
                    polling = false
                    txQueue.clear()
                    txInFlight = false
                    rxBuffer.reset()
                    writeChar = null
                    notifyChar = null

                    if (stoppedByUser) {
                        // gatt уже закрыт/обнулён в disconnect()
                        return
                    }

                    // autoConnect: gatt не закрываем — стек сам продолжит попытки
                    _state.update {
                        it.copy(
                            connected = false,
                            connecting = true,
                            status = "нет связи — ждём плату…",
                            telemetry = null,
                        )
                    }
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _state.update { it.copy(status = "ошибка обнаружения сервисов ($status)") }
                return
            }

            writeChar = null
            notifyChar = null

            g.services.forEach { svc ->
                svc.characteristics.forEach { c ->
                    val uuid = c.uuid.toString().lowercase()
                    if (uuid == BMS_WRITE_UUID) writeChar = c
                    if (uuid == BMS_NOTIFY_UUID) notifyChar = c
                }
            }

            if (writeChar == null || notifyChar == null) {
                _state.update { it.copy(status = "сервис BMS не найден") }
                return
            }

            subscribeNotify(g, notifyChar!!)
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            _state.update { it.copy(connected = true, connecting = false, status = "подключено") }
            startPolling()
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            txInFlight = false
            pumpTx()
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            handleNotify(c.value ?: ByteArray(0))
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            c: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleNotify(value)
        }
    }

    // ------------------------------------------------------------ приём/TX

    private fun subscribeNotify(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
    ) {
        g.setCharacteristicNotification(characteristic, true)
        val cccd = characteristic.getDescriptor(CCCD_UUID) ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        } else {
            @Suppress("DEPRECATION")
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            g.writeDescriptor(cccd)
        }
    }

    private fun handleNotify(value: ByteArray) {
        rxBuffer.write(value)

        val telemetry = BmsProtocol.parsePoll(rxBuffer.toByteArray())
        if (telemetry != null) {
            rxBuffer.reset()
            _state.update { it.copy(telemetry = telemetry) }
        } else if (rxBuffer.size() > 4096) {
            rxBuffer.reset()
        }
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        txQueue.clear()
        txQueue.addLast(BmsProtocol.REQ_INIT)
        pumpTx()
        handler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling || stoppedByUser) return
            txQueue.addLast(BmsProtocol.REQ_POLL)
            pumpTx()
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private fun pumpTx() {
        val g = gatt ?: return
        val c = writeChar ?: return
        if (txInFlight) return

        val bytes = txQueue.removeFirstOrNull() ?: return
        txInFlight = true

        val type =
            if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            }

        val ok: Boolean
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ok = g.writeCharacteristic(c, bytes, type) ==
                android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                c.writeType = type
                c.value = bytes
                ok = g.writeCharacteristic(c)
            }
        }

        if (!ok) {
            txInFlight = false
            handler.postDelayed({ pumpTx() }, 150)
            return
        }

        // страховка: если колбэк не придёт — разблокируем очередь
        handler.postDelayed(
            {
                if (txInFlight) {
                    txInFlight = false
                    pumpTx()
                }
            },
            TX_TIMEOUT_MS,
        )
    }

    private companion object {
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** Адрес платы (постоянный, Random Static). */
        const val DEFAULT_ADDRESS = "D6:89:10:04:32:38"
        const val KEY_ADDRESS = "last_address"

        const val BMS_WRITE_UUID = "00002770-08c2-11e1-9073-0e8ac72e0001"
        const val BMS_NOTIFY_UUID = "00002770-08c2-11e1-9073-0e8ac72e0002"

        const val POLL_INTERVAL_MS = 500L
        const val TX_TIMEOUT_MS = 600L
    }
}
