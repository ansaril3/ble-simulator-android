package com.vv.air.blesimulator

/**
 * Same lab defaults as iOS [BleSimulatorDefaults] in air-ble-simulator.
 * Keep simulated FW below server `latest_version` for OTA checks.
 */
object LabDefaults {
  const val SIMULATED_FW_VERSION = "1.0.0"

  const val TELEMETRY_API_BASE_URL = "https://airfryer.caligram.site"
  const val MQTT_BROKER_HOST = "airfryer.caligram.site"
  const val MQTT_BROKER_PORT = "1883"

  /** From `.env` / `MQTT_USERNAME` at build time (`BuildConfig`). */
  val MQTT_USERNAME: String = BuildConfig.MQTT_USERNAME

  /** From `.env` / `MQTT_PASSWORD` at build time (`BuildConfig`). */
  val MQTT_PASSWORD: String = BuildConfig.MQTT_PASSWORD

  const val PAIRING_WINDOW_SEC = 600L
  const val CLOUD_TELEMETRY_INTERVAL_SEC = 10
}
