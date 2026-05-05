package com.vv.air.blesimulator

import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

data class DeviceIdentity(
  val deviceId: String,
  val model: String,
  val fwVersion: String,
  val publicKeyId: String,
)

/**
 * In-memory state aligned with iOS [AirFryerSimulatorState].
 */
class SimulatorState(
  identity: DeviceIdentity = DeviceIdentity(
    deviceId = "AFR-SIM001",
    model = "VV-AF-01",
    fwVersion = LabDefaults.SIMULATED_FW_VERSION,
    publicKeyId = "pk-01",
  ),
) {
  var identity: DeviceIdentity = identity
    private set

  var pairingExpiresAtMillis: Long? = null
    private set

  var lastWifiSsid: String = ""
    private set
  var lastWifiPassword: String = ""
    private set

  var authenticated: Boolean = false
    private set
  var wifiConfigured: Boolean = false
    private set
  var claimTokenReceived: Boolean = false
    private set

  var currentNonce: String = makeNonce()
    private set

  var sessionKey: ByteArray? = null
    private set

  private val failedPairingAttempts = AtomicInteger(0)

  fun failedPairingAttempts(): Int = failedPairingAttempts.get()

  fun beginPairingSession(durationSec: Long = LabDefaults.PAIRING_WINDOW_SEC) {
    pairingExpiresAtMillis = System.currentTimeMillis() + durationSec * 1000
    rotateChallenge()
  }

  fun pairingWindowExpired(nowMillis: Long = System.currentTimeMillis()): Boolean {
    val end = pairingExpiresAtMillis ?: return false
    return nowMillis >= end
  }

  fun factoryReset() {
    pairingExpiresAtMillis = null
    failedPairingAttempts.set(0)
    authenticated = false
    wifiConfigured = false
    claimTokenReceived = false
    sessionKey = null
    lastWifiSsid = ""
    lastWifiPassword = ""
    rotateChallenge()
  }

  fun rotateChallenge() {
    currentNonce = makeNonce()
  }

  fun setIdentity(deviceId: String? = null, fwVersion: String? = null) {
    val newId = deviceId?.trim()?.takeIf { it.isNotEmpty() } ?: identity.deviceId
    val newFw = fwVersion?.trim()?.takeIf { it.isNotEmpty() } ?: identity.fwVersion
    identity = identity.copy(deviceId = newId, fwVersion = newFw)
  }

  fun applyFirmwareVersion(raw: String) {
    val t = raw.trim()
    val v = if (t.isEmpty()) LabDefaults.SIMULATED_FW_VERSION else t
    if (v == identity.fwVersion) return
    identity = identity.copy(fwVersion = v)
  }

  fun markAuthenticated() {
    authenticated = true
  }

  fun setSessionKey(key: ByteArray?) {
    sessionKey = key
  }

  fun markWifiConfigured(ssid: String, password: String) {
    wifiConfigured = true
    lastWifiSsid = ssid
    lastWifiPassword = password
  }

  fun markClaimReceived() {
    claimTokenReceived = true
  }

  fun recordFailedPairing() {
    failedPairingAttempts.incrementAndGet()
  }

  private fun makeNonce(): String {
    val bytes = ByteArray(8)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { b -> "%02x".format(b) }
  }
}
