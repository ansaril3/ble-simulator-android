# ble-simulator-android

Android BLE peripheral simulator for **VV-AF-01** (Smart Air Fryer).

This app is an Android analogue of the iOS app in `../air-ble-simulator/`.
Contract source of truth: `../air-backend/docs/bluetooth.md`.

## What it simulates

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

## Build & run

- Open `ble-simulator-android/` in Android Studio.
- Use a **physical Android device** with Bluetooth.
- On Android 12+ grant runtime permissions: **Nearby devices** (Connect/Advertise).

## Notes

If something here disagrees with `bluetooth.md`, follow the doc.
