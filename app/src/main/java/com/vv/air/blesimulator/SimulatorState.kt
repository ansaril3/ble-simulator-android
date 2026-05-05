package com.vv.air.blesimulator

import java.security.SecureRandom

data class DeviceIdentity(
  val deviceId: String,
  val model: String,
  val fwVersion: String,
  val publicKeyId: String,
)

class SimulatorState(
  identity: DeviceIdentity = DeviceIdentity(
    deviceId = "AFR-SIM001",
    model = "VV-AF-01",
    fwVersion = Defaults.SIMULATED_FW_VERSION,
    publicKeyId = "pk-01",
  ),
) {
  var identity: DeviceIdentity = identity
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

  fun beginPairingSession() {
    rotateChallenge()
  }

  fun factoryReset() {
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
    identity = identity.copy(
      deviceId = deviceId ?: identity.deviceId,
      fwVersion = fwVersion ?: identity.fwVersion,
    )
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

  private fun makeNonce(): String {
    val bytes = ByteArray(8)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { b -> "%02x".format(b) }
  }
}

object Defaults {
  const val SIMULATED_FW_VERSION = "1.0.0"
}

