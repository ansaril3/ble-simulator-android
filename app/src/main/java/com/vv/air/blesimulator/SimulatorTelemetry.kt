package com.vv.air.blesimulator

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeFormatter

private val isoFormatter: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT

private fun iso8601(instant: Instant): String = isoFormatter.format(instant)

private fun telemetryTopic(deviceId: String) = "airfryer/$deviceId/telemetry"

object SimulatorTelemetryPush {
  data class TelemetryPublishResult(val topic: String)

  class PushError(message: String) : Exception(message)

  suspend fun publishCooking(
    mqttHost: String,
    mqttPort: Int,
    mqttUsername: String?,
    mqttPassword: String?,
    deviceId: String,
    recipeName: String,
    currentTemp: Int,
    targetTemp: Int,
    cookingStart: Instant,
    plannedEnd: Instant,
  ): TelemetryPublishResult {
    val topic = telemetryTopic(deviceId)
    val now = Instant.now()
    val body = JSONObject()
    body.put("device_id", deviceId)
    body.put("timestamp", iso8601(now))
    body.put("state", "cooking")
    body.put("SKU", 1_234_567_890)
    body.put("recipe_name", recipeName)
    body.put("temperature_actual", currentTemp)
    body.put("temperature_target", targetTemp)
    body.put("cooking_start_time", iso8601(cookingStart))
    body.put("planned_end_time", iso8601(plannedEnd))
    body.put("wifi_signal_dbm", -58)
    body.put("errors", JSONArray())
    val json = body.toString()
    withContext(Dispatchers.IO) {
      SimulatorMqttOneShot.publishJsonBlocking(mqttHost, mqttPort, mqttUsername, mqttPassword, topic, json)
    }
    return TelemetryPublishResult(topic)
  }

  suspend fun publishIdleClear(
    mqttHost: String,
    mqttPort: Int,
    mqttUsername: String?,
    mqttPassword: String?,
    deviceId: String,
  ): TelemetryPublishResult {
    val topic = telemetryTopic(deviceId)
    val now = Instant.now()
    val body = JSONObject()
    body.put("device_id", deviceId)
    body.put("timestamp", iso8601(now))
    body.put("state", "idle")
    body.put("SKU", 0)
    body.put("recipe_name", "")
    body.put("temperature_actual", 24)
    body.put("temperature_target", 180)
    body.put("cooking_start_time", iso8601(now))
    body.put("planned_end_time", iso8601(now))
    body.put("wifi_signal_dbm", -58)
    body.put("errors", JSONArray())
    val json = body.toString()
    withContext(Dispatchers.IO) {
      SimulatorMqttOneShot.publishJsonBlocking(mqttHost, mqttPort, mqttUsername, mqttPassword, topic, json)
    }
    return TelemetryPublishResult(topic)
  }
}

object SimulatorOtaStatusPush {
  data class StatusPublishResult(val topic: String)

  private fun topic(deviceId: String) = "airfryer/$deviceId/ota/status"

  suspend fun publish(
    mqttHost: String,
    mqttPort: Int,
    mqttUsername: String?,
    mqttPassword: String?,
    deviceId: String,
    targetVersion: String,
    status: String,
    progress: Int,
    message: String? = null,
  ): StatusPublishResult {
    val t = topic(deviceId)
    val body = JSONObject()
    body.put("type", "ota_status")
    body.put("device_id", deviceId)
    body.put("target_version", targetVersion)
    body.put("status", status)
    body.put("progress", progress.coerceIn(0, 100))
    if (message != null) body.put("message", message)
    val json = body.toString()
    withContext(Dispatchers.IO) {
      SimulatorMqttOneShot.publishJsonBlocking(mqttHost, mqttPort, mqttUsername, mqttPassword, t, json)
    }
    return StatusPublishResult(t)
  }
}
