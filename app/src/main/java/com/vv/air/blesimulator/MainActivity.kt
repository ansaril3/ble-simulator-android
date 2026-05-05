package com.vv.air.blesimulator

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Divider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
  private val vm: MainViewModel by viewModels()

  private val permissionLauncher = registerForActivityResult(
    ActivityResultContracts.RequestMultiplePermissions(),
  ) { _ ->
    vm.refreshBluetoothState()
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    vm.refreshBluetoothState()
    requestBlePermissionsIfNeeded()

    setContent {
      Screen(vm = vm, requestPerms = ::requestBlePermissionsIfNeeded)
    }
  }

  private fun requestBlePermissionsIfNeeded() {
    val perms = buildList {
      if (Build.VERSION.SDK_INT >= 31) {
        add(Manifest.permission.BLUETOOTH_CONNECT)
        add(Manifest.permission.BLUETOOTH_ADVERTISE)
      }
    }
    if (perms.isNotEmpty()) {
      permissionLauncher.launch(perms.toTypedArray())
    }
  }
}

@Composable
private fun Screen(vm: MainViewModel, requestPerms: () -> Unit) {
  val ui by vm.ui.collectAsState()

  var deviceId by remember(ui.deviceId) { mutableStateOf(ui.deviceId) }
  var fwVersion by remember(ui.fwVersion) { mutableStateOf(ui.fwVersion) }

  LaunchedEffect(Unit) {
    vm.refreshBluetoothState()
  }

  Column(
    modifier = Modifier.fillMaxSize().padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text("VV-AF-01 BLE Simulator (Android)")
    Text("Bluetooth: ${if (ui.bluetoothEnabled) "ON" else "OFF"}")
    Text("Advertising: ${if (ui.advertising) "ON" else "OFF"}")

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(onClick = requestPerms) { Text("Grant permissions") }
      Button(onClick = { vm.toggleAdvertising() }) { Text(if (ui.advertising) "Stop" else "Start") }
      Button(onClick = { vm.factoryReset() }) { Text("Factory reset") }
    }

    Divider()

    OutlinedTextField(
      modifier = Modifier.fillMaxWidth(),
      value = deviceId,
      onValueChange = { deviceId = it },
      label = { Text("device_id") },
      singleLine = true,
    )
    OutlinedTextField(
      modifier = Modifier.fillMaxWidth(),
      value = fwVersion,
      onValueChange = { fwVersion = it },
      label = { Text("fw_version") },
      singleLine = true,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Button(onClick = { vm.applyIdentity(deviceId, fwVersion) }) { Text("Apply identity") }
    }

    Divider()
    Text("Logs")
    Spacer(Modifier.height(4.dp))
    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
      items(ui.logs) { line ->
        Text(line)
      }
    }
  }
}

