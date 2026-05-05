package com.vv.air.blesimulator

import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallback
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.util.UUID

private fun clientId(prefix: String): String {
  val hex = UUID.randomUUID().toString().replace("-", "").take(12)
  return "$prefix$hex"
}

object SimulatorMqttOneShot {
  class MqttFailure(message: String) : Exception(message)

  /**
   * Publishes JSON with QoS 1 on a fresh connection, then disconnects (same pattern as iOS CocoaMQTT one-shot).
   */
  fun publishJsonBlocking(
    host: String,
    port: Int,
    username: String?,
    password: String?,
    topic: String,
    jsonUtf8: String,
  ) {
    val trimmedHost = host.trim()
    if (trimmedHost.isEmpty()) throw MqttFailure("MQTT host is empty.")
    val serverUri = "tcp://$trimmedHost:$port"
    val client = MqttClient(serverUri, clientId("air-sim-"), MemoryPersistence())
    val opts = MqttConnectOptions().apply {
      isCleanSession = true
      keepAliveInterval = 60
      if (!username.isNullOrBlank()) {
        this.userName = username
        this.password = password?.toCharArray()
      }
    }
    try {
      client.connect(opts)
      val payload = jsonUtf8.toByteArray(Charsets.UTF_8)
      // Synchronous MqttClient.publish(topic, payload, qos, retained) blocks until QoS 1 is handed off
      // (Kotlin stubs may type the return as Unit; do not cast to IMqttToken).
      client.publish(topic, payload, 1, false)
    } finally {
      try {
        if (client.isConnected) client.disconnect()
      } catch (_: Throwable) {
      }
      try {
        client.close()
      } catch (_: Throwable) {
      }
    }
  }
}

/**
 * Subscribes to `airfryer/{device_id}/commands` (same as iOS SimulatorMqttCommandListener).
 */
class SimulatorMqttCommandListener(
  private val onLog: (String) -> Unit,
  private val onCookParamsSet: (RemoteCookParams) -> Unit,
  private val onOtaStart: (String) -> Unit,
) {
  data class RemoteCookParams(
    val cookName: String,
    val targetTempC: Int,
    val targetTimeSec: Int,
  )

  @Volatile
  private var client: MqttClient? = null

  @Synchronized
  fun start(
    host: String,
    port: Int,
    username: String?,
    password: String?,
    deviceId: String,
  ) {
    stop()
    val h = host.trim()
    val dev = deviceId.trim()
    if (h.isEmpty() || dev.isEmpty()) return

    val serverUri = "tcp://$h:$port"
    val mqtt = MqttClient(serverUri, clientId("air-sim-cmd-"), MemoryPersistence())
    val opts = MqttConnectOptions().apply {
      isCleanSession = true
      keepAliveInterval = 60
      if (!username.isNullOrBlank()) {
        this.userName = username
        this.password = password?.toCharArray()
      }
    }
    mqtt.setCallback(object : MqttCallback {
      override fun connectionLost(cause: Throwable?) {
        onLog("MQTT commands: disconnected (${cause?.message ?: "clean"}).")
      }

      override fun messageArrived(topic: String?, message: MqttMessage?) {
        val payload = message?.payload ?: return
        handleCommand(String(payload, Charsets.UTF_8))
      }

      override fun deliveryComplete(token: IMqttDeliveryToken?) {}
    })
    client = mqtt
    Thread {
      try {
        mqtt.connect(opts)
        onLog("MQTT commands: connected.")
        val topic = "airfryer/$dev/commands"
        mqtt.subscribe(topic, 1)
        onLog("MQTT commands: subscribed $topic")
      } catch (e: Exception) {
        onLog("MQTT commands: connect error: ${e.message ?: e::class.java.simpleName}")
        try {
          if (mqtt.isConnected) mqtt.disconnect()
        } catch (_: Throwable) {
        }
      }
    }.apply {
      isDaemon = true
      start()
    }
    onLog("MQTT commands: connecting to $h:$port …")
  }

  @Synchronized
  fun stop() {
    val c = client
    client = null
    if (c != null) {
      try {
        if (c.isConnected) c.disconnect()
      } catch (_: Throwable) {
      }
      try {
        c.close()
      } catch (_: Throwable) {
      }
    }
  }

  private fun handleCommand(json: String) {
    val obj = try {
      JSONObject(json)
    } catch (_: Exception) {
      onLog("MQTT commands: invalid JSON payload.")
      return
    }
    val type = obj.optString("type", "")
    when (type) {
      "cook_params_set" -> {
        val cookName = obj.optString("cook_name", "").trim()
        val tempC = intField(obj, "target_temp_c")
        val timeSec = intField(obj, "target_time_sec")
        if (tempC <= 0 || timeSec <= 0) {
          onLog("MQTT commands: cook_params_set missing or invalid target_temp_c / target_time_sec")
          return
        }
        val name = if (cookName.isEmpty()) "Custom cook" else cookName
        onCookParamsSet(RemoteCookParams(name, tempC, timeSec))
        onLog("MQTT commands: cook_params_set cook_name=$name target_temp_c=$tempC target_time_sec=$timeSec")
      }
      "ota_start" -> {
        val target = obj.optString("target_version", "").trim()
        if (target.isEmpty()) {
          onLog("MQTT commands: ota_start missing target_version")
          return
        }
        onLog("MQTT commands: ota_start target=$target")
        onOtaStart(target)
      }
      else -> onLog("MQTT commands: ignoring type=$type")
    }
  }

  private fun intField(obj: JSONObject, key: String): Int {
    if (!obj.has(key) || obj.isNull(key)) return 0
    return when (val v = obj.get(key)) {
      is Int -> v
      is Number -> v.toInt()
      is String -> v.trim().toIntOrNull() ?: 0
      else -> 0
    }
  }
}
