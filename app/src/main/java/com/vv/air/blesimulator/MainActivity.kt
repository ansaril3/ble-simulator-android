package com.vv.air.blesimulator

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Main screen structured like iOS [ContentView]: NavigationView + Form sections, same order and labels.
 */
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
      MaterialTheme {
        Screen(
          vm = vm,
          onRequestBlePermissions = ::requestBlePermissionsIfNeeded,
        )
      }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Screen(vm: MainViewModel, onRequestBlePermissions: () -> Unit) {
  val ui by vm.ui.collectAsState()
  val context = LocalContext.current
  val scroll = rememberScrollState()
  val maxLogHeight = (LocalConfiguration.current.screenHeightDp * 0.5f).dp

  LaunchedEffect(Unit) {
    vm.refreshBluetoothState()
  }

  LaunchedEffect(ui.simBaseUrl) {
    vm.refreshPublishedFirmware()
  }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    topBar = {
      TopAppBar(
        title = { Text("Airfryer Simulator") },
        colors = TopAppBarDefaults.topAppBarColors(),
      )
    },
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
        .verticalScroll(scroll),
    ) {
      formSection("Device") {
        formRow("Model", ui.model)
        if (ui.lastWifiSsid.isNotEmpty()) {
          formRow("Wi‑Fi SSID", ui.lastWifiSsid, maxLinesRight = 2)
          formRow(
            left = "Wi‑Fi password",
            right = if (ui.lastWifiPassword.isEmpty()) "—" else ui.lastWifiPassword,
            alignTop = true,
            maxLinesRight = 3,
          )
        }
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.fwVersion,
          onValueChange = vm::onFwVersionChange,
          label = { Text("Device firmware (semver)") },
          singleLine = true,
        )
        Text(
          "Advertised on GATT AAF4 as fw_version — VV Air uses it as current_version for OTA. Default is below server latest until you run an update.",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 4.dp),
        )
        Row(
          Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Firmware on server", style = MaterialTheme.typography.bodyLarge)
          if (ui.publishedFirmwareBusy) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
          } else {
            Text(
              ui.publishedLatestFirmware ?: "—",
              style = MaterialTheme.typography.bodyLarge,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        Button(
          onClick = { vm.refreshPublishedFirmware() },
          enabled = !ui.publishedFirmwareBusy,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Refresh published firmware")
        }
        ui.publishedFirmwareError?.let { err ->
          Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.deviceId,
          onValueChange = vm::onDeviceIdChange,
          label = { Text("device_id") },
          singleLine = true,
        )
      }

      formSection("Bluetooth advertising") {
        Button(
          onClick = {
            onRequestBlePermissions()
            vm.toggleAdvertising()
          },
          enabled = ui.bluetoothEnabled,
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text(if (ui.advertising) "Stop advertising" else "Start advertising")
        }
        formRow("Bluetooth", if (ui.bluetoothEnabled) "Ready" else "Unavailable")
      }

      formSection("Scan barcode") {
        Text(
          "On the real device the user points the built-in camera at the package. This app simulates firmware: it checks a small embedded barcode table first (no network for matching codes, e.g. 1); otherwise GET /airfryer/recipes/by-barcode/{code} on the same HTTP base as firmware check, then fills recipe name / target temp / duration below.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.barcodeInput,
          onValueChange = vm::updateBarcodeInput,
          label = { Text("Scanned code (barcode digits or QR payload)") },
          singleLine = true,
        )
        Button(
          onClick = { vm.simulateDeviceBarcodeScan() },
          enabled = !ui.barcodeBusy && ui.barcodeInput.trim().isNotEmpty(),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Simulate scan → resolve recipe")
        }
        if (ui.barcodeBusy) {
          CircularProgressIndicator(Modifier.size(24.dp).padding(vertical = 4.dp))
        }
        ui.barcodeError?.let {
          Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
      }

      formSection("Cooking status and telemetry") {
        Text(
          "Telemetry: MQTT QoS 1 to airfryer/{device_id}/telemetry (bluetooth.md §7). Broker host is the MQTT server (often same DNS as the API, not the https:// URL). The API uses MQTT_BROKER_URL in .env; VV Air uses GET /airfryer/device/status (polling).",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.simBaseUrl,
          onValueChange = vm::updateSimBaseUrl,
          label = { Text("HTTP API base (firmware check, no trailing /)") },
          singleLine = true,
        )
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.simMqttHost,
          onValueChange = vm::updateSimMqttHost,
          label = { Text("MQTT broker host") },
          singleLine = true,
        )
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.simMqttPort,
          onValueChange = vm::updateSimMqttPort,
          label = { Text("MQTT broker port") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.simMqttUsername,
          onValueChange = vm::updateSimMqttUsername,
          label = { Text("MQTT username") },
          singleLine = true,
        )
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.simMqttPassword,
          onValueChange = vm::updateSimMqttPassword,
          label = { Text("MQTT password") },
          singleLine = true,
        )
        compactStepper(
          label = "Target temperature: ${ui.simTargetTempC} °C",
          canDecrement = ui.simTargetTempC > 40,
          canIncrement = ui.simTargetTempC < 250,
          onDecrement = vm::decTargetTemp,
          onIncrement = vm::incTargetTemp,
        )
        compactStepper(
          label = "Target cook time: ${ui.simDurationMin} min",
          canDecrement = ui.simDurationMin > 1,
          canIncrement = ui.simDurationMin < 120,
          onDecrement = vm::decDuration,
          onIncrement = vm::incDuration,
        )
        TextField(
          modifier = Modifier.fillMaxWidth(),
          value = ui.simRecipeName,
          onValueChange = vm::updateSimRecipeName,
          label = { Text("Recipe name") },
          singleLine = false,
        )
        val tick = ui.sessionClockTick
        Column(Modifier.padding(vertical = 4.dp)) {
          Text("Session", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          formRowMonoValue(
            "Temperature (current / target)",
            if (ui.simCookingOn && ui.cookingSessionStartedAtMillis != null) {
              "${ui.simulatedCurrentTempC} / ${ui.simTargetTempC} °C"
            } else {
              "— / ${ui.simTargetTempC} °C"
            },
            emphasizeValue = ui.simCookingOn && ui.cookingSessionStartedAtMillis != null,
          )
          formRowMonoValue(
            "Time (current / target)",
            if (ui.simCookingOn && ui.cookingSessionStartedAtMillis != null) {
              "${vm.remainingTimeMmss()} / ${vm.targetTimeMmss()}"
            } else {
              "— / ${vm.targetTimeMmss()}"
            },
            emphasizeValue = ui.simCookingOn && ui.cookingSessionStartedAtMillis != null,
          )
          @Suppress("UNUSED_VARIABLE")
          val _recomposeTick = tick
        }
        Row(
          Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Start cooking", style = MaterialTheme.typography.bodyLarge)
          Switch(
            checked = ui.simCookingOn,
            onCheckedChange = { vm.setSimCookingOn(it) },
            enabled = !ui.simBusy,
          )
        }
        if (ui.simBusy) {
          CircularProgressIndicator(Modifier.size(24.dp).padding(vertical = 4.dp))
        }
        ui.simLastError?.let {
          Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
      }

      formSection("Reset") {
        TextButton(
          onClick = { vm.factoryReset() },
          colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Text("Factory reset")
        }
      }

      formSectionHeaderWithTrailing("Log") {
        IconButton(
          onClick = {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Airfryer Simulator log", vm.logsJoined()))
          },
        ) {
          Icon(
            imageVector = Icons.Outlined.ContentCopy,
            contentDescription = "Copy log to clipboard",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      val logScroll = rememberScrollState()
      Column(
        Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp)
          .heightIn(min = 160.dp, max = maxLogHeight)
          .verticalScroll(logScroll),
      ) {
        Text(
          ui.logs.joinToString("\n"),
          fontFamily = FontFamily.Monospace,
          fontSize = 11.sp,
          lineHeight = 14.sp,
          style = MaterialTheme.typography.bodySmall,
          modifier = Modifier.fillMaxWidth(),
        )
      }

      Spacer(Modifier.height(24.dp))
    }
  }
}

@Composable
private fun formSection(title: String, content: @Composable ColumnScope.() -> Unit) {
  Column(Modifier.fillMaxWidth()) {
    Text(
      title,
      modifier = Modifier.padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 4.dp),
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
      content = content,
    )
    HorizontalDivider(Modifier.padding(top = 4.dp))
  }
}

