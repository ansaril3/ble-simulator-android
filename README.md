# ble-simulator-android

Android BLE peripheral simulator for **VV-AF-01** (Smart Air Fryer).

This app is an Android analogue of the iOS app in `../air-ble-simulator/`.
Contract source of truth: `../air-backend/docs/bluetooth.md`.

## What it simulates

Parity target: iOS app `../air-ble-simulator/` (same defaults, MQTT topics, HTTP paths, and UI flow in English).

- BLE peripheral advertising local name + service UUID (no manufacturer JSON in the ADV packet, same as iOS simulator).
- GATT service `0000AAF0-0000-1000-8000-00805F9B34FB` with characteristics:
  - `AAF1` challenge (read + notify)
  - `AAF2` app → device JSON (write)
  - `AAF3` device → app JSON (notify)
  - `AAF4` manufacturer snapshot JSON (read)
- Pairing crypto:
  - ECDH P‑256 (X9.63 public keys, Base64)
  - `session_key = SHA256( nonce_device || nonce_app || ECDH_secret_bytes )`
  - Wi‑Fi payload: `AES-CTR` (256-bit key, 16-byte IV) with `iv_b64` + `ct_b64`
- JSON command handling: `auth_response`, `key_negotiation`, `wifi_config`, `claim_token`, `ota_start` (same responses as iOS).
- 10‑minute pairing window (stops advertising when expired).
- Cloud lab tools (same as iOS `ContentView`):
  - `GET /airfryer/firmware/available` and `GET /airfryer/recipes/by-barcode/{code}` (embedded barcode `1` table first)
  - MQTT QoS 1: `airfryer/{device_id}/telemetry` (cooking + idle clear), subscribe `…/commands` (`cook_params_set`, `ota_start`), publish `…/ota/status` during MQTT OTA simulation
  - Cooking session simulation (1 Hz temp ramp, 10 s telemetry cadence)
- Preferences: HTTP base URL and MQTT host/port/username/password (persisted like iOS `@AppStorage`).

## Build & run

- Open `ble-simulator-android/` in Android Studio.
- Use a **physical Android device** with Bluetooth.
- On Android 12+ grant runtime permissions: **Nearby devices** (Connect/Advertise).

## Notes

If something here disagrees with `bluetooth.md`, follow the doc.
