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

## 4. Alexa / Voice Assistant Status (Open Investigation)

- Current Alexa commands in `IdoPacketEncoder.kt` (`0x12 0x24`, `0x12 0x21`, `0x13 0x01`) are **unverified** and do **not** appear in the A200 command map (`0x01`–`0x08`, `0x0A`, `0x33`, `0xD1`, `0xF0`).
- Because the live GATT dump proves only `0x0AF0` exists, Alexa must use either an ID206-specific `0x0AF0` opcode or a V3 (`0x33`) command.
- **Next hardware capture needed:** Connect with the new build (which now logs **all** non-keepalive `0x0AF7` and `0x0AF2` RX packets into **Copy Hex** plus capability tables into **Copy GATT**), swipe to **Alexa** on the watch, and capture both **Copy GATT** and **Copy Hex**.

---

## 5. Known Opcode Mismatches vs `A200-PROTOCOL.md` (To Audit on ID206)

- Watch → phone control events arrive on **`0x07 0x01`** (music `cmd1` 1–5, camera 556–561, call answer/reject 12/13) and **`0x07 0x02`** (find phone). Support for `0x07 0x01` (music) and `0x07 0x02` (find phone) is now added alongside `0x06`.
- `0x03 0x22` is documented as Wrist L/R (currently mapped to `buildSetAntiLost` in `IdoPacketEncoder.kt`).
- `0x03 0x30` is a 20-byte call/notice alert struct on A200.
- `0x03 0x44` (SpO2 continuous), `0x03 0x45` (Stress continuous), `0x03 0x60` (Drink water), `0x03 0x32` (Auto brightness), `0x06 0x04` (Find device).
