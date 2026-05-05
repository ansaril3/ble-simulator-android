package com.vv.air.blesimulator

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Base64
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyPair

class BlePeripheralSimulator(
  private val appContext: Context,
  private val log: (String) -> Unit,
  private val state: SimulatorState,
) {
  private val mainHandler = Handler(Looper.getMainLooper())

  private val bluetoothManager: BluetoothManager =
    appContext.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager

  private val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager.adapter

  private var advertiser: BluetoothLeAdvertiser? = null
  private var gattServer: BluetoothGattServer? = null

  private var challengeChar: BluetoothGattCharacteristic? = null
  private var appToDeviceChar: BluetoothGattCharacteristic? = null
  private var deviceToAppChar: BluetoothGattCharacteristic? = null
  private var mfgSnapshotChar: BluetoothGattCharacteristic? = null

  private val notifyChallengeSubscribers = LinkedHashSet<BluetoothDevice>()
  private val notifyDeviceToAppSubscribers = LinkedHashSet<BluetoothDevice>()

  private var deviceEphemeralKeyPair: KeyPair? = null

  private var pairingExpiryRunnable: Runnable? = null

  val isBluetoothEnabled: Boolean
    get() = bluetoothAdapter?.isEnabled == true

  var isAdvertising: Boolean = false
    private set

  private val advertiseCallback = object : AdvertiseCallback() {
    override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
      isAdvertising = true
      log("Advertising started.")
    }

    override fun onStartFailure(errorCode: Int) {
      isAdvertising = false
      log("Advertising failed: $errorCode")
    }
  }

  fun start() {
    if (isAdvertising) return
    val adapter = bluetoothAdapter ?: run {
      log("Bluetooth adapter unavailable.")
      return
    }
    if (!adapter.isEnabled) {
      log("Bluetooth is off.")
      return
    }
    advertiser = adapter.bluetoothLeAdvertiser
    if (advertiser == null) {
      log("BLE advertiser unavailable (device may not support peripheral mode).")
      return
    }

    state.beginPairingSession()
    deviceEphemeralKeyPair = null
    rebuildGatt()
    schedulePairingExpiry()

    val localName = "${state.identity.model}-${state.identity.deviceId}"
    trySetAdapterName(adapter, localName)

    val settings = AdvertiseSettings.Builder()
      .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
      .setConnectable(true)
      .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
      .build()

    val data = AdvertiseData.Builder()
      .setIncludeDeviceName(true)
      .addServiceUuid(ParcelUuid(BleUuids.SERVICE_AIR_FRYER))
      .build()

    advertiser?.startAdvertising(settings, data, advertiseCallback)
    log("Advertising: local name + service UUID only (manufacturer JSON is on AAF4).")
    log("Started advertising as $localName.")
  }

  /** Full stop: advertising + GATT (user pressed Stop). */
  fun stop() {
    cancelPairingExpiry()
    advertiser?.stopAdvertising(advertiseCallback)
    advertiser = null
    isAdvertising = false
    notifyChallengeSubscribers.clear()
    notifyDeviceToAppSubscribers.clear()
    try {
      gattServer?.close()
    } catch (_: Throwable) {
    }
    gattServer = null
    challengeChar = null
    appToDeviceChar = null
    deviceToAppChar = null
    mfgSnapshotChar = null
    log("Stopped advertising.")
  }

  /** Stop advertising only (pairing window / factory reset); keeps GATT server open like iOS. */
  private fun stopAdvertisingOnly() {
    cancelPairingExpiry()
    advertiser?.stopAdvertising(advertiseCallback)
    advertiser = null
    isAdvertising = false
    log("Stopped advertising.")
  }

  fun factoryReset() {
    stopAdvertisingOnly()
    state.factoryReset()
    state.beginPairingSession()
    rebuildGatt()
    log("Factory reset: pairing mode, new challenge.")
  }

  fun applyDeviceId(deviceId: String) {
    state.setIdentity(deviceId = deviceId.trim())
    rebuildGatt()
    log("device_id set to ${state.identity.deviceId}")
  }

  fun applyFirmwareVersion(raw: String) {
    val before = state.identity.fwVersion
    state.applyFirmwareVersion(raw)
    if (state.identity.fwVersion == before) return
    log("fw_version set to ${state.identity.fwVersion} (GATT AAF4 / OTA current)")
  }

  @SuppressLint("MissingPermission")
  private fun trySetAdapterName(adapter: BluetoothAdapter, name: String) {
    try {
      if (!adapter.setName(name)) {
        log("BluetoothAdapter.setName(\"$name\") returned false; scanner may show phone name.")
      }
    } catch (e: Throwable) {
      log("Could not set Bluetooth adapter name to \"$name\" (${e.message ?: "restricted"}); scanner may show phone name.")
    }
  }

  private fun schedulePairingExpiry() {
    cancelPairingExpiry()
    val r = Runnable {
      if (state.pairingWindowExpired()) {
        log("Pairing window expired (10 min). Stopping advertising.")
        stopAdvertisingOnly()
      }
    }
    pairingExpiryRunnable = r
    mainHandler.postDelayed(r, LabDefaults.PAIRING_WINDOW_SEC * 1000)
  }

  private fun cancelPairingExpiry() {
    pairingExpiryRunnable?.let { mainHandler.removeCallbacks(it) }
    pairingExpiryRunnable = null
  }

  @SuppressLint("MissingPermission")
  private fun rebuildGatt() {
    val adapter = bluetoothAdapter ?: return

    try {
      gattServer?.close()
    } catch (_: Throwable) {
    }
    gattServer = null
    notifyChallengeSubscribers.clear()
    notifyDeviceToAppSubscribers.clear()

    val server = bluetoothManager.openGattServer(appContext, gattCallback)
    gattServer = server

    val challenge = BluetoothGattCharacteristic(
      BleUuids.CHAR_CHALLENGE,
      BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
      BluetoothGattCharacteristic.PERMISSION_READ,
    )
    challenge.addDescriptor(cccd())

    val appToDev = BluetoothGattCharacteristic(
      BleUuids.CHAR_APP_TO_DEVICE,
      BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
      BluetoothGattCharacteristic.PERMISSION_WRITE,
    )

    val devToApp = BluetoothGattCharacteristic(
      BleUuids.CHAR_DEVICE_TO_APP,
      BluetoothGattCharacteristic.PROPERTY_NOTIFY,
      0,
    )
    devToApp.addDescriptor(cccd())

    val mfg = BluetoothGattCharacteristic(
      BleUuids.CHAR_MANUFACTURER_SNAPSHOT,
      BluetoothGattCharacteristic.PROPERTY_READ,
      BluetoothGattCharacteristic.PERMISSION_READ,
    )

    val svc = BluetoothGattService(BleUuids.SERVICE_AIR_FRYER, BluetoothGattService.SERVICE_TYPE_PRIMARY)
    svc.addCharacteristic(challenge)
    svc.addCharacteristic(appToDev)
    svc.addCharacteristic(devToApp)
    svc.addCharacteristic(mfg)

    server.addService(svc)

    challengeChar = challenge
    appToDeviceChar = appToDev
    deviceToAppChar = devToApp
    mfgSnapshotChar = mfg

    log("GATT ready: AAF0 service, AAF1/2/3/4 characteristics.")
  }

  private fun cccd(): BluetoothGattDescriptor {
    return BluetoothGattDescriptor(
      BleUuids.CCCD,
      BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
    )
  }

  private val gattCallback = object : BluetoothGattServerCallback() {
    override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
      val stateStr = if (newState == BluetoothGatt.STATE_CONNECTED) "connected" else "disconnected"
      log("Central ${device.address} $stateStr (status=$status)")
      if (newState != BluetoothGatt.STATE_CONNECTED) {
        notifyChallengeSubscribers.remove(device)
        notifyDeviceToAppSubscribers.remove(device)
      }
    }

    override fun onCharacteristicReadRequest(
      device: BluetoothDevice,
      requestId: Int,
      offset: Int,
      characteristic: BluetoothGattCharacteristic,
    ) {
      val server = gattServer ?: return
      val value = when (characteristic.uuid) {
        BleUuids.CHAR_CHALLENGE -> challengeJson().toByteArray(StandardCharsets.UTF_8)
        BleUuids.CHAR_MANUFACTURER_SNAPSHOT -> manufacturerJson().toByteArray(StandardCharsets.UTF_8)
        else -> null
      }
      if (value == null) {
        server.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
        return
      }
      if (offset > value.size) {
        server.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
        return
      }
      val slice = value.copyOfRange(offset, value.size)
      server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
    }

    override fun onCharacteristicWriteRequest(
      device: BluetoothDevice,
      requestId: Int,
      characteristic: BluetoothGattCharacteristic,
      preparedWrite: Boolean,
      responseNeeded: Boolean,
      offset: Int,
      value: ByteArray,
    ) {
      val server = gattServer ?: return
      if (characteristic.uuid != BleUuids.CHAR_APP_TO_DEVICE) {
        if (responseNeeded) {
          server.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
        }
        return
      }

      handleAppPayload(value)
      if (responseNeeded) {
        server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
      }
    }

    override fun onDescriptorWriteRequest(
      device: BluetoothDevice,
      requestId: Int,
      descriptor: BluetoothGattDescriptor,
      preparedWrite: Boolean,
      responseNeeded: Boolean,
      offset: Int,
      value: ByteArray,
    ) {
      val server = gattServer ?: return
      if (descriptor.uuid != BleUuids.CCCD) {
        if (responseNeeded) server.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
        return
      }

      val enable = value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
        value.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)

      when (descriptor.characteristic.uuid) {
        BleUuids.CHAR_CHALLENGE -> {
          if (enable) {
            notifyChallengeSubscribers.add(device)
            log("Central subscribed to AAF1 (challenge).")
            notifyChallenge(device)
          } else {
            notifyChallengeSubscribers.remove(device)
            log("Central unsubscribed from AAF1 (challenge).")
          }
        }

        BleUuids.CHAR_DEVICE_TO_APP -> {
          if (enable) {
            notifyDeviceToAppSubscribers.add(device)
            log("Central subscribed to AAF3 (device→app).")
          } else {
            notifyDeviceToAppSubscribers.remove(device)
            log("Central unsubscribed from AAF3 (device→app).")
          }
        }
      }

      if (responseNeeded) server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
    }
  }

  @SuppressLint("MissingPermission")
  private fun notifyDeviceToApp(json: String) {
    val server = gattServer ?: return
    val ch = deviceToAppChar ?: return
    val bytes = json.toByteArray(StandardCharsets.UTF_8)
    ch.value = bytes
    for (d in notifyDeviceToAppSubscribers) {
      server.notifyCharacteristicChanged(d, ch, false)
    }
  }

  @SuppressLint("MissingPermission")
  private fun notifyChallenge(device: BluetoothDevice) {
    val server = gattServer ?: return
    val ch = challengeChar ?: return
    val bytes = challengeJson().toByteArray(StandardCharsets.UTF_8)
    ch.value = bytes
    server.notifyCharacteristicChanged(device, ch, false)
  }

  private fun manufacturerJson(): String {
    val obj = JSONObject()
    obj.put("device_id", state.identity.deviceId)
    obj.put("model", state.identity.model)
    obj.put("fw_version", state.identity.fwVersion)
    obj.put("public_key_id", state.identity.publicKeyId)
    obj.put("pairing_mode", true)
    return obj.toString()
  }

  private fun challengeJson(): String {
    val obj = JSONObject()
    obj.put("type", "challenge")
    obj.put("device_id", state.identity.deviceId)
    obj.put("nonce", state.currentNonce)
    obj.put("public_key_id", state.identity.publicKeyId)
    return obj.toString()
  }

  private fun handleAppPayload(data: ByteArray) {
    val raw = try {
      String(data, StandardCharsets.UTF_8)
    } catch (_: Exception) {
      log("Invalid UTF-8 from central.")
      return
    }

    val obj = try {
      JSONObject(raw)
    } catch (_: Exception) {
      log("Invalid JSON from central.")
      state.recordFailedPairing()
      return
    }

    val type = obj.optString("type", "")
    when (type) {
      "auth_response" -> {
        state.setSessionKey(null)
        deviceEphemeralKeyPair = null
        state.markAuthenticated()
        notifyDeviceToApp(JSONObject(mapOf("type" to "auth_result", "status" to "ok")).toString())
        log("auth_response → auth_result ok")
      }

      "key_negotiation" -> {
        if (!state.authenticated) {
          log("key_negotiation rejected: not authenticated")
          return
        }
        val nonceApp = obj.optString("nonce_app", "")
        val peerB64 = obj.optString("ephemeral_public", "")
        if (nonceApp.isBlank() || peerB64.isBlank()) {
          log("key_negotiation: missing fields")
          return
        }
        try {
          val peerPub = SessionCrypto.decodePeerPublicKeyX963Base64(peerB64)
          val kp = SessionCrypto.generateEphemeralKeyPair()
          val secret = SessionCrypto.ecdhSharedSecret(kp.private, peerPub)
          val key = SessionCrypto.deriveSessionKey(state.currentNonce, nonceApp, secret)
          state.setSessionKey(key)
          deviceEphemeralKeyPair = kp
          val reply = JSONObject()
          reply.put("type", "key_negotiation_reply")
          reply.put("ephemeral_public", SessionCrypto.encodePublicKeyX963Base64(kp))
          notifyDeviceToApp(reply.toString())
          log("key_negotiation → session key derived")
        } catch (e: Exception) {
          log("key_negotiation error: ${e.message ?: e::class.java.simpleName}")
        }
      }

      "wifi_config" -> {
        val ivB64 = obj.optString("iv_b64", "")
        val ctB64 = obj.optString("ct_b64", "")
        val hasPlaintextSsidField = obj.has("ssid") && !obj.isNull("ssid")
        val sk = state.sessionKey
        if (ivB64.isNotBlank() && ctB64.isNotBlank() && sk != null) {
          try {
            val iv = Base64.decode(ivB64, Base64.DEFAULT)
            val ct = Base64.decode(ctB64, Base64.DEFAULT)
            val plain = SessionCrypto.aesCtrDecrypt(sk, iv, ct)
            val inner = JSONObject(String(plain, StandardCharsets.UTF_8))
            val ssid = inner.optString("ssid", "")
            val password = inner.optString("password", "")
            val country = inner.optString("country_code", "")
            state.markWifiConfigured(ssid, password)
            val reply = JSONObject()
            reply.put("type", "wifi_status")
            reply.put("state", "connected")
            reply.put("ip", "192.168.1.45")
            reply.put("wifi_signal_dbm", -58)
            notifyDeviceToApp(reply.toString())
            log("wifi_config ssid=$ssid country=$country → connected")
          } catch (e: Exception) {
            val err = JSONObject()
            err.put("type", "wifi_status")
            err.put("state", "error")
            err.put("error_code", "decrypt_failed")
            notifyDeviceToApp(err.toString())
            log("wifi_config decrypt failed: ${e.message ?: e::class.java.simpleName}")
          }
          return
        }
        if (hasPlaintextSsidField) {
          val err = JSONObject()
          err.put("type", "wifi_status")
          err.put("state", "error")
          err.put("error_code", "encryption_required")
          notifyDeviceToApp(err.toString())
          log("wifi_config rejected: plaintext not allowed after pairing crypto")
          return
        }
        log("wifi_config: invalid payload")
      }

      "claim_token" -> {
        state.markClaimReceived()
        val reply = JSONObject()
        reply.put("type", "claim_token_status")
        reply.put("status", "received")
        notifyDeviceToApp(reply.toString())
        log("claim_token → received")
      }

      "ota_start" -> {
        if (!state.wifiConfigured) {
          val err = JSONObject()
          err.put("type", "ota_status")
          err.put("state", "error")
          err.put("error_code", "wifi_required")
          notifyDeviceToApp(err.toString())
          log("ota_start rejected: Wi‑Fi not configured (complete provisioning first).")
          return
        }
        val target = obj.optString("target_version", "").trim()
        if (target.isBlank()) {
          val err = JSONObject()
          err.put("type", "ota_status")
          err.put("state", "error")
          err.put("error_code", "bad_request")
          notifyDeviceToApp(err.toString())
          log("ota_start: missing target_version")
          return
        }
        val downloadUrl = obj.optString("download_url", "")
        val sha = obj.optString("sha256", "")
        log("ota_start target=$target download_url=${if (downloadUrl.isEmpty()) "—" else downloadUrl} sha256=${sha.take(8)}…")
        state.applyFirmwareVersion(target)
        val ok = JSONObject()
        ok.put("type", "ota_status")
        ok.put("state", "completed")
        ok.put("fw_version", target)
        notifyDeviceToApp(ok.toString())
      }

      else -> log("Unknown type: $type")
    }
  }
}
