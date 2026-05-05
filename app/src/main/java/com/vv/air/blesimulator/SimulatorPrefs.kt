package com.vv.air.blesimulator

import android.content.Context

/**
 * Persists the same fields as iOS @AppStorage keys in ContentView.
 */
class SimulatorPrefs(context: Context) {
  private val p = context.applicationContext.getSharedPreferences("air_ble_sim", Context.MODE_PRIVATE)

  var telemetryBaseUrl: String
    get() = p.getString(KEY_BASE, LabDefaults.TELEMETRY_API_BASE_URL) ?: LabDefaults.TELEMETRY_API_BASE_URL
    set(v) { p.edit().putString(KEY_BASE, v).apply() }

  var mqttHost: String
    get() = p.getString(KEY_MQTT_HOST, LabDefaults.MQTT_BROKER_HOST) ?: LabDefaults.MQTT_BROKER_HOST
    set(v) { p.edit().putString(KEY_MQTT_HOST, v).apply() }

  var mqttPort: String
    get() = p.getString(KEY_MQTT_PORT, LabDefaults.MQTT_BROKER_PORT) ?: LabDefaults.MQTT_BROKER_PORT
    set(v) { p.edit().putString(KEY_MQTT_PORT, v).apply() }

  var mqttUsername: String
    get() = p.getString(KEY_MQTT_USER, LabDefaults.MQTT_USERNAME) ?: LabDefaults.MQTT_USERNAME
    set(v) { p.edit().putString(KEY_MQTT_USER, v).apply() }

  var mqttPassword: String
    get() = p.getString(KEY_MQTT_PASS, LabDefaults.MQTT_PASSWORD) ?: LabDefaults.MQTT_PASSWORD
    set(v) { p.edit().putString(KEY_MQTT_PASS, v).apply() }

  companion object {
    private const val KEY_BASE = "sim_telemetry_base_url"
    private const val KEY_MQTT_HOST = "sim_mqtt_host"
    private const val KEY_MQTT_PORT = "sim_mqtt_port"
    private const val KEY_MQTT_USER = "sim_mqtt_username"
    private const val KEY_MQTT_PASS = "sim_mqtt_password"
  }
}
