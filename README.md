# Air BLE Simulator — Android (VV-AF-01)

This Android app emulates the smart air fryer **VV-AF-01** for mobile client development and for **embedded firmware engineers**: the same flows as on real hardware — BLE onboarding, Wi‑Fi, claim, firmware checks, OTA, barcode recipe resolution, cloud commands over MQTT, telemetry.

It is the Android analogue of the iOS lab app [ble-simulator](https://github.com/ansaril3/ble-simulator). Keep both simulators aligned when lab behavior changes.

**Normative contract specification** (source of truth for firmware and apps): the **airfryer** backend repo, [`docs/bluetooth.md`](https://github.com/ansaril3/airfryer/blob/main/docs/bluetooth.md). Below is a condensed summary plus how **this** simulator behaves; if anything disagrees, follow `bluetooth.md` and [`architecture.md`](https://github.com/ansaril3/airfryer/blob/main/docs/architecture.md).

In the Air multi-root workspace the same files live at `air-backend/docs/bluetooth.md` and `air-backend/docs/architecture.md`.

---

## 1. BLE: service, characteristics, message format

UUIDs in code are **provisional** (`BleUuids.kt`); the embedded team assigns production values — on device, keep the same **semantic** roles.

| UUID | Role |
|------|------|
| `0000AAF0-…` | Air fryer service |
| `0000AAF1-…` | **Challenge** — read + notify: JSON `type: challenge` |
| `0000AAF2-…` | **App → device** — write: JSON (`auth_response`, `key_negotiation`, encrypted `wifi_config`, `claim_token`, `ota_start`) |
| `0000AAF3-…` | **Device → app** — notify: replies (`auth_result`, `wifi_status`, `claim_token_status`, `ota_status`) |
| `0000AAF4-…` | **Manufacturer snapshot** — read: full advertising JSON per spec section 2.2 (ADV packet carries local name + service UUID only; JSON is exposed here) |

### 1.1 Advertising and identity

Per spec, in pairing mode advertising carries **Manufacturer Specific Data** (JSON): `device_id`, `model`, `fw_version`, `public_key_id`, `pairing_mode`. The simulator’s ADV packet uses **local name** + service UUID only; the same JSON is available by **reading AAF4**.

Default identity (`SimulatorState`): `device_id` `AFR-SIM001`, `model` `VV-AF-01`, `fw_version` `1.0.0`, `public_key_id` `pk-01`. Pairing window is **10 minutes**, then advertising stops (`LabDefaults.PAIRING_WINDOW_SEC`).

On some Android phones `BluetoothAdapter.setName` is restricted; a scanner may still show the phone’s Bluetooth name instead of `VV-AF-01-AFR-SIM001`. GATT and AAF4 remain the identity source.

### 1.2 Message flow (summary of `type` values)

Aligned with the table in `bluetooth.md` section 13:

- **`challenge`** (device → app, read/notify): `device_id`, `nonce`, `public_key_id`.
- **`auth_response`** (app → device): `signature`, `pairing_session_id` — after cloud `POST …/pairing/verify-challenge`. Real firmware verifies the signature (RS256/ES256). **The simulator does not verify** the signature and immediately sends `auth_result` with `status: ok`.
- **`auth_result`** (device → app): `status` (including `ok`).

Beyond the doc, the simulator and VV Air clients use a key exchange before Wi‑Fi:

- **`key_negotiation`** (app → device, only after successful auth): `nonce_app` (string), `ephemeral_public` (Base64, **X9.63** P-256 public key).
- **`key_negotiation_reply`** (device → app): `ephemeral_public` (Base64, device public key).

**Session key derivation** (same as iOS `AirFryerBleSessionCrypto` / Android `SessionCrypto`; firmware must match):

```text
session_key = SHA256( UTF8(nonce_device) || UTF8(nonce_app) || raw_bytes(ECDH_secret) )
```

Wi‑Fi payload encryption: **AES-CTR**, key `session_key` (32 bytes), **16-byte IV per message**, IV and ciphertext as Base64 in the outer JSON.

- **`wifi_config`** (app → device): wrapper  
  `{ "type": "wifi_config", "iv_b64": "<16-byte IV base64>", "ct_b64": "<ciphertext base64>" }`  
  Inner JSON after decrypt: `ssid`, `password`, `country_code` (as `bluetooth.md` section 3). **Plaintext without encryption** is rejected (`wifi_status` with `error_code: encryption_required`).
- **`wifi_status`** (device → app): `state: connected` and fields as in the spec, or `state: error` + `error_code`.
- **`claim_token`** / **`claim_token_status`**: as `bluetooth.md` section 4.

Implementation: `BlePeripheralSimulator.kt` (GATT + JSON), `SessionCrypto.kt` + `X963.kt` (ECDH / AES-CTR).

### 1.3 OTA over BLE (simulator / lab only)

In the product spec, **OTA is Wi‑Fi only**, not BLE (`bluetooth.md` sections 2.1 and 8). The simulator additionally accepts on **AAF2**:

```json
{
  "type": "ota_start",
  "target_version": "1.2.3",
  "download_url": "https://…",
  "sha256": "…"
}
```

Notify on **AAF3**: `type: ota_status`, `state: completed` and `fw_version`, or `state: error` (`wifi_required`, `bad_request`, …). Real hardware must download the image over Wi‑Fi and report progress to the cloud (see section 5).

---

## 2. Wi‑Fi: cloud, registration, device tokens

After receiving `claim_token` over BLE, the **device itself** (not the user’s app with an access token) calls the cloud:

- `POST /airfryer/device/register` with header `Authorization: Bearer <device_claim_token>` and body per section 5 of `bluetooth.md` (`device_id`, `model`, `fw_version`, `capabilities`, MACs, etc.).

Then token refresh (`POST /airfryer/device/token/refresh`), TTL policy in `bluetooth.md` section 6 and `architecture.md`.

The device **never** receives a long-lived user access token.

The lab app **acks `claim_token` over BLE** (`claim_token_status: received`) but does **not** call `device/register` — that HTTP path is firmware’s job after Wi‑Fi is up.

---

## 3. Barcode, SKU, and recipe on device

Normative: **`bluetooth.md` section 9** (QR vs barcode, camera normalization in section 14).

### 3.1 Barcode flow (packaging)

1. The scanner (camera) yields a code string (EAN/UPC-style numeric flow).
2. **Offline:** lookup in firmware **embedded table**. Catalog row format (UTF-8), spec example:  
   `(barcode, sku, recipe_name, temp, sec)` — e.g.  
   `4601234567890,1234567890,"Chicken Wings",180,420`  
   Simulator equivalent: `EmbeddedRecipeCatalog.kt` (e.g. code `1` → recipe with no HTTP).
3. **Online (if not in table):**  
   `GET https://<api-host>/airfryer/recipes/by-barcode/{code}`  
   No auth; path is normal URL path encoding. Header `Accept: application/json`.

Response (see section 9.4): minimum for logic — `recipe_name`, `recipe_body.temp`, `recipe_body.time_sec`; may also include `sku` / `SKU`, `version`, `image_url`. Unknown catalog codes may still return **HTTP 200** with mock fields and `version: 1.0-mock` — firmware should distinguish per product policy.

HTTP client: `SimulatorHttp.kt` (`RecipeByBarcodeFetch`).

### 3.2 QR

URL + Base64URL payload (v1, CRC32) — full detail in sections 9.2–9.3. Both QR and barcode converge to **one internal recipe JSON** (section 9.5). The lab UI only exercises the barcode / HTTP path.

### 3.3 SKU in telemetry

The telemetry example in section 7 includes numeric **`SKU`**. After resolving a recipe, firmware should set the actual SKU in publishes for the active cook. The simulator currently publishes a fixed lab SKU (`1234567890`) while cooking (`SimulatorTelemetry.kt`).

---

## 4. Recipe / cook parameters **from the app** (cloud → device)

Transport: **MQTT subscribe** on the device.

- **Topic:** `airfryer/{device_id}/commands`
- **QoS:** 1  
- **`cook_params_set`** (JSON):

```json
{
  "type": "cook_params_set",
  "cook_name": "Chicken Wings",
  "target_temp_c": 180,
  "target_time_sec": 480
}
```

The simulator applies fields to the UI (name, temperature, duration). On firmware, start or stage your cook state machine.

**`ota_start`** on the same topic (see section 5).

Listener: `SimulatorMqtt.kt` (`SimulatorMqttCommandListener`).

---

## 5. Firmware OTA (Wi‑Fi)

Normative: **`bluetooth.md` section 8**; API detail in `architecture.md`.

1. **Check:** `GET /airfryer/firmware/check?device_id=…&current_version=…` with `Authorization: Bearer <device_token>`, or public `GET /airfryer/firmware/available` (metadata, no token). The lab UI uses the public `firmware/available` endpoint (`FirmwareAvailableFetch`).
2. Download from `download_url`, verify `sha256`, dual-bank / rollback per product policy; **do not** apply OTA during an active cook.
3. **Cloud command (MQTT):** topic `airfryer/{device_id}/commands`, payload:

```json
{
  "type": "ota_start",
  "target_version": "1.2.3"
}
```

4. **OTA status to cloud (MQTT):** the simulator publishes to  
   `airfryer/{device_id}/ota/status`  
   JSON with fields such as `type: ota_status`, `device_id`, `target_version`, `status` (`downloading`, `applying`, `success`, `failed`), `progress` (0–100), optional `message`. The backend may subscribe (see backend `StartMQTTOtaStatusSubscriber`). Replicate on hardware if the cloud expects MQTT progress.

Lab-only **BLE `ota_start`** is in section 1.3 — handy for UI tests without the command broker.

---

## 6. Telemetry (device → cloud)

Normative: **`bluetooth.md` section 7**.

| Parameter | Value |
|-----------|--------|
| Topic | `airfryer/{device_id}/telemetry` |
| QoS | 1 |
| Retained | false |
| Timestamps in payload | UTC, ISO8601 |

Example cook fields: `device_id`, `timestamp`, `state` (`cooking`), `SKU`, `recipe_name`, `temperature_actual`, `temperature_target`, `cooking_start_time`, `planned_end_time`, `wifi_signal_dbm`, `errors`.

**Cadence:** spec says **every 30 s** while cooking; one final message after cook ends; **no** telemetry in idle.

**Simulator:** for lab convenience it sends periodic messages **every 10 s** during a simulated session (`MainViewModel` / `LabDefaults.CLOUD_TELEMETRY_INTERVAL_SEC`), plus on session start/stop. To clear the cloud “snapshot” it also publishes a message with **`state: idle`** (lab behavior; confirm with backend for your environment).

The VV Air client may use **`GET /airfryer/device/status`** (polling) instead of MQTT on the phone.

---

## 7. Lab cloud (backend): what you need to test

The **protocol** (paths, JSON, MQTT topics) is in sections 2–6 and `bluetooth.md`. To actually hit the deployed lab API you also need **host + MQTT login**. Copy `.env.example` → `.env` and set `MQTT_USERNAME` / `MQTT_PASSWORD` (same names as `air-backend`). Gradle injects them into `BuildConfig` at build time; host/port defaults stay in `LabDefaults.kt`.

| Setting | Lab default |
|---------|-------------|
| HTTP API (working) | `http://airfryer.caligram.site:8080` |
| MQTT host | `airfryer.caligram.site` |
| MQTT port | **1883**, plain TCP (`tcp://…`) |
| MQTT username / password | `.env` (`MQTT_USERNAME`, `MQTT_PASSWORD`) — not committed |

**Anonymous MQTT is rejected** (CONNACK 5). Username and password are required.

### 7.1 Auth: keys you do *not* need vs tokens you *do*

| Call | Auth |
|------|------|
| `GET /airfryer/firmware/available` | **None** |
| `GET /airfryer/recipes/by-barcode/{code}` | **None** |
| MQTT publish `…/telemetry`, `…/ota/status`; subscribe `…/commands` | **MQTT user + password** (`.env`) |
| `GET /airfryer/firmware/check` | `Authorization: Bearer <device_token>` after `device/register` |
| `POST /airfryer/device/register` | `Authorization: Bearer <claim_token>` from the **phone pairing** flow (cloud issues it; not a static secret in this repo) |
| `GET /airfryer/device/status` | **User** session JWT (phone app), not a device token |

There is **no extra API key** in this README for firmware HTTP. Pairing/claim tokens are minted at runtime (user logs into VV Air → BLE challenge → cloud claim). This simulator **does not** call `device/register`; firmware must.

Quick checks (no claim token):

```bash
curl -sS http://airfryer.caligram.site:8080/health
curl -sS -H 'Accept: application/json' http://airfryer.caligram.site:8080/airfryer/firmware/available
curl -sS -H 'Accept: application/json' http://airfryer.caligram.site:8080/airfryer/recipes/by-barcode/4601234567890
```

### 7.2 TLS / HTTPS caveat (lab)

The app default HTTP base `https://airfryer.caligram.site` (port **443**) currently fails TLS (certificate does not match the host; CDN returns HTTP 400). The Go API on **`:8080` over HTTP** is what works for lab.

`firmware/available` still advertises `download_url` as `https://airfryer.caligram.site/airfryer/ota/` — that HTTPS URL has the same cert problem. For a lab OTA download use `http://airfryer.caligram.site:8080/airfryer/ota/` until TLS is fixed.

MQTT **8883** TLS handshake did not complete from a typical client; use **1883** for lab.

In the Android UI, set **API base** to `http://airfryer.caligram.site:8080` if firmware/barcode HTTP fails. MQTT user/pass come from `.env` at build time (then persist in the form via `SimulatorPrefs`).

---

## 8. Build and run

- Copy `.env.example` to `.env` and fill `MQTT_USERNAME` / `MQTT_PASSWORD` before building.
- Open this repo in Android Studio; build for a **physical Android phone** with BLE (GATT **peripheral / advertise** is limited or missing on many AVDs).
- Android 12+: grant runtime **Nearby devices** (Connect / Advertise). The app has a permission request button.
- In the form, set **HTTP API base** and **MQTT** as in section 7. This lab client uses **plain TCP** (`tcp://host:port`).

Non-secret defaults: `LabDefaults.kt`. HTTP/MQTT fields persist via `SimulatorPrefs.kt`.

Emulator is useful for UI, HTTP, and MQTT without radio. For real GATT/ADV, use a physical device.

### Factory reset (UI button)

In the **Reset** section, **Factory reset** mimics a user-triggered full device reset for pairing tests.

**What the simulator does** (`BlePeripheralSimulator` / `SimulatorState`):

- Stops BLE advertising.
- Clears pairing-related state: not authenticated, Wi‑Fi not marked configured, claim token not received, BLE **session key** removed, **last provisioned Wi‑Fi SSID/password** cleared from memory.
- Rotates the **challenge nonce** and starts a fresh pairing window (`beginPairingSession`).
- Rebuilds the GATT table so reads/notifications reflect the new state.

**What is *not* cleared:** `device_id`, `model`, `fw_version`, and `public_key_id` stay as shown in the Device section (same rule as `bluetooth.md` section 10: advertising identity fields do not change after factory reset).

**Firmware reference:** a real factory reset must also wipe cloud credentials on the device (`device_token`, `refresh_token`), clear user binding locally, and return to **Pairing** advertising; see **`bluetooth.md` section 10** for the full list. After reset, the phone must run onboarding again from discovery/challenge.

---

## 9. Hardware porting checklist

- [ ] Same **semantic** GATT roles (even if UUIDs differ): challenge, command write, notify responses, manufacturer snapshot as needed. Prefer **Manufacturer Specific Data** in ADV on real hardware (`bluetooth.md` §2.2); AAF4 is a lab workaround.
- [ ] Challenge → cloud → `auth_response`; **verify signature**; **ECDH + AES-CTR** for `wifi_config`; reject plaintext once crypto is required.
- [ ] `claim_token` → **`POST /airfryer/device/register`** with claim token → device token refresh. Never store a user access token on the fryer.
- [ ] Barcode table + `GET …/by-barcode/{code}` + unified internal recipe format; SKU in telemetry.
- [ ] Subscribe to **`airfryer/{device_id}/commands`**: `cook_params_set`, `ota_start`.
- [ ] OTA over Wi‑Fi + publish **`airfryer/{device_id}/ota/status`** (if integrating with the current backend). Do not apply OTA during an active cook.
- [ ] Publish **`airfryer/{device_id}/telemetry`** per section 7 with the required interval (**30 s** in spec, not the lab 10 s) and a final message; no idle telemetry unless your backend snapshot policy requires it.
- [ ] **Factory reset** clears tokens, Wi‑Fi, pairing/crypto state, and re-enters pairing mode per `bluetooth.md` section 10 (simulator UI documents lab subset above).

When contracts change, update **`air-backend/docs/bluetooth.md`** and align **air-ios**, [ble-simulator](https://github.com/ansaril3/ble-simulator), and this repo.
