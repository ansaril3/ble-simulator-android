package com.vv.air.blesimulator

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

data class UiState(
  val bluetoothEnabled: Boolean = false,
  val advertising: Boolean = false,
  val model: String = "VV-AF-01",
  val deviceId: String = "AFR-SIM001",
  val fwVersion: String = LabDefaults.SIMULATED_FW_VERSION,
  val lastWifiSsid: String = "",
  val lastWifiPassword: String = "",
  val publishedLatestFirmware: String? = null,
  val publishedFirmwareBusy: Boolean = false,
  val publishedFirmwareError: String? = null,
  val barcodeInput: String = "",
  val barcodeBusy: Boolean = false,
  val barcodeError: String? = null,
  val simBaseUrl: String = LabDefaults.TELEMETRY_API_BASE_URL,
  val simMqttHost: String = LabDefaults.MQTT_BROKER_HOST,
  val simMqttPort: String = LabDefaults.MQTT_BROKER_PORT,
  val simMqttUsername: String = LabDefaults.MQTT_USERNAME,
  val simMqttPassword: String = LabDefaults.MQTT_PASSWORD,
  val simCookingOn: Boolean = false,
  val simRecipeName: String = "Chicken Wings",
  val simDurationMin: Int = 8,
  val simTargetTempC: Int = 180,
  val simulatedCurrentTempC: Int = 40,
  val simBusy: Boolean = false,
  val simLastError: String? = null,
  val cookingSessionStartedAtMillis: Long? = null,
  val sessionElapsedSeconds: Int = 0,
  /** Bumps every second while cooking so UI can recompose timers. */
  val sessionClockTick: Long = 0L,
  val logs: List<String> = emptyList(),
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
  private val prefs = SimulatorPrefs(app.applicationContext)
  private val state = SimulatorState()
  private val logs = ArrayDeque<String>(200)

  private val _ui = MutableStateFlow(UiState())
  val ui: StateFlow<UiState> = _ui

  private val peripheral = BlePeripheralSimulator(
    appContext = app.applicationContext,
    log = ::appendLog,
    state = state,
  )

  private val mqttCommands = SimulatorMqttCommandListener(
    onLog = ::appendLog,
    onCookParamsSet = { p -> onRemoteCookParams(p) },
    onOtaStart = { target -> onMqttOtaStart(target) },
  )

  private var cookingTickerJob: Job? = null

  init {
    appendLog("Application started.")
    _ui.value = UiState(
      bluetoothEnabled = peripheral.isBluetoothEnabled,
      advertising = peripheral.isAdvertising,
      model = state.identity.model,
      deviceId = state.identity.deviceId,
      fwVersion = state.identity.fwVersion,
      lastWifiSsid = state.lastWifiSsid,
      lastWifiPassword = state.lastWifiPassword,
      simBaseUrl = prefs.telemetryBaseUrl,
      simMqttHost = prefs.mqttHost,
      simMqttPort = prefs.mqttPort,
      simMqttUsername = prefs.mqttUsername,
      simMqttPassword = prefs.mqttPassword,
    )
    restartMqttCommands()
  }

  override fun onCleared() {
    mqttCommands.stop()
    cookingTickerJob?.cancel()
    peripheral.stop()
    super.onCleared()
  }

  fun refreshBluetoothState() {
    _ui.update {
      it.copy(
        bluetoothEnabled = peripheral.isBluetoothEnabled,
        advertising = peripheral.isAdvertising,
        model = state.identity.model,
        deviceId = state.identity.deviceId,
        fwVersion = state.identity.fwVersion,
        lastWifiSsid = state.lastWifiSsid,
        lastWifiPassword = state.lastWifiPassword,
      )
    }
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

  fun onDeviceIdChange(deviceId: String) {
    _ui.update { it.copy(deviceId = deviceId) }
    peripheral.applyDeviceId(deviceId)
    persistPrefs()
    restartMqttCommands()
    refreshBluetoothState()
  }

  fun onFwVersionChange(raw: String) {
    _ui.update { it.copy(fwVersion = raw) }
    peripheral.applyFirmwareVersion(raw)
    refreshBluetoothState()
  }

  fun remainingTimeMmss(): String = mmss(remainingSeconds(System.currentTimeMillis()))

  fun targetTimeMmss(): String = mmss(_ui.value.simDurationMin * 60)

  fun restartMqttCommands() {
    val u = _ui.value
    persistPrefs()
    mqttCommands.start(
      host = u.simMqttHost,
      port = mqttPortValue(u.simMqttPort),
      username = mqttUsernameOrNil(u.simMqttUsername),
      password = mqttPasswordOrNil(u.simMqttPassword),
      deviceId = state.identity.deviceId,
    )
  }

  fun updateSimBaseUrl(s: String) {
    _ui.update { it.copy(simBaseUrl = s) }
    persistPrefs()
  }

  fun updateSimMqttHost(s: String) {
    _ui.update { it.copy(simMqttHost = s) }
    persistPrefs()
    restartMqttCommands()
  }

  fun updateSimMqttPort(s: String) {
    _ui.update { it.copy(simMqttPort = s) }
    persistPrefs()
    restartMqttCommands()
  }

  fun updateSimMqttUsername(s: String) {
    _ui.update { it.copy(simMqttUsername = s) }
    persistPrefs()
    restartMqttCommands()
  }

  fun updateSimMqttPassword(s: String) {
    _ui.update { it.copy(simMqttPassword = s) }
    persistPrefs()
    restartMqttCommands()
  }

  fun updateBarcodeInput(s: String) {
    _ui.update { it.copy(barcodeInput = s) }
  }

  fun updateSimRecipeName(s: String) {
    _ui.update { it.copy(simRecipeName = s) }
  }

  fun incTargetTemp() {
    _ui.update { it.copy(simTargetTempC = (it.simTargetTempC + 1).coerceIn(40, 250)) }
    viewModelScope.launch { pushActiveCookingTelemetryIfNeeded() }
  }

  fun decTargetTemp() {
    _ui.update { it.copy(simTargetTempC = (it.simTargetTempC - 1).coerceIn(40, 250)) }
    viewModelScope.launch { pushActiveCookingTelemetryIfNeeded() }
  }

  fun incDuration() {
    _ui.update { it.copy(simDurationMin = (it.simDurationMin + 1).coerceIn(1, 120)) }
    viewModelScope.launch { pushActiveCookingTelemetryIfNeeded() }
  }

  fun decDuration() {
    _ui.update { it.copy(simDurationMin = (it.simDurationMin - 1).coerceIn(1, 120)) }
    viewModelScope.launch { pushActiveCookingTelemetryIfNeeded() }
  }

  fun setSimCookingOn(enabled: Boolean) {
    viewModelScope.launch { pushSimCookingState(enabled) }
  }

  fun refreshPublishedFirmware() {
    viewModelScope.launch {
      val baseUrl = _ui.value.simBaseUrl
      _ui.update { it.copy(publishedFirmwareBusy = true, publishedFirmwareError = null) }
      try {
        val r = withContext(Dispatchers.IO) {
          FirmwareAvailableFetch.fetch(baseUrl)
        }
        _ui.update { it.copy(publishedLatestFirmware = r.latestVersion, publishedFirmwareBusy = false) }
        appendLog("GET /airfryer/firmware/available → latest_version=${r.latestVersion}")
      } catch (e: Exception) {
        _ui.update {
          it.copy(
            publishedLatestFirmware = null,
            publishedFirmwareBusy = false,
            publishedFirmwareError = e.message ?: e::class.java.simpleName,
          )
        }
      }
    }
  }

  fun simulateDeviceBarcodeScan() {
    viewModelScope.launch {
      val code = _ui.value.barcodeInput.trim()
      if (code.isEmpty()) {
        _ui.update { it.copy(barcodeError = "Enter a scanned code.") }
        return@launch
      }
      _ui.update { it.copy(barcodeBusy = true, barcodeError = null) }
      try {
        val baseUrl = _ui.value.simBaseUrl
        val result = withContext(Dispatchers.IO) {
          RecipeByBarcodeFetch.fetch(baseUrl, code)
        }
        val r = result.response
        val durMin = ((r.recipeBody.timeSec + 59) / 60).coerceIn(1, 120)
        val temp = r.recipeBody.temp.coerceIn(40, 250)
        _ui.update {
          it.copy(
            simRecipeName = r.recipeName,
            simTargetTempC = temp,
            simDurationMin = durMin,
            barcodeBusy = false,
          )
        }
        val ver = r.version ?: "—"
        if (result.usedEmbeddedTable) {
          appendLog(
            "Embedded barcode table (no HTTP) code=$code → ${r.recipeName} ${r.recipeBody.temp}°C ${r.recipeBody.timeSec}s version=$ver",
          )
        } else {
          appendLog(
            "GET /airfryer/recipes/by-barcode/$code → ${r.recipeName} ${r.recipeBody.temp}°C ${r.recipeBody.timeSec}s version=$ver",
          )
        }
        pushActiveCookingTelemetryIfNeeded()
      } catch (e: Exception) {
        _ui.update { it.copy(barcodeError = e.message ?: e::class.java.simpleName) }
        appendLog("recipe/by-barcode error: ${e.message ?: e::class.java.simpleName}")
      } finally {
        _ui.update { it.copy(barcodeBusy = false) }
      }
    }
  }

  fun logsJoined(): String = _ui.value.logs.joinToString("\n")

  private fun persistPrefs() {
    val u = _ui.value
    prefs.telemetryBaseUrl = u.simBaseUrl
    prefs.mqttHost = u.simMqttHost
    prefs.mqttPort = u.simMqttPort
    prefs.mqttUsername = u.simMqttUsername
    prefs.mqttPassword = u.simMqttPassword
  }

  private fun appendLog(message: String) {
    val line = "${timeNow()} $message"
    if (logs.size >= 200) logs.removeFirst()
    logs.addLast(line)
    _ui.update {
      it.copy(
        logs = logs.toList(),
        advertising = peripheral.isAdvertising,
        bluetoothEnabled = peripheral.isBluetoothEnabled,
        deviceId = state.identity.deviceId,
        fwVersion = state.identity.fwVersion,
        lastWifiSsid = state.lastWifiSsid,
        lastWifiPassword = state.lastWifiPassword,
      )
    }
  }

  private fun timeNow(): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    return fmt.format(Date())
  }

  private fun onRemoteCookParams(p: SimulatorMqttCommandListener.RemoteCookParams) {
    viewModelScope.launch {
      applyRemoteCookParamsFromCloud(p)
    }
  }

  private suspend fun applyRemoteCookParamsFromCloud(p: SimulatorMqttCommandListener.RemoteCookParams) {
    if (_ui.value.simCookingOn) {
      pushSimCookingState(false)
    }
    val durMin = ((p.targetTimeSec + 59) / 60).coerceIn(1, 120)
    val temp = p.targetTempC.coerceIn(40, 250)
    _ui.update {
      it.copy(
        simRecipeName = p.cookName,
        simTargetTempC = temp,
        simDurationMin = durMin,
      )
    }
    appendLog("Applied cook params from MQTT (Start cooking on simulator when ready).")
  }

  private fun onMqttOtaStart(target: String) {
    viewModelScope.launch {
      val u = _ui.value
      val host = u.simMqttHost
      val port = mqttPortValue(u.simMqttPort)
      val user = mqttUsernameOrNil(u.simMqttUsername)
      val pass = mqttPasswordOrNil(u.simMqttPassword)
      val devId = state.identity.deviceId
      try {
        SimulatorOtaStatusPush.publish(
          mqttHost = host,
          mqttPort = port,
          mqttUsername = user,
          mqttPassword = pass,
          deviceId = devId,
          targetVersion = target,
          status = "downloading",
          progress = 0,
        )
        appendLog("ota/status downloading 0%")
        for (p in 10..90 step 20) {
          delay(700)
          SimulatorOtaStatusPush.publish(
            mqttHost = host,
            mqttPort = port,
            mqttUsername = user,
            mqttPassword = pass,
            deviceId = devId,
            targetVersion = target,
            status = "downloading",
            progress = p,
          )
          appendLog("ota/status downloading ${p}%")
        }
        delay(700)
        SimulatorOtaStatusPush.publish(
          mqttHost = host,
          mqttPort = port,
          mqttUsername = user,
          mqttPassword = pass,
          deviceId = devId,
          targetVersion = target,
          status = "applying",
          progress = 95,
        )
        appendLog("ota/status applying")
        delay(900)
        peripheral.applyFirmwareVersion(target)
        SimulatorOtaStatusPush.publish(
          mqttHost = host,
          mqttPort = port,
          mqttUsername = user,
          mqttPassword = pass,
          deviceId = devId,
          targetVersion = target,
          status = "success",
          progress = 100,
        )
        appendLog("ota/status success 100% (fw_version updated)")
      } catch (e: Exception) {
        appendLog("ota/status publish error: ${e.message ?: e::class.java.simpleName}")
        try {
          SimulatorOtaStatusPush.publish(
            mqttHost = host,
            mqttPort = port,
            mqttUsername = user,
            mqttPassword = pass,
            deviceId = devId,
            targetVersion = target,
            status = "failed",
            progress = 0,
            message = e.message,
          )
        } catch (_: Throwable) {
        }
      }
      refreshBluetoothState()
    }
  }

  private suspend fun tickCookingSimulation() {
    if (!_ui.value.simCookingOn || _ui.value.cookingSessionStartedAtMillis == null) return
    val now = System.currentTimeMillis()
    if (remainingSeconds(now) == 0) {
      _ui.update {
        it.copy(simCookingOn = false, cookingSessionStartedAtMillis = null, sessionElapsedSeconds = 0)
      }
      cookingTickerJob?.cancel()
      return
    }
    var cur = _ui.value.simulatedCurrentTempC
    val tgt = _ui.value.simTargetTempC
    if (cur < tgt) cur++ else if (cur > tgt) cur--
    val newElapsed = _ui.value.sessionElapsedSeconds + 1
    _ui.update {
      it.copy(
        simulatedCurrentTempC = cur,
        sessionElapsedSeconds = newElapsed,
        sessionClockTick = now,
      )
    }
    if (newElapsed % LabDefaults.CLOUD_TELEMETRY_INTERVAL_SEC != 0) return
    val startMs = _ui.value.cookingSessionStartedAtMillis ?: return
    try {
      val u = _ui.value
      val start = Instant.ofEpochMilli(startMs)
      val end = plannedSessionEnd(start, u.simDurationMin)
      val recipe = normalizedRecipeName(u.simRecipeName)
      val pub = SimulatorTelemetryPush.publishCooking(
        mqttHost = u.simMqttHost,
        mqttPort = mqttPortValue(u.simMqttPort),
        mqttUsername = mqttUsernameOrNil(u.simMqttUsername),
        mqttPassword = mqttPasswordOrNil(u.simMqttPassword),
        deviceId = state.identity.deviceId,
        recipeName = recipe,
        currentTemp = u.simulatedCurrentTempC,
        targetTemp = u.simTargetTempC,
        cookingStart = start,
        plannedEnd = end,
      )
      logTelemetryMqttSuccess(
        deviceId = state.identity.deviceId,
        recipe = recipe,
        currentTemp = u.simulatedCurrentTempC,
        targetTemp = u.simTargetTempC,
        cookingStart = start,
        plannedEnd = end,
        pub = pub,
      )
    } catch (e: Exception) {
      _ui.update { it.copy(simLastError = e.message ?: e::class.java.simpleName) }
      appendLog("simulator telemetry error: ${e.message ?: e::class.java.simpleName}")
    }
  }

  private suspend fun pushSimCookingState(enabled: Boolean) {
    _ui.update { it.copy(simLastError = null, simBusy = true) }
    try {
      if (enabled) {
        val start = Instant.now()
        val u0 = _ui.value
        val initTemp = initialSimulatedTemp(u0.simTargetTempC)
        val recipe = normalizedRecipeName(u0.simRecipeName)
        val end = plannedSessionEnd(start, u0.simDurationMin)
        val pub = SimulatorTelemetryPush.publishCooking(
          mqttHost = u0.simMqttHost,
          mqttPort = mqttPortValue(u0.simMqttPort),
          mqttUsername = mqttUsernameOrNil(u0.simMqttUsername),
          mqttPassword = mqttPasswordOrNil(u0.simMqttPassword),
          deviceId = state.identity.deviceId,
          recipeName = recipe,
          currentTemp = initTemp,
          targetTemp = u0.simTargetTempC,
          cookingStart = start,
          plannedEnd = end,
        )
        val startMs = System.currentTimeMillis()
        _ui.update {
          it.copy(
            simCookingOn = true,
            simulatedCurrentTempC = initTemp,
            cookingSessionStartedAtMillis = startMs,
            sessionElapsedSeconds = 0,
            sessionClockTick = startMs,
            simBusy = false,
          )
        }
        logTelemetryMqttSuccess(
          deviceId = state.identity.deviceId,
          recipe = recipe,
          currentTemp = initTemp,
          targetTemp = u0.simTargetTempC,
          cookingStart = start,
          plannedEnd = end,
          pub = pub,
        )
        restartCookingTicker()
      } else {
        cookingTickerJob?.cancel()
        val u = _ui.value
        val pub = SimulatorTelemetryPush.publishIdleClear(
          mqttHost = u.simMqttHost,
          mqttPort = mqttPortValue(u.simMqttPort),
          mqttUsername = mqttUsernameOrNil(u.simMqttUsername),
          mqttPassword = mqttPasswordOrNil(u.simMqttPassword),
          deviceId = state.identity.deviceId,
        )
        _ui.update {
          it.copy(
            simCookingOn = false,
            cookingSessionStartedAtMillis = null,
            sessionElapsedSeconds = 0,
            simBusy = false,
          )
        }
        logTelemetryIdleSuccess(deviceId = state.identity.deviceId, pub = pub)
      }
    } catch (e: Exception) {
      _ui.update {
        it.copy(
          simLastError = e.message ?: e::class.java.simpleName,
          simBusy = false,
          simCookingOn = if (enabled) false else it.simCookingOn,
          cookingSessionStartedAtMillis = if (enabled) null else it.cookingSessionStartedAtMillis,
          sessionElapsedSeconds = if (enabled) 0 else it.sessionElapsedSeconds,
        )
      }
      if (enabled) {
        cookingTickerJob?.cancel()
      }
      appendLog("simulator telemetry error: ${e.message ?: e::class.java.simpleName}")
    }
  }

  private suspend fun pushActiveCookingTelemetryIfNeeded() {
    if (!_ui.value.simCookingOn || _ui.value.cookingSessionStartedAtMillis == null) return
    _ui.update { it.copy(simLastError = null, simBusy = true) }
    try {
      val u = _ui.value
      val start = Instant.ofEpochMilli(u.cookingSessionStartedAtMillis!!)
      val end = plannedSessionEnd(start, u.simDurationMin)
      val recipe = normalizedRecipeName(u.simRecipeName)
      val pub = SimulatorTelemetryPush.publishCooking(
        mqttHost = u.simMqttHost,
        mqttPort = mqttPortValue(u.simMqttPort),
        mqttUsername = mqttUsernameOrNil(u.simMqttUsername),
        mqttPassword = mqttPasswordOrNil(u.simMqttPassword),
        deviceId = state.identity.deviceId,
        recipeName = recipe,
        currentTemp = u.simulatedCurrentTempC,
        targetTemp = u.simTargetTempC,
        cookingStart = start,
        plannedEnd = end,
      )
      logTelemetryMqttSuccess(
        deviceId = state.identity.deviceId,
        recipe = recipe,
        currentTemp = u.simulatedCurrentTempC,
        targetTemp = u.simTargetTempC,
        cookingStart = start,
        plannedEnd = end,
        pub = pub,
      )
      val now = System.currentTimeMillis()
      if (remainingSeconds(now) == 0) {
        _ui.update { it.copy(simCookingOn = false, cookingSessionStartedAtMillis = null, sessionElapsedSeconds = 0) }
        cookingTickerJob?.cancel()
      }
    } catch (e: Exception) {
      _ui.update { it.copy(simLastError = e.message ?: e::class.java.simpleName) }
      appendLog("simulator telemetry error: ${e.message ?: e::class.java.simpleName}")
    } finally {
      _ui.update { it.copy(simBusy = false) }
    }
  }

  private fun restartCookingTicker() {
    cookingTickerJob?.cancel()
    cookingTickerJob = viewModelScope.launch {
      while (isActive && _ui.value.simCookingOn && _ui.value.cookingSessionStartedAtMillis != null) {
        delay(1000)
        tickCookingSimulation()
      }
    }
  }

  private fun plannedSessionEnd(start: Instant, durationMin: Int): Instant =
    start.plusSeconds(durationMin * 60L)

  private fun remainingSeconds(nowMillis: Long): Int {
    val start = _ui.value.cookingSessionStartedAtMillis ?: return 0
    val total = _ui.value.simDurationMin * 60
    val elapsed = ((nowMillis - start) / 1000L).toInt()
    return maxOf(0, total - elapsed)
  }

  private fun mmss(totalSec: Int): String {
    val m = totalSec / 60
    val s = totalSec % 60
    return String.format(Locale.US, "%d:%02d", m, s)
  }

  private fun initialSimulatedTemp(target: Int): Int {
    val candidate = target - 50
    val v = maxOf(40, candidate)
    return minOf(v, target - 1)
  }

  private fun normalizedRecipeName(raw: String): String {
    val t = raw.trim()
    return if (t.isEmpty()) "Test recipe" else t
  }

  private fun mqttPortValue(portStr: String): Int =
    portStr.trim().toIntOrNull() ?: 1883

  private fun mqttUsernameOrNil(u: String): String? {
    val t = u.trim()
    return if (t.isEmpty()) null else t
  }

  private fun mqttPasswordOrNil(p: String): String? {
    val t = p.trim()
    return if (t.isEmpty()) null else t
  }

  private val telemetryLogFmt: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT

  private fun logTelemetryMqttSuccess(
    deviceId: String,
    recipe: String,
    currentTemp: Int,
    targetTemp: Int,
    cookingStart: Instant,
    plannedEnd: Instant,
    pub: SimulatorTelemetryPush.TelemetryPublishResult,
  ) {
    val esc = recipe.replace("\"", "'")
    appendLog(
      "telemetry MQTT topic=${pub.topic} device_id=$deviceId temp_act=$currentTemp temp_tgt=$targetTemp " +
        "start=${telemetryLogFmt.format(cookingStart)} end=${telemetryLogFmt.format(plannedEnd)} recipe=\"$esc\"",
    )
  }

  private fun logTelemetryIdleSuccess(deviceId: String, pub: SimulatorTelemetryPush.TelemetryPublishResult) {
    appendLog("telemetry MQTT idle topic=${pub.topic} device_id=$deviceId")
  }
}
