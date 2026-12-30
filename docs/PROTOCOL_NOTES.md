# OpenXtend Protocol & Hardware Findings

Live findings collected from a real **boAt Xtend** (Shenzhen DO Intelligent Technology / iDO, platform **ID206**, Realtek RTL8762D SoC) cross-referenced against [`d3nd3/toobur-veryfit-research`](https://github.com/d3nd3/toobur-veryfit-research) (`A200-PROTOCOL.md`, `DIAL.md`, `LATEST_SYNC_PARSING.md`) and `coolsteel712/VeryLoad`.

---

## 1. Live GATT Dump (boAt Xtend — Confirmed on Hardware)

```text
OpenXtend GATT Dump (3 services)
SVC 0x1800
  CHR 0x2A00 [R/W] desc=[]
  CHR 0x2A01 [R] desc=[]
  CHR 0x2A04 [R] desc=[]
  CHR 0x2AA6 [R] desc=[]
SVC 0x1801
  CHR 0x2A05 [I] desc=[0x2902]
SVC IDO Service (0x0AF0)
  CHR IDO Write Normal (0x0AF6) [R/W/WNR] desc=[]
  CHR IDO Notify Normal (0x0AF7) [R/N] desc=[0x2902]
  CHR IDO Notify Bulk (0x0AF2) [R/N] desc=[0x2902]
  CHR IDO Write Bulk (0x0AF1) [R/W/WNR] desc=[]
```

### Key Takeaways
- **NO Amazon AMA service (`0xFE03`)** exists on the watch.
- **NO extra `0x0AFx` voice characteristic** exists.
- **All traffic** — commands, notifications, V3 framed queries, watch-face `0xD1` uploads, and any future Alexa/voice protocol — runs over service `0x0AF0`.
- OpenXtend now reads every `[R]` characteristic value (hex + ASCII), negotiates MTU, and appends iDO capability table replies (`02 02`, `02 07`, `02 F0`, V3 `0x001A`, and V3 `0x0006`) to the **Copy GATT** dump inside the app.

---

## 2. iDO V3 Protocol Framing (`0x33 DA AD DA AD`)

Implemented in `app/src/main/java/org/openxtend/ble/IdoV3Protocol.kt` and verified byte-for-byte against live captures:

```text
[0]      0x33
[1..4]   DA AD DA AD   (preamble)
[5]      0x01          (version)
[6..7]   len u16 LE    (= frame.size - 3; excludes leading 0x33 and trailing 2B CRC)
[8..9]   cmd u16 LE
[10..11] seq u16 LE
[12..]   payload
[last 2] CRC16-CCITT-FALSE (poly 0x1021, init 0xFFFF) over bytes [1 .. frame.size - 3], LE
```

- **Pipe routing:** frames `≤ 50 B` → `0x0AF6` / `0x0AF7`; frames `> 50 B` → `0x0AF1` / `0x0AF2`.
- **Critical trap:** `len` MUST be `frame.size - 3` (NOT `4 + payload.size`). Wrong `len` causes silent drop with no error.
- **Required Connect Prelude** (watch ignores V3 commands until sent):
  1. `02 01` — GET device info
  2. `02 02` — GET base func table
  3. `02 07` — GET extended func table
  4. `02 F0` — GET MTU / PHY
  5. `33 DA AD DA AD 01 0B 00 1A 00 02 00 5F F9` — GET V3 func table (`0x001A`)

---

## 3. Watch Faces: Storage Slots, List, Switch & `0xD1` Transfer

### Why Previous Build "Sent 100%" but Never Installed
1. **Unchecked fire-and-forget writes:** The old `IdoBulkTransferManager` wrote all 863 frames (115,548 B) over `0x0AF6` without waiting for `D1 01`, `D1 05`, `D1 02`, or `D1 03` ACKs on `0x0AF7`, so it printed `COMPLETE • 100%` even if the watch rejected the upload.
2. **Non-native file format:** Real iDO firmware expects a native `iwf\0` dial container (with optional 5-byte prefix), compiled with `CloudDialMake` (never `IWFmake`, which can boot-loop watches). Our generated preview container uses `IWF1` magic and is only meant for local preview export.
3. **Limited watch storage slots:** You must inspect installed slots first and replace a specific slot.

### Verified Watch Face Flow (Implemented)
1. **Fetch installed faces first — V3 `0x0006` (`IDOV3GetDialList`):**
   - Verified against CRC-valid capture (`0x0E18`, 43-byte payload):
   - Header (7 B): `[version:1B] [available_count:1B] [file_max_size_lo16:u16 LE] [pad:1B] [hdr_extra:1B] [active_idx:1B]`
   - Item: `[dial_type:1B] [name_len:1B] [00 00 00] [ASCII name]`
   - Caveat: `active_idx` on iDO firmware can stay stale after switching; trust the physical screen.
2. **Switch or prepare slot replacement — V3 `0x0008` (`IDOV3SetDial`):**
   - Payload (31 B): `[operate:1B] [ASCII name zero-padded to 30B]`
   - `operate = 1`: Switch active watch face.
   - `operate = 3`: Dynamic size / replace-prepare for a target slot (gated on `v3WatchDailSetAddSize`).
   - Reply: `[err_code:1B] [operate_echo:1B] [file_name...]` — success is **`err_code == 0` (`payload[0] == 0`)**, NOT `payload[1] == 1`.
3. **ACK-verified `0xD1` transfer on `0x0AF6` / `0x0AF7` (NOT `0x0AF1`):**
   - Conn-param prelude: `03 35 00...`, `03 35 01...`, `02 F0`
   - Announce: `D1 01 FF <size:u32 LE> <compression:u8> <name>` → must receive `D1 01 00`
   - Start: `D1 05 0A` (`batch_size = 10` frames/ACK) → must receive `D1 05 00`
   - Data: `D1 02 00 <payload <= min(134, mtu - 6)>` → must receive `D1 02 00 ...` every 10 frames (`0x09` = rejected)
   - Finish: `D1 03 <additive_byte_sum:u32 LE>` (plain additive sum, **NOT CRC32**) → must receive `D1 03 00` (`0x0B` = bad checksum/aborted)
   - After verified `D1 03 00`, OpenXtend automatically re-fetches V3 `0x0006`.

> **Safety warning:** On `d3nd3/toobur-veryfit-research`, an interrupted/truncated `0xD1` transfer boot-looped a test watch. Keep the watch charged, close to the phone, and only upload verified native `iwf\0` files.

---

## 4. Live Capture Results (boAt Xtend — 2026-12-30, Build `5d550f0`)

### Device Identity, GATT Reads & MTU
```text
READ 0x2A04 (8 B): 50 00 80 00 03 00 90 01  (100-160 ms, latency 3, timeout 4000 ms)
READ 0x2AA6 (1 B): 01
READ 0x0AF7 (19 B): 02 A0 19 00 00 00 33 00 00 00 10 00 00 00 00 00 00 00 00
  -> steps = 25 (0x19), calories = 51 (0x33), distance = 16 (0x10), hr@18 = 0x00
Negotiated ATT MTU: 140 (0x008C)
02 01 (17 B): 02 01 60 1C 0F 01 00 43 01 00 01 00 00 02 02 03 03
  -> device_id = 0x1C60 (7264, matches 7264watch51.iwf), fw = 15 (0x0F), battery = 67% (0x43)
02 02 (20 B): 02 02 FB 0A FF 4A 3F 6F E8 15 3F 0A 08 01 02 00 51 FF 0E 02
02 07 (20 B): 02 07 00 24 00 FF 3C 4E FA FF 0B 88 00 86 95 D7 46 03 00 14
02 F0 (11 B): 02 F0 00 84 00 84 00 FF 00 8C 00
  -> txMax = 132 (0x84), rxMax = 132 (0x84), ATT MTU = 140 (0x8C)
  -> max D1 02 00 payload = 132 - 3 = 129 B (vs 134 B on A200 where txMax = 137)
V3 0x001A (116 B frame, 102 B payload, crc=OK — full live capture from 91f0e46):
  01 24 BE 3F 0A C0 0B 00 00 10 00 00 00 00 00 00 28 01 (bytes 18..101 are all 0x00)
```
(Note: `READ 0x2A00` returns `"XTEND"`; `READ 0x0AF6` confirmed `02 09` was the last write before the `isWriting` deadlock in `91f0e46`.)

### Watch Face Hardware Results
- **V3 `0x0006`** succeeded and listed installed faces (`local_1`, `local_2`, …, `7264watch51.iwf`).
- **V3 `0x0008` `operate=3`** succeeded (`crc=OK`, `err_code=0x00`): `00 03 "7264watch51.iwf\0..."`.
- **`03 35` conn-param prelude** replied `03 35 02 07` and `03 35 02 00` (matches official VeryFit capture).
- **`D1 01` rejected cleanly with `D1 01 0E`** (`ERROR • 0%`, `0/115548 B` and `0/115553 B`) — ACK verification worked instead of faking `100%`.
  - Per official `idoosmart/Flutter_GitBook` `IDODeviceErrorCode.md`, `0x0E` (14) = `ERROR_CODE_NULL` (or firmware-specific reject for non-native `IWF1`, filename/extension, or compression flag).
  - Because `V3 0x001A` bytes `18..101` are all zero on `fw 15`, `D1 08` (`table17.support_send_original_size_D1_08`) is likely NOT required on this firmware.
  - Note: in `91f0e46`, `Failed writing V3 0x0006 / D1 08 / D1 01` was caused by a dropped `onCharacteristicWrite` callback leaving `isWriting = true` permanently (fixed with a `2500 ms` stale-lock watchdog + reset in `refreshGattDump()`).

### Alexa / Voice Status — **`11 10` SOLVED (`VBUS_EVT_VOICE_BLE_GET_PHONE_LOGIN_STATE` = 7630)**
- **Hardware-proven 5/5 times on boAt Xtend:** Tapping **Alexa** on the watch emits **`[0AF7] 11 10`**. With no reply, ~6–25 s later the watch shows **`Connection lost — Check the connection between the device and the App`** (with the speech-bubble `...` icon) and emits **`[0AF7] 07 40 05 00 00 00`**.
- **Verified against official `idoosmart` SDK** (`ios_sdk/.../vbus_evt_app.h`, `Flutter_Demo/.../voice_impl.dart`, `Flutter_GitBook/.../IDOAlexaDeviceGetLoginState.md`):
  - **`11 10`** = `VBUS_EVT_VOICE_BLE_GET_PHONE_LOGIN_STATE` (event `7630`) — watch asks whether companion app is logged into Alexa.
  - Reply **`11 10 <log_state>`**: `0` = normal / logged in, `1` = not logged in, `2` = network disconnected, `3` = state not obtained.
  - **`11 08`** = `stopReceiveVoiceDataFromBle()` (stop voice recording from watch).
  - **`11 02`** = `alexa_time_new_0x11_0x02`.
  - **`11 30`** = `VBUS_EVT_VOICE_SET_ON_OFF_FUNCTION` (event `7625`).
  - Official `voice_impl.dart` status codes: `0` idle, `1` start, `2` end, `3` timeout, `4` disconnect, `5` login state, `6` app start, `7` app start failed, `8` app end, `9` app stop failed, `10` back to home, `11` alarm changed.
  - **`0x12` / `0x13` exist in iDO's func-table schema, with different meanings than prior comments**:
    - `12 01` = `alexa_set_jump_sport_ui_12_01` (NOT watch mic start)
    - `12 21` = `alexa_set_easy_operate_12_21`
    - `12 22` = `alexa_set_jump_ui_12_22`
    - `12 23` = `support_get_alexa_default_language_12_23`
    - `12 24` = `alexa_set_set_on_off_type_12_24`
    - `13` = `support_app_send_voice_to_ble_13` (compressed SBC audio phone→watch, NOT text display)
- OpenXtend now **immediately replies `11 10 00`** (logged in) on `0x0AF6` when `11 10` arrives, logs all `0x11` TX/RX and `0x0AF2` bulk traffic in full hex, and fixes the `isWriting` deadlock.

---

## 5. Opcode Audit & Fixes Applied vs `A200-PROTOCOL.md`

- **🚨 Safety fix — `0x03 0x27`:** Previously mapped to `buildSetScreenTimeout`, which is **`FACTORY DEFAULT` (`VBUS 115`)** on A200! Disabled in `IdoPacketEncoder`, `IdoBleManager`, and `ControlsScreen`.
- **Fake `36 BPM` fixed:** `02 07` is Extended Function Table, NOT heart rate (`data[3] = 0x24 = 36`). Removed `02 07` polling and HR decoding; real HR comes from `02 A0` byte 18 (and `02 69` if emitted). `02 A0` offset 6 is now parsed as calories.
- **`0x03 0x30`:** Confirmed live (`[0AF7] 03 30 55 01 00`) as `protocol_set_notice` (20 B struct + 15 B zero pad), NOT HR warning. Disabled `buildSetHeartRateWarning`; added `buildSetNoticeAlert`.
- **`0x03 0x35`:** Confirmed live (`03 35 02 07` / `03 35 02 00`) as conn-param (`VBUS 157`), NOT drink water. Drink water moved to `0x03 0x60` (16 B).
- **`0x03 0x22`:** Wrist L/R (`00`/`01`); `buildSetWristHand` moved from `0x03 0x12` (legacy dial) to `0x03 0x22`; `buildSetAntiLost` disabled.
- **`0x03 0x32`:** Brightness / auto-brightness (12 B), replacing `0x03 0x2B` (screen orientation).
- **`0x03 0x44` (10 B) / `0x03 0x45` (16 B):** SpO2 / Stress continuous toggles, replacing `0x03 0x36` / `0x03 0x37`.
- **`0x06 0x01` / `0x06 0x02` / `0x06 0x04`:** Fixed swapped music (`06 01`) vs camera (`06 02`), and find device (`06 04 00`/`01`, replacing legacy `03 21`).
- Watch → phone control events: `0x07 0x01` (music `cmd1` 1–5, camera 556–561, call answer/reject 12/13), `0x07 0x02` (find phone), and `0x07 0x40` (`00 00 04` brightness, `00 00 08` raise-wrist, `00 00 10` DND; also observed `07 40 05 00 00 00` live).