@Composable
private fun formSectionHeaderWithTrailing(title: String, trailing: @Composable () -> Unit) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(start = 16.dp, top = 8.dp, end = 8.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    trailing()
  }
  HorizontalDivider(Modifier.padding(top = 4.dp))
}

@Composable
private fun formRow(
  left: String,
  right: String,
  alignTop: Boolean = false,
  maxLinesRight: Int = Int.MAX_VALUE,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(vertical = 4.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = if (alignTop) Alignment.Top else Alignment.CenterVertically,
  ) {
    Text(left, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    Text(
      right,
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.End,
      maxLines = maxLinesRight,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun formRowMonoValue(left: String, right: String, emphasizeValue: Boolean) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(vertical = 2.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(left, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    Text(
      right,
      style = MaterialTheme.typography.bodyLarge,
      fontFamily = FontFamily.Monospace,
      color = if (emphasizeValue) {
        MaterialTheme.colorScheme.onSurface
      } else {
        MaterialTheme.colorScheme.onSurfaceVariant
      },
      textAlign = TextAlign.End,
    )
  }
}

@Composable
private fun compactStepper(
  label: String,
  canDecrement: Boolean,
  canIncrement: Boolean,
  onDecrement: () -> Unit,
  onIncrement: () -> Unit,
) {
  Row(
    Modifier
      .fillMaxWidth()
      .padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
      OutlinedIconButton(onClick = onDecrement, enabled = canDecrement, modifier = Modifier.size(40.dp)) {
        Text("−", style = MaterialTheme.typography.titleMedium)
      }
      OutlinedIconButton(onClick = onIncrement, enabled = canIncrement, modifier = Modifier.size(40.dp)) {
        Text("+", style = MaterialTheme.typography.titleMedium)
      }
    }
  }
}
