package com.vv.air.blesimulator

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class UiState(
  val bluetoothEnabled: Boolean = false,
  val advertising: Boolean = false,
  val deviceId: String = "AFR-SIM001",
  val fwVersion: String = Defaults.SIMULATED_FW_VERSION,
  val logs: List<String> = emptyList(),
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
  private val state = SimulatorState()
  private val logs = ArrayDeque<String>(200)

  private val _ui = MutableStateFlow(UiState(deviceId = state.identity.deviceId, fwVersion = state.identity.fwVersion))
  val ui: StateFlow<UiState> = _ui

  private val peripheral = BlePeripheralSimulator(
    appContext = app.applicationContext,
    log = ::appendLog,
    state = state,
  )

  fun refreshBluetoothState() {
    _ui.update { it.copy(bluetoothEnabled = peripheral.isBluetoothEnabled, advertising = peripheral.isAdvertising) }
  }

  fun toggleAdvertising() {
    if (peripheral.isAdvertising) {
      peripheral.stop()
    } else {
      peripheral.start()
    }
    refreshBluetoothState()
  }

  fun factoryReset() {
    peripheral.factoryReset()
    refreshBluetoothState()
  }

  fun applyIdentity(deviceId: String, fwVersion: String) {
    peripheral.updateIdentity(deviceId, fwVersion)
    _ui.update { it.copy(deviceId = state.identity.deviceId, fwVersion = state.identity.fwVersion) }
    refreshBluetoothState()
  }

  private fun appendLog(message: String) {
    val line = "${timeNow()} $message"
    if (logs.size >= 200) logs.removeFirst()
    logs.addLast(line)
    _ui.update { it.copy(logs = logs.toList(), advertising = peripheral.isAdvertising, bluetoothEnabled = peripheral.isBluetoothEnabled) }
  }

  private fun timeNow(): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    return fmt.format(Date())
  }
}

