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
- **V3 `0x0006` (full 121 B capture, `crc=OK`)** succeeded and listed all **7 installed faces**:
  `01 07 00 00 00 58 02` (`fileMaxSize = 0x0258 = 600` at offset `5..6`, fallback added in `IdoV3Protocol.kt`):
  `local_1`, `local_2`, `local_3`, `local_4`, `Mechanical revolution.iwf`, `7264watch51.iwf`, `wallpaper.z`.
- **V3 `0x0008` `operate=3`** succeeded (`crc=OK`, `err_code=0x00`) for both `7264watch51.iwf` and `wallpaper.z`.
- **`03 35` conn-param prelude** replied `03 35 02 07` and `03 35 02 00` (matches official VeryFit capture).
- **`D1 01` rejected cleanly with `D1 01 0E`** (`TX D1 01 FF 5C C3 01 00 02 "cyber_oled.iwf"` → `RX D1 01 0E`).
  - Per official `idoosmart/Flutter_GitBook` `IDODeviceErrorCode.md`, `0x0E` (14) = `ERROR_CODE_NULL` (or firmware-specific reject for non-native `IWF1`, filename/extension, or compression flag).
  - **Disassembly-confirmed from unstripped `protocol_c` (`_protocol_func_table_data_tran_support_send_original_size` at `0x133084`):** reads `table[0x11]` bit 1 (`0x02`). On boAt Xtend `V3 0x001A` payload (`01 24 BE 3F 0A C0 ... 28 01 00 00 ...`, where struct starts at `payload[1]`), both `payload[17]` (`0x01`) and `payload[18]` (`0x00`) have bit 1 = `0`, confirming **`D1 08` is unsupported on `fw 15`** (timed out with no ACK on `0x0AF7` for both `compression=0x02` and `0x00`).
  - Likewise `_protocol_func_table_support_app_send_voice_to_ble_13` (`0x132ed4`) reads `table[0x04]` bit 4 (`0x10`), which is `0` in `payload[5] = 0xC0`, confirming `0x13` audio upload is unsupported on `fw 15`.

### Alexa / Voice Status — **FULL `0x11` mSBC MIC STREAMING SOLVED & HARDWARE-VERIFIED! ✅**
- **Camera-confirmed on real boAt Xtend (`84afc71`):**
  1. Watch sends **`[0AF7] 11 10`** (`VBUS_EVT_VOICE_BLE_GET_PHONE_LOGIN_STATE` = `7630`).
  2. Phone replies **`[0AF6] 11 10 00`** (`log_state = 0` = logged in).
  3. Watch displays **`Listening...`** (blue Alexa wave) and streams **live microphone audio** on **`0x0AF7`** as **`11 02`** notifications!
  4. **`11 02` packet format (119 B each):**
     - `[0..1]`: `11 02`
     - `[2]`: `seq:u8` (observed `0x88..0xD5`, `0x54..0x55`, `0x6A..0x6C`, `0x76..0x79`)
     - `[3..4]`: `payloadLen:u16 LE` (`72 00` = `114` B = **`2 × 57 B` frames**)
     - `[5..118]`: **Standard Bluetooth HFP wideband `mSBC` frames** (`AD 00 00 <crc8> <4B scf> <49B subband>`):
       - **16 kHz, mono, 8 subbands, 15 blocks, Loudness allocation, bitpool = 26**
       - **CRC-8 (poly `0x1D`, init `0x0F`) verified 6/6 exact matches** on real captured frames (`88-f1/f2`, `CD-f1/f2`, `D5-f1/f2`)!
       - **120 PCM16 samples (240 B, 7.5 ms) per frame** → decoded in pure Kotlin by `util/MsbcDecoder.kt`.
  5. When speaking ends, watch displays **`Thinking...`** and emits **`[0AF7] 11 03 <lastSeq:u8> 01`** (retried every ~500 ms until phone sends **`[TX 0AF6] 11 08`** = `stopReceiveVoiceDataFromBle()`).
  6. **Confirmed live (`623a8fe`):** watch ACKs `11 08` with **`[0AF7] 11 08 01`**, retries `11 03` ~4–5× more before stopping (handled cleanly via debounce), and emits `[0AF7] 07 40 05 00 00 00` on exit/timeout.
  7. **End-to-end verified captures:** `96,786 B` (`1,698 × 57 B` pure mSBC frames, `12.735 s`, zero dropped bytes, clearly audible `"hello..."`, `Peak=2773 / 32767` ≈ 8.5% FS — OpenXtend now applies peak normalization up to `6×`) and `62,472 B` (`548 pkts`, `1,096` mSBC frames, `8.220 s`, `CRC-8 OK`, accurately transcribed by Gemini as `"What time it is?"`).
  8. **Native watch-screen reply text — HARDWARE-VERIFIED on boAt Xtend `fw 15` (`9d3f3a9`, 2026-12-30)! ✅ (`V3 CMD 0x0016` / evt `5025`):**
     - Disassembled `_protocol_v3_voice_reply_txt_send` (`0x19ccc8`), `_send_packet` (`0x196d64`), `_process_tx_buff` (`0x164334`), `_protocol_v3_voice_reply_txt_cmd_evt_cb_handle` (`0x19ce64`), and JSON parser (`0x91638..0x959d4`) from `idoosmart/Flutter_Demo`'s unstripped `protocol_c`:
       - **Cmd ID:** `0x0016` (`22`) (adjacent to `0x0017` voice alarm and `0x0018` voice reminder).
       - **Payload (after internal 4-byte length prefix stripped by `_send_packet`):**
         `[version:1B (=2)] [flag_is_continue:1B (0=stop, 1=continue)] [title_len:1B (max 31 UTF-8 B)] [text_len:u16 LE (max 511 UTF-8 B)] [title UTF-8] [text_content UTF-8]`
       - **Framing & Chunking:** standard V3 frame (`len = frame.size - 3` + CRC16-CCITT-FALSE LE). `_process_tx_buff` prepends `0x33` to **every** chunk of size `<= tx_mtu - 1` (on boAt Xtend `mtu=140, f0TxMax=132` → `maxPacket=132 B`, `maxBody=131 B`, matching live `0x0006` 132B+4B captures).
       - **ACK (hardware-confirmed):** watch replies with `payload = [0x01]` (`protocol_v3_voice_reply_txt_handle` maps `payload[0]` directly to JSON `"is_success"`, so **`0x01` = accepted / success**, unlike `0x0008` where `0x00` = success).
     - Camera-confirmed (`IMG20261230153823.heic`) with **Notification Banner Fallback OFF** and **Phone TTS OFF**: watch displayed *"Why don't skeletons fight each other? They don't have the guts."* directly on the native Alexa ring screen!
     - Implemented in `IdoV3Protocol.kt` (`buildVoiceReplyTxt`, `splitFrameForTx`, `parseVoiceReplyTxtPayload`) and enabled by default in `IdoBleManager.pushVoiceResponse()`. `0x05 0x03` notification banner mirroring is opt-in fallback (default OFF). **`0x13`** remains strictly unused (SBC audio only).
  9. **`0x07 0x40 05 00 00 00` confirmed:** Per `IDODeviceControlDataUpdate.md`, `data_type = 5` means **"Exited Alexa recognition process"** (`07 40` ACK echoes the incoming frame).
- **`0x12` / `0x13` exist in iDO's func-table schema, with different meanings than prior comments**:
  - `12 01` = `alexa_set_jump_sport_ui_12_01` (NOT watch mic start)
  - `12 21` = `alexa_set_easy_operate_12_21`
  - `12 22` = `alexa_set_jump_ui_12_22`
  - `12 23` = `support_get_alexa_default_language_12_23`
  - `12 24` = `alexa_set_set_on_off_type_12_24`
  - `13` = `support_app_send_voice_to_ble_13` (compressed SBC audio phone→watch, NOT text display)

---

## 5. Opcode Audit & Fixes Applied vs `A200-PROTOCOL.md` & `angelfit`

- **🚨 Safety fix — `0x03 0x27`:** Previously mapped to `buildSetScreenTimeout`, which is **`FACTORY DEFAULT` (`VBUS 115`)** on A200! Disabled in `IdoPacketEncoder`, `IdoBleManager`, and `ControlsScreen`.
- **Fake `36 BPM` fixed:** `02 07` is Extended Function Table, NOT heart rate (`data[3] = 0x24 = 36`). Removed `02 07` polling and HR decoding; real HR comes from `02 A0` byte 18 and **V3 `0x0004` (`dataType = 0x03`)**.
- **V3 `0x0004` Health Sync (HR / SpO2 / Stress / Sleep) implemented:**
  - Verified against all 4 official VeryFit Android btsnoop captures: **100%** of `0x0004` (and `0x0005`) traffic runs on **`0x0AF6`/`0x0AF7`**, NOT `0x0AF1`/`0x0AF2`.
  - **CRITICAL quirk:** `0x0004` **RX** frames have **NO trailing 2-byte CRC16** and use **`len = total_wire_len - 1`** (whereas TX and all other V3 commands use `len = total_wire_len - 3` + CRC16).
  - **HR (`0x03`, `headSize = 29`) — HARDWARE-VERIFIED on boAt Xtend `fw 15` (`0326443`, 2026-12-30):** live 2-chunk RX (`132B` + `40B`, 58 items, 116 B data) parsed **`74 BPM`** (`F7 4A`) cleanly after unifying the `0x0AF6` write queue into one FIFO.
  - **Stress/Pressure (`0x02`, `headSize = 13`) — HARDWARE-VERIFIED on boAt Xtend `fw 15` (`0326443`, 2026-12-30):** live RX (`00 02 01 00 00 01 00 0D 00 02 00 00 00 00  EA 07 0C 1E 92 03 00 00 00 02 00 00 00  00 40`) parsed score **`64`** at `15:14`.
  - **SpO2 (`0x01`, `headSize = 13`) — HARDWARE-VERIFIED on boAt Xtend `fw 15` (`f51ba6b` & `0326443`, 2026-12-30)!**
    - Real non-empty RX (2 readings, `00 61 EE 61`): `97%` at `11:16 AM` and `+238 min`.
  - **Sleep (`0x07`, `headSize = 40`)**: verified empty START/STOP ACK on boAt Xtend `fw 15` (`len=0x41` START, `len=0x19` STOP).
  - **All 10 `SET` opcodes ACK-confirmed on boAt Xtend `fw 15`:** `03 32` (brightness), `03 11` (units), `03 22` (wrist L/R), `03 03` (step goal), `03 25` (continuous HR), `03 44` (SpO2), `03 45` (stress), `03 20` (sedentary), `03 60` (drink water), `03 29` (DND + `07 40 00 00 10` notify).
  - **`D1 08` confirmed unsupported on `fw 15`** for both `compression=0x02` and `0x00` (no ACK).
  - Previously polled V2 `02 08`/`02 09`/`02 0A`/`02 0B` do not exist on iDO/ID206 firmware.
- **`0x07 0x01` Exact Music / Camera / Call Mapping (`orangebrush/angelfit` `protocol_val.h`):**
  - `0x01` = `MUSIC_START` (Play), `0x02` = `MUSIC_PAUSE` (Pause — was Next!), `0x03` = `MUSIC_STOP` (Stop — was Prev!), `0x04` = `MUSIC_LAST` (Prev — was Vol+!), `0x05` = `MUSIC_NEXT` (Next — was Vol-!), `0x06`/`0x07` = Camera shot/burst, `0x08` = `VOLUME_UP`, `0x09` = `VOLUME_DOWN`, `0x0C`/`0x0D` = Answer/Reject call. Also read as `u16 LE` so >255 values cannot alias into `1..9`.
- **`0x06 0x01` / `0x06 0x02` decoder swap fixed:** `06 01` = music (`00`=play, `01`=pause), `06 02` = camera shutter.
- **`0x05 0x03` Notification header bug fixed:** `fullPayload[1]` is `messageBytes.size` ONLY (not `sender + message`), UTF-8 boundary truncation, `TELEGRAM = 0x17`, `GENERIC = 0x18`, 1-based serial ACKs; `0x05 0x02 0x01` for call end.
- **Native `.iwf` (`CloudDialMake`) & FastLZ `.iwf.lz` format solved & implemented (`FastLz.kt`, `NativeIwfBuilder.kt`):**
  - The 5-byte A200 wire prefix **`00 00 01 8D 27`** is **4-byte BE compressed chunk length (`397 B`) + FastLZ level-2 control byte (`0x27` = 8 literal bytes)** wrapping `"iwf\0"`.
  - Exact `CloudDialMake/make_watch_face.cpp` + `watch_face_rw_head.h` + `bitmap_tool.c` + `fastlz_util.c` spec implemented in pure Kotlin:
    - Container: `iwf\0` + `version=1:u16 LE` + `file_count:u16 LE` + `file_count × 40 B` TOC (`name[30] + 2B align pad + offset:u32 LE + length:u32 LE`), blobs concatenated with zero gaps.
    - `RAW\0` 16 B LE header (`w`, `h`, `format=0x85`, `alpha_format=0x00`/`0x66`, `2B pad`, `alpha_offset:u32 LE`) + **RGB565 BE** plane + optional 4bpp alpha plane (**high nibble = even pixel, low nibble = odd pixel**, per `bitmap_tool.c:420`).
    - FastLZ level-2 block wrapper: **`1024 B` default chunks** (`0x400`, matching all 5 hardcoded calls in `protocol_c` — `0x141ec`, `0x14314`, `0x4ccc0`, `0xf90c4`, `0x1b58a0` — and all 215 blocks `[871, 1024]` of live A200 `witch2.iwf.lz`), `4 B BE` compressed size header, two-stage split fallback when `cmprs_size > block_size`.
    - Live boAt Xtend `fw 15` breakthroughs (2026-12-30):
      - **🎉 FIRST CUSTOM WATCH FACE HARDWARE-VERIFIED (`7ecd6f7`, 2026-12-30)!** Switching FastLZ `DEFAULT_BLOCK_SIZE` from `4096 B` → **`1024 B`** eliminated `D1 02 10` completely (`Chunk 60/147 (5 ACKs OK) -> watch43.iwf`, `7740/18882 B`, `Last ACK: D1 02 00 D4 20 09 00 32 19 00 00`). Camera photos (`IMG20261230171325.heic`, `IMG20261230171332.heic`) confirmed the custom pure-Kotlin `XTEND` analog watch face rendered & ticking live on the wrist, and `V3 0x0006` listed `local_1, local_2, local_3, local_4, custom1.iwf` (`max=600`).
      - Deleting an existing face freed watch-face storage (`reported maxSize` changed `600 -> 256`) and immediately turned `D1 01 0E` into **`D1 01 00` ACCEPTED** (`TX: D1 01 FF F6 40 00 00 02 custom1.iwf.lz | RX: D1 01 00`, both with and without `V3 0x0008 op=3`). Subsequent uploads returned `D1 01 0E` once `custom1.iwf` filled slot 5 again.
      - **Delete Watch Face (`V3 0x0008 operate = 2`):** Verified against official `idoosmart/Flutter_GitBook` `IDOV3SetDial.html` (`0`=query, `1`=set, `2`=delete, `3`=dynamic alloc size). Hardware-verified on boAt Xtend `fw 15` (`f5d9a5a`): repeated delete + re-flash succeeded every time (`VERIFIED (D1 03 00) • 14 batch ACKs • sum=0x166097 -> local_4`, `IMG20261230173311.heic` `OPENXTEND`, `IMG20261230173423.heic` `PULSE OS`).
      - **Native Digital Layouts (`DIGITAL_STACKED`, `DIGITAL_CENTER`, `HUD_TACTICAL`) — HARDWARE-VERIFIED on boAt Xtend `fw 15` (`bf416dc`, 2026-12-30)!**
        - `IMG20261230174725.heic` (`SOLAR`, Digital Stacked, `27,088 B`, 21 ACKs, `sum=0x25610A -> local_4`): crisp `17 / 47`, `12/30`, `WED`, `STEPS 84`, `SOLAR`.
        - `IMG20261230174906.heic` (`PULSE OS`, HUD Tactical, `33,711 B`, 26 ACKs, `sum=0x2AEBF0 -> local_4`): crisp red grid/brackets/cards, `17:49`, `12/30`, `WED`, `STEPS 84`.
      - **Firmware `fw 15` `fgcolor` tinting quirk (visual discovery):** solid-white (`0xFFFF`) `format=0x85` glyphs rendered flat white on the wrist despite `"fgcolor":"0xFFFFB300"` / `"0xFFFF5252"`. Solution implemented in `NativeIwfBuilder.kt`: bake real RGB565 vertical gradients, drop shadow, and optional glow directly into each glyph bitmap and emit `"fgrender":"0x0"` with `"fgcolor":"0xFFFFFFFF"`.
      - **Multi-slot custom watch faces (why only 1 uploaded previously):** `V3 0x0006` originally returned 7 faces simultaneously (`local_1..4`, `Mechanical revolution.iwf`, `7264watch51.iwf`, `wallpaper.z`), proving boAt Xtend supports multiple custom `.iwf` faces + `wallpaper.z`. Hardcoding `custom1.iwf.lz` collided with the already-installed `custom1.iwf` and triggered `D1 01 0E`. Fixed via `NativeIwfBuilder.suggestUniqueDialName()` (default **Auto Unique** mode in `WatchFaceScreen`, e.g. `neko_1.iwf.lz`, `solar_1.iwf.lz`) and keeping `V3 0x0008 op=3` OFF by default for new filenames.
      - **Expanded widget schema (`VortexWatch/Cloud-Dial-Studio` `watchdialedit/core/{widget_catalog,renderer}.py`):** `hour`, `min`, `second`, `apm` (`apm_am`/`apm_pm`), `date` (`style:1`, glyph 10 `/`), `week` (`week_en_sun..sat` incl. `thur`), `step`, `heartrate`, `battery` (glyph 10 `%`), `weather` (glyph 10 `°`). Emitted across all 4 digital styles including the new flagship **`Neko Peek`** (`WatchFaceStyle.DESIGNER_SHOWCASE` — twilight sky, crescent moon, sparkles, peeking cyber-cat, carved wooden plank, glass time bezel, 3D glowing gradient digits, and all 5 live complications + seconds + AM/PM).
      - Removed the experimental `IWF1` flash button (which caused `115,548/115,528/115,530 B` `D1 02 09` rejections on subsequent taps).
      - Verified **4bpp alpha nibble order** directly by rendering `steps.png` from real `witch2.iwf.lz` (running-shoe icon renders cleanly ONLY with high nibble = even pixel, low nibble = odd pixel — `docs/iwf_format.md` had it backwards).
      - Note on Realme `RMX3563` bugreport: `BT_HCI_2026_1230_164328.cfa.curf` contained only the 16-byte `btsnoop` header (0 records) even with `sSnoopLogSettingAtEnable = FULL` (MediaTek/Realme flushes or rotates `curf` differently).
    - boAt Xtend `V3 0x001A` confirms `douiv6=0`, `lvgl=0`, `decode_jpg=0`, `send_original_size=0`, `wait_ble_d1_02=0`.
  - Safe **`D1 01` handshake-only probe** (`IdoBulkTransferManager.probeD1Announce`) added to diagnose `D1 01 0E` (`ERROR_NULL`) across `fileType` (`0xFF`/`0x01`/`0x02`), `compression` (`0x02`/`0x00`), and `fileName` (`custom1.iwf.lz`/`iwf.lz`/`custom1.iwf`/`<slot>`) without ever sending `D1 05`/`D1 02`/`D1 03`.
  - **Extended `fw 15` verification (`251a28f` → latest):**
    - **Wrist-verified Neko Peek + 2 custom faces simultaneously:** `neko_peek_1.iwf` and `fitness_hud_1.iwf` both stayed installed in `V3 0x0006` (`Found 6 face(s)`), gold/coral gradients rendered cleanly via baked RGB565 + `"fgrender":"0x0"`, and `heartrate` widget showed live **`73`** on wrist and **`--`** when removed.
    - **12-hour format fix (`SET 0x03 0x11`):** Disassembly of unstripped `protocol_c` (`0x81764..0x818e8`), `IDOSetUint.html`, and live capture proved `03 11` is **17 bytes**: `[03, 11, dist, weight, temp, stride=0, lang=2, is_12hour_format (1=24h, 2=12h), 9 zeros]`. Our earlier 6-byte packet put `is24Hour` at byte `5` (`stride`) instead of byte `7`. Flashing now pushes `0x03 0x11` automatically.
    - **Watch-face switcher preview fix:** Custom faces with `160×186` (`59,536 B`) `preview.png` showed a black card in the switcher carousel, whereas `witch2.iwf.lz` (`120×240`) uses `92×182` (`33,504 B`). Updated `PREVIEW_WIDTH`/`PREVIEW_HEIGHT` (`168×196` default in `861d087`/`3b7f978`, with `156×182`, `144×168`, `240×280` and `.png`/`.bmp` selectors in `WatchFaceScreen`) and added `V3 0x0007` (`get_screen_info`) query in `syncWatch()` + `Copy GATT`.
    - **3rd custom photo slot (`wallpaper.z`) — HARDWARE-VERIFIED (`IMG20261231074919.heic`, `IMG20261231084216.heic`, 2026-12-31)! ✅**
      - Factory `V3 0x0006` listed `local_1..4` + 2 `.iwf` slots + `wallpaper.z` (`Found 7 face(s) • max=600 • v1`).
      - Per `makePhoto::makeFile` in `libprotocol_c.so`, genuine `wallpaper.z` is a single opaque `240×280` `RAW\0` RGB565 bitmap compressed with `1024 B` FastLZ (no `iwf\0` archive wrapper or `iwf.json`), uploaded with `V3 0x0008 op=3` OFF (`105,758 B`, 82 batch ACKs, `sum=0x92732C`).
      - **`V3 0x0032`** (`CMD_SET_WALLPAPER_DIAL` / `IDOV3SetWallpaperDialStyle`) confirmed working on `fw 15`: **`location = 1..9`** (3×3 grid: `1`=TL .. `5`=Center .. `9`=BR; `0` invalid, `55` NOT vertical-stacked — maps to TR/8 on `fw 15`), `timeColor` (`0x00RRGGBB`), `widgetType` (`1..6`), and `hideType` (`0`/`1`) all work.
    - **`anima` confirmed static on `fw 15` (2026-12-31):** Both `turn=1` and `turn=0` (`animaformat="bmp"`, `cat` & `ki` 4-frame sprites) stay on frame 0 on `boAt Xtend fw 15`, consistent with `douiv6=0, lvgl=0` in `V3 0x001A`.
    - **More native widgets + experimental `anima`:** Added `calorie`, `distance` (`metricinch:1`), firmware `progressbar`, and optional 4-frame `anima` eye blink/wink sprite (`cat_0..3`, `112×36`, `time=550ms`) on Neko Peek, plus delayed + retry `WeatherService` sync and 1-tap `Sync 12h/24h & Weather`.
  - Hard boot-loop safety rules (`recovery_incident.md`): never use `IWFmake`, never leave `D1` session open, hard-stop on first error (`0x09`/`0x0B`/`0x0E`/mismatch), never auto-retry `D1 01`, keep watch charged & safe dial installed.
- **`0x03 0x30`:** Confirmed live (`[0AF7] 03 30 55 01 00`) as `protocol_set_notice` (20 B struct + 15 B zero pad), NOT HR warning. Disabled `buildSetHeartRateWarning`; added `buildSetNoticeAlert`.
- **`0x03 0x35`:** Confirmed live (`03 35 02 07` / `03 35 02 00`) as conn-param (`VBUS 157`), NOT drink water. Drink water moved to `0x03 0x60` (16 B).
- **`0x03 0x22`:** Wrist L/R (`00`/`01`); `buildSetWristHand` moved from `0x03 0x12` (legacy dial) to `0x03 0x22`; `buildSetAntiLost` disabled.
- **`0x03 0x32`:** Brightness / auto-brightness (12 B), replacing `0x03 0x2B` (screen orientation).
- **`0x03 0x44` (10 B) / `0x03 0x45` (16 B):** SpO2 / Stress continuous toggles, replacing `0x03 0x36` / `0x03 0x37`.
- **`0x06 0x04`:** Find device (`06 04 00`/`01`, replacing legacy `03 21`).

---

## 6. `VeryWatchTool`, `CloudDialMake` & `VeryLoad` Analysis + Android Port (`a3a5542`)

Inspected upstream sources of `uysx/VeryWatchTool` (v0.3.5 fork of `coolsteel712/VeryWatchTool`), its bundled `CloudDialMake/` (Qt wrapper around iDO's `protocol_c` `mkWatchFace` compiler), and `coolsteel712/VeryLoad` (Python BLE sideloader):

### Key Findings from Upstream Tools
- **`VeryWatchTool` (Qt Widgets C++17 editor):**
  - Device canvas presets (`initDeviceConfigs`): `IDW13` (`240×284`), `IDW17` (`240×296`), `IDW18` (`240×240`), `IDW20` (`320×385`), `ID208BT` (`240×280`), `GTX03` (`466×466`), `GTX10` (`390×450`).
  - Widget glyph mapping (`renderCustomWidgetImage`): digits `0..9`; glyph `10` = `:`, `/`, `%`, `.`, `-`, `°`; weather sentinels `11` = `°C` (`style:2`), `12` = `°F` (`style:3`); letters `en_wed`, `en_sept`, `en_am`/`en_pm`.
  - Gaps/bugs: `pushButtonCreateIwf` has no `connect()` slot in `mainwindow.cpp`, `on_pushButtonCreateIwfLz_clicked()` opens an empty stub (`dialogiwflz.cpp`), `multimeter`/`gradient`/`shortcut`/`sleep`/`bluetooth` are stubbed `"Coming Soon"`, `ring`/`progressbar` draw placeholders only, `bkground_helper.cpp` hardcodes `320×385`, and `addRedpointWidget()`/`addIconWidget()` call `QFile::rename()` on source files for `GTX03`/`GTX10`.
- **`CloudDialMake` (`mkWatchFace` / `bitmap_tool.c` / `fastlz_util.c`):**
  - Hardcodes `protocol_func_table.c` to `lvgl=true`, `douiv6=false`, `decode_jpg=true` instead of querying the watch's `V3 0x001A` table.
  - Filename suffix hooks: `_4bit` → `FONT_FORMAT_MONO4` (`102`); `_565.bmp` → raw RGB565 BMP loader; `_24bit.(png|bmp)` → LVGL **little-endian** RGB565 + inline 8-bit alpha (+ optional LZ4 when `iwf.json["compress"]=="LZ4"`, incompatible with `ID206 fw 15`); `_lz.(png|bmp)` → DOUIv6 FastLZ planes (skipped when `douiv6=false`).
  - GUI (`mainwindow.cpp`) calls `makeIwfFile()` (uncompressed `.iwf` only), while `makeCompressionFile()` defaults `block_size=0` to `4096 B`.
- **Why `VeryLoad` failed on boAt Xtend (`README.md` marks it rejected):**
  - Uses `CMD_GET_WATCHFACE_LIST = 0x31` instead of `0x0006`, sends unsupported `D1 08` (`SET_FILE_INFO`), and uses `4096 B` FastLZ level-1 blocks instead of `1024 B` level-2 blocks.

### Ported into OpenXtend Android (`a3a5542`, CI run `52794146823` green)
- **`watchface/IwfContainerCodec.kt` (pure-JVM JSON/TOC/RAW codec + Android renderer/compiler):**
  - `unpackIwfContainer` & `inspectIwfBinary`: unpacks `iwf\0`, +5B-prefixed, FastLZ `.iwf.lz`, and single-`RAW\0` `wallpaper.z`; decodes `0x85`/`0x05` RGB565 BE (+ 4bpp `0x66` alpha), `0x45`/`0xC5` BGR565 BE, `102` `MONO4`, `0x88`/`0x08` ARGB8888, `0x02`/`0x42` RGB222, and `JPG\0`; warns on non-`ID206` dimensions or `_24bit` LVGL entries.
  - `parseProjectZip`, `rewriteIwfJsonForTarget`, `renderProjectPreviewBitmap`, `compileProjectToNativeIwf`: imports VeryWatchTool / CloudDialMake `.zip` projects (including nested folders), renders live WYSIWYG preview (`bkground`, `watch/time` hands with pivot/anchor rotation, `custom/*`, `anima`, `progressbar`, `ring`), strips `_24bit`/`_lz` and `"compress":"LZ4"`, honors `font.json` `bpp==4` → `MONO4`, scales foreign device layouts to `240×280`, and compiles `1024 B` FastLZ `.iwf.lz`.
  - `exportInspectedIwfToProjectZip` / `exportStudioConfigAsProjectZip`: exports Studio faces or unpacked `.iwf`/`.iwf.lz` files back to VeryWatchTool-compatible `.zip` archives.
- **`watchface/NativeIwfBuilder.kt`:** added `encodeMono4Image` (`FORMAT_MONO4 = 102`), live complications on `ANALOG_CLASSIC` (`Minimal Analog`), and weather `-` (`num_wx_10`), `°C` (`num_wx_11`), `°F` (`num_wx_12`) glyphs (`style=2`, `fontnum=13`).
- **`ui/screens/WatchFaceScreen.kt`:** wired **Import Project `.zip`**, **Imported Project** preview/adapt/compile/flash card, **Export Editable `.zip`**, and **Inspect / Flash Local `.iwf`/`.iwf.lz`** preview dialog.
- **Pending live hardware verification (CI unit tests passed, not yet flashed in `a3a5542`):** third-party adapted `.zip` projects (e.g., `Blue_Gradient.zip` with `custom/time` and `Green_Minimalist.zip` with `custom/shortcut`), `MONO4` (`102`) rendering, `ANALOG_CLASSIC` complications, and weather `-`/`°C`/`°F` glyphs on `ID206 fw 15`.
- **Untested preview hypotheses exposed in Advanced & Diagnostics (next build):** `preview.png` (`160×186`), `preview.png` (`120×140`), and `preview.bmp` (`120×140`) all rendered black in the `fw 15` switcher carousel. Advanced & Diagnostics now exposes `previewFormat` (`0x85` ARGB565 vs `0x05` opaque RGB565 without alpha bit) and `iwf.json` `"version"` (`1` vs `2`, matching `witch2.iwf.lz`) to test on hardware. Do **not** assume either fixes the black preview until verified on the watch.
- **Confirmed `fw 15` `anima` limit:** both `turn=1` and `turn=0` (`animaformat="bmp"`) stay static on frame 0 on `boAt Xtend fw 15`, consistent with `V3 0x001A` reporting `douiv6=0, lvgl=0`. `anima` remains supported in the Cloud-Dial editor/catalog for compatible watches.
- **Hardware-confirmed `neko_peek` drag-edited compile (`IMG20261231094334.heic` / `Screenshot_2026-12-31-09-43-19-01`):** flashing a Cloud-Dial edited `neko_peek_1.iwf.lz` (`87,526 B`, 93 assets) matched the app preview 1:1 on the watch (`12/31 THU 41%`, `31s`, `6` steps, `NEKO`). Because `fw 15` renders baked RGB565 glyphs with `fgrender="0x0"`, the editor now **re-bakes actual PNG glyph/hand pixels** on color change, adds **Assets** (root images/BG generator), **Fonts** (10 built-in + custom `.ttf`/`.otf`), **Analog** (7 dials + 7 hand/needle styles), canvas tap-to-select + grid/snap, and fixes `.png` extensions on subfolder entries in `exportProjectToZip`.
- **Hardware-confirmed custom photo + `RETRO_PIXEL` gradient font (`IMG20261231101809.heic` / `Screenshot_2026-12-31-10-15-58-67` / `10-16-02-70`):** verified custom photo background + `RETRO_PIXEL` 5×7 orange→rose gradient `10:18 06` (`12/31 THU 40%`, `6` steps, `7` cal) live on `boAt Xtend fw 15`. The screenshot also caught orphaned font folder bloat (`15` fonts / `159` assets / `238,634 B` for `9` widgets); **auto-pruning** (`WatchFaceAssetStudio.pruneUnusedAssets`) now strips unused font folders & root images during recolor/font-apply/compile, and the **Hero Bezel** on `WatchFaceScreen` now shows the **Final Project** preview alongside full **Analog Classic photo BG + dial + needle** support.
- **Hardware-confirmed Neon Glow Hybrid Analog+Digital face (`IMG20261231104553.heic` / `Screenshot_2026-12-31-10-46-20-96`):** verified **custom photo + 3 live Neon Glow analog hands (cyan hour, mint minute, rose second + gold center hub) + Pixel 5×7 gradient `10`/`45`/`50s`** flashed cleanly (`VERIFIED D1 03 00 • 137 batch ACKs • sum=0xE8F3FE`, **`177,724 B`**, 9 active fonts after auto-pruning). Fixed size estimator calibration (`0.28f`), auto-locked full-screen `watch/time` layers in the editor, and fixed the Alexa `"Speak now"` toast firing on `0x11 0x01` instead of real mic start (`0x11 0x02`).
- **v3.0.0 Ultimate Edition additions:** interactive Pinch/Pan **Image Crop & Adjuster** (`Cover`/`Fit`/`Blur Fill`, Brightness/Contrast/Saturation/Vignette/Dim/Rotate/Flip), **+8 ready-to-edit Cloud-Dial templates** (`16` total), **Local Face Library + Share Bezel Mockup PNG**, **boAt Wave-parity Health History** (concentric activity rings, 24h step bars, HR/SpO2/Stress/Workout spark cards, 7-day trend, Training tracker, Profile/Goals/Badges, Watch Shortcuts reorder, Auto-Brightness/Sports/Language local preferences, and JSON backup). Note: `0x03 0x30` HR warning opcode remains intentionally **blocked** for safety (controls watch notifications on `boAt Xtend`).
- **v3.1.0 Ultimate Plus (hardware findings from `IMG20261231112023.heic`, `112942.heic`, `114431.heic`, `IMG_20261231_115420.jpg`, `11-43-37-58`):**
  - Fixed **Magic Button (`AutoFixHigh`) crash** (`transformPngBytes` calling `setPixels` on immutable identity-matrix bitmap).
  - Fixed **Neon Glow rotated-hand speckle artifact** on `RTL8762D` (`BlurMaskFilter` low-alpha nibbles replaced with crisp high-alpha double-stroke + `<32 -> 0` alpha clamp on all analog hands).
  - **`maxSize` from `V3 0x0006` is dynamic remaining space** (`max=512` KB with 1 custom face vs `256` KB with 2 faces); editor now displays live watch-reported limit.
  - Added **Exit App & Stop Service** button + foreground notification `"Exit"` action + **Auto-Stop on Watch Disconnect** (`Never`/`Now`/`2m`/`5m`), **J.A.R.V.I.S.** Arc Reactor HUD preset, **`Arabic 1–12`** dial, **12 dials**, **12 hand styles**, **14 stickers**, **11 templates (19 total presets)**, group nudge + bottom-bar auto-arrange, opacity/rotation controls, and relaxed UI slider bounds (while keeping mis-mapped `0x03 0x27`/`0x22`/`0x30` opcodes honestly guarded).
- **v3.2.0 Studio UX Polish (based on `j.a.r.v.i.s.` screenshots `14-29-31`, `14-29-35`, `14-31-18`, `14-34-29`):**
  - Hoisted persistent **`FontEditorDraft`** (with per-widget auto-save/restore & `Copy Style`/`Paste`) and **`AnalogEditorDraft`** to `CloudDialEditorDialog` so tab switches never wipe chosen font, size, color, gradient, glow, stroke, spacing, or analog dial/needle settings.
  - Added **`trimAndPadHorizontal`** + **`tightenWidgetFontSpacing`** in `WatchFaceAssetStudio.kt`, **Digit Spacing (Kerning)** slider (`0..10 px`, default `1 px`), and one-tap **`Tighten`** buttons in both `Fonts` tab and `Canvas` Inspector (fixes `8 6 %` wide glyph gaps).
  - Updated `applyFontToWidgets` with `useExactHeight` (exact pixel height for single-widget edits), `keepCenter` (no position jump on resize), and real rendered glyph bounds (fixes clipped `27°C`).
  - Added **Live Face Preview** inside the `Fonts` tab, **`Box`/`Clean`** selection border toggle on the `Canvas` toolbar, active `font=<name> • <w>×<h>` summary in the Inspector, and dynamic header counts (`10 BUILT-IN + TTF`, `12 STYLES`).
- **v3.3.0 Motion & Typography Edition (inspired by `1619678444_dd4d499530.png` & second-hand animation theory):**
  - Added **`WatchFaceMotionStudio.kt`** + new **`Motion`** editor tab: **8 true 60-step rotary `ss.png` presets** (`Arc Turbine`, `Radar Cone`, `Orbit Comet`, `Cyber Gear`, `Neon Fan`, `Tick Halo`, `Hex Reticle`, `Dual Arcs`, using `seccenterx/y` + `secanchorx/y`!) and **12 `custom/second` 1-FPS flipbook presets** (`10F`/`5F×2`/`2F` + custom gallery frame import + optional left-digit cover patch + experimental `secondlo` probe).
  - Expanded **`StudioFontStyle` from 10 → 18 built-in fonts**, led by Stark HUD styles directly matching `1619678444_dd4d499530.png`: **`Stark Dot`**, **`Stark Grid`**, **`HUD Bevel`**, **`Wide Cyber`**, plus **`Stencil`**, **`Double Line`**, **`Sport Italic`**, and **`Cute Round`**.
  - Added **30 curated color swatches + custom `#RRGGBB` / RGB picker dialog** in `StudioColorRow` (shared across Canvas, Fonts, Analog, Motion, Stickers, Recolor) and full formatting options (**Vertical/Horizontal/Diagonal gradient**, **Italic skew**, **Drop shadow + offset**, **Badge/Pill/Border/Underline**, **Stroke color**, **Word case `WED`/`Wed`/`wed`**, **Date separator `/` `-` `.` `:`**).
- **v3.3.1 Hardware Fix (`IMG20261231161150.heic`, `16-12-34`, `16-09-41`):**
  - **CONFIRMED:** 60-step rotating `ss.png` sprite **ACTUALLY ROTATES LIVE** on `boAt Xtend (ID206, fw 15)`!
  - **ROOT CAUSE of slanted black lines:** `rot_arc_ring.png` (`186×186`) had `rgbPlaneSize = 69,192 B > UINT16_MAX (65,535)` (`69,192 mod 65,536 = 3,656 B ≈ 9.8` rows from top — matching the exact top ~10 crisp rows visible in `IMG20261231161150.heic` before the rest turned into slanted black garbage alpha lines!). Fixed by capping square rotary sprites at **`160×160` px** (`64,016 B` total `< 65,535`), adding a `Check` warning, and auto-clamping oversized watch hands during compile.
  - **CONFIRMED:** `custom/secondlo` is **ignored/not drawn** on `boAt Xtend fw 15` (`16-12-34` vs photo) — use `custom/second` instead. Upgraded left-digit mask to **auto-crop the matching `bkground` patch** for seamless camouflage!
- **v3.3.2 Hardware Findings (`IMG20261231163209.heic`, `IMG20261231163613.heic`, `16-35-44`):**
  - **100% CONFIRMED WORKING LIVE:** `custom/second` 10-frame flipbook (`Arc Pulse` on `Neko Peek`!) renders razor-sharp with zero black lines and animates live on `boAt Xtend fw 15`.
  - **Square rotated `ss.png` limit:** even `152×152` (`57.8 KB < 65,535`) showed slanted black/rainbow barcode lines across the rotated square (the RTL8762D hand-rotator only handles narrow hands cleanly!). Defaulted Motion Studio to **`Safe Stick` mode (`28 px` wide, `< 10 KB`)** for 100% clean 60-step orbiting motion (`Orbit Comet`, `Radar Beam`, `Stark Pointer`, `HUD Marker`, `Neon Blade`, `Laser Tick`, `Orbit Star`, `Twin Wing`), plus kept **`Square Ring (Test 48–128 px)`** to probe the exact firmware width ceiling.
- **v3.4.0 Cleanup:** removed the experimental **Motion Studio** tab, `WatchFaceMotionStudio.kt`, and `secondlo`/flipbook mask/rotary hacks per user request. Kept all **18 built-in fonts**, **30 curated colors + custom `#RRGGBB` / RGB picker**, **rich typography formatting**, and **v3.2.0 UX polish**.
- **v3.4.1 Hardware Fix (`IMG20261231205944.heic` / `20-59-31-31` — missing `JARVIS`, `PM`, `WED`, `12°C`):**
  - **`custom/content` (`JARVIS`):** `boAt Xtend fw 15` has no text renderer for `custom/content` — `compileProjectToNativeIwf` now **auto-bakes every `custom/content` widget into a transparent PNG `icon` (`txt_lbl_<idx>.png`)** at compile time while keeping text editable in Studio!
  - **`custom/apm` (`PM`):** `WatchFaceAssetStudio` emitted 4 files (`en_am`, `en_pm`, `am`, `pm`) into `fontnum=2` instead of the exact 2 stems (`am`, `pm`) used by working `NativeIwfBuilder.kt`. Fixed both generator and compiler normalization.
  - **`custom/week` (`WED`):** fixed `en_tues` → **`en_tue`** and enforced required **`"style": 0`**, `fontnum: 7`, `fgrender: "0x0"`.
  - **`custom/weather` (`12°C`):** enforced required **`"style": 2`** (preserving `3` for `°F`), `fontnum: 13`, `fgrender: "0x0"` in `WatchFaceAssetStudio`, `StudioTemplates`, and `compileProjectToNativeIwf`.
- **v3.4.2 Hardware Fixes (`IMG20270101090757.heic`, `09-07-35-70`, `08-57-47-80`):**
  - **`JARVIS` `custom/content` → PNG `icon` verified rendering crisply on `fw 15`**; fixed `it.clear()` wiping `it["y"]` to `0` (which placed `JARVIS` across the top covering `AM`).
  - **Canonical `fw 15` normalization for `apm`, `week`, and `weather`:** renames single widget folders to `apm`, `week`, and `num_wx` (synced in `font.json`), enforces `align: "left"`, centers `apm`/`week` glyphs inside uniform `item.w × item.h` canvases matching working `NativeIwfBuilder.kt`, widens `weather` boxes to avoid clipping `°C`, and fills missing weather stems `10`/`11`/`12`.
  - **`0x02 0xA0` `calories` includes resting BMR:** `603 kcal` at `08:57 AM` with `0` steps (`~67 kcal/h` ≈ `1,615 kcal/24h` BMR). Dashboard now computes **Active Move kcal** from steps & weight (`estimateActiveCalories`) and displays the raw watch figure honestly as `Watch total (incl. BMR)`.
- **v3.4.3 Hardware Verification & Official `ProtocolUtil.js` Fixes (`IMG20270101100217.heic`, `IMG20270101100209.heic`):**
  - **CONFIRMED WORKING LIVE on `fw 15`:** `JARVIS` (`content` → baked PNG `icon` at bottom center) and **`FRI`** (`week` canonical name, `align: "left"`, `style: 0`, `fontnum: 7`, uniform `w × h` canvas) both render razor-sharp!
  - **CONFIRMED WEATHER SYNCED:** built-in Weather app shows **`11°C 7°/18° 1 min(s) ago`**, confirming `0x0A 0x01` + `0x0A 0x02` work cleanly on `fw 15`.
  - **Fixed `apm` stems against official `coolsteel712/IDO-Watch-Face-Designer-CE/utils/ProtocolUtil.js` (line 792) & `VeryWatchTool/mainwindow.cpp` (line 1453):** `apm` **requires `en_am` / `en_pm`** (NOT plain `am` / `pm`!). Also fixed `month` stems (`en_june` / `en_july`) and widened `weather` boxes to `maxOf(oldW, (ch * 3.7).roundToInt().coerceAtLeast(60))` for 2-digit temperatures (`11°C` / `-5°C`).
  - **CONFIRMED `v3.4.3` ON `fw 15` (user hardware report, 2027-01-01):**
    - **`AM`/`PM` (`apm` with `en_am`/`en_pm`, `fontnum: 2`, `align: "left"`, uniform `w × h` canvas) WORKS LIVE** on `boAt Xtend fw 15` (12-hour mode)!
    - **`custom/weather` remains blank on `fw 15`** even with live synced weather (`11°C` in Watch Weather app) and exact `ProtocolUtil.js` `style: 2`, `fontnum: 13`, `align: "left"`, `≥60 px` box → treat as unsupported/ignored in the `ID206 fw 15` `.iwf` renderer (alongside `anima`, `secondlo`, and raw `content`).
- **v3.5.0 Voice Actions & Find My Phone Stop Fix:**
  - **Find My Phone stop bug fixed:** `03 26 00` and `07 02 00` now decode as `FindPhoneStopped`, 2-byte `07 02` decodes as `FindPhoneToggled` (with 1.5s debounce), `WatchSyncService` synchronizes `Ringtone` + `Vibrator` cleanup with `notifyWatch = false` on watch-originated stops (preventing BLE echo loops & orphaned looping ringtones).
  - **Gemini Function Calling (`WatchVoiceActions.kt`):** 9 safe tools (`toggle_watch_setting`, `set_watch_brightness`, `switch_watch_face`, `get_watch_telemetry`, `set_reminder_schedule` (`03 20`/`03 60`), `set_watch_alarm` (`03 02` exact `HH:MM`), `find_phone`, `find_watch`, `sync_watch`) executed locally in `WatchSyncService` with zero second API call (`V3 0x0016` confirmation). Hard-excludes `03 27`, `F0 01`/`F0 02`/`F0 03`, `03 22`, `03 30`, and `V3 0x0008 op=2`.
- **v3.5.1 Hardware Fixes (Find My Phone Polarity & V3 `0x000E`/`0x000F` Alarms):**
  - **Find My Phone `07 02` polarity fixed:** hardware-verified inverted on `boAt Xtend (ID206, fw 15)` — **`07 02 00` = START (ON)** and **`07 02 01` = STOP (OFF)** (matching `06 04 00`/`01` Find Watch and `06 01 00`/`01` Play/Pause). Added raw RX hex logging for `FindPhone*` events.
  - **V3 `0x000E` (`IDOV3SetAlarm`) & `0x000F` (`IDOV3GetAlarm`) replace legacy `03 02`:** verified byte-for-byte (including CRC16 `0xC27D` / `0x1828`) against `d3nd3/toobur-veryfit-research` `set_alarms_and_sports.txt` and `get_alarm.txt`. Legacy `03 02` also had `status` inverted (`0x55` = active/displayed, `0xAA` = hidden/deleted, `repeat` bit0 = master enable, bits 1..7 = Mon..Sun). `IdoBleManager` now fetches `V3 0x000F` on sync before merging/writing all 10 slots via chunked `V3 0x000E` on `0x0AF6`, verifies the ACK (`status=0`), and injects active alarm summaries into `WatchVoiceContext` so Gemini can answer *"view my upcoming alarms"*.
  - **Note on watch UI (`IMG20270101160709/17/26.heic`):** those photos show the **Alexa** app's `Alarms`/`Reminders`/`Timers` tabs (separate from the watch's built-in **Clock → Alarm** app populated by `V3 0x000E`).
- **v3.6.0 — JARVIS Extreme AI Upgrade:**
  - **Hardware-confirmed `v3.5.1`:** both `07 02` Find My Phone polarity fix and `V3 0x000E`/`0x000F` watch alarms verified live on `boAt Xtend (ID206, fw 15)`.
  - **`JarvisStore.kt`:** persistent persona/name/language/maxWords, 3-min rolling **multi-turn `ConversationMemory`**, long-term **Memory Bank notes**, **One-Phrase Modes/Macros** (`Sleep`, `Focus`, `Gym`, `Morning`), and **Smart Home HTTP(S) Webhooks** (Home Assistant / ntfy / IFTTT).
  - **21 safe allowlisted tools (`WatchVoiceActions.kt`) + multi-tool batching:** watch BLE (9) + phone media/flashlight/battery/timer/alarm/notifications/app-launcher (7) + notes/modes/webhooks (5), with all dangerous opcodes (`03 27`, `F0 01/02/03`, `03 22`, `03 30`, delete dial) permanently blocked.
  - **Offline Fast-Path (`GeminiQuotaSaver.kt`) + Google Search Grounding (`GeminiService.kt`):** instant 0-API-call regex execution for common commands, cleaned `MODEL_CANDIDATES`, optional live `google_search` grounding (auto-retried without tools on HTTP 400), and rich 7-day health + notification digest context.
  - **`JarvisExtremeCard.kt`:** collapsible settings card & 1-tap Mode Macro strip inside the Gemini AI tab.
- **v3.7.0 — Expanded Phone Controls, Quick Reply, Calendar & Fixed Google Search Grounding:**
  - **26 safe allowlisted tools (`WatchVoiceActions.kt`):** added `web_search`, `reply_last_notification` (via native `RemoteInput` captured in `NotificationCollectorService`), `set_ringer_mode` (`NORMAL`/`VIBRATE`/`SILENT`), `open_system_panel` (`WIFI`/`BLUETOOTH`/`HOTSPOT`/`AIRPLANE`/`DISPLAY`/`SOUND`/`BATTERY`/`NOTIFICATIONS`), `get_calendar_events` (`CalendarContract.Instances`), and expanded `open_phone_app` to 16 apps with Android 11+ `<queries>` visibility.
  - **Fixed `get_notifications` empty bug:** `NotificationCollectorService` now writes directly into both `recentNotifications` and `WatchSettingsRepository.recordNotification(...)` even when BLE is disconnected.
  - **Fixed Google Search Grounding:** added dedicated `web_search(query)` tool + `SEARCH_MODEL_CANDIDATES` (`gemini-2.5-flash` first, separate `search_` cooldown bucket) so `google_search` is never silently stripped on HTTP 400.
- **v3.7.1 — Free Web Search Fallback & Background App Launch Fix:**
  - **Root cause of `"Opening WhatsApp"` not opening on Realme/Android 10+:** background `Service` `startActivity()` is blocked by OS BAL restrictions without `SYSTEM_ALERT_WINDOW`. Added `SYSTEM_ALERT_WINDOW` + `Allow Instant App Launch (Overlay)` button in `JarvisExtremeCard`, plus clickable high-priority notification fallback (`PendingIntent`) when overlay isn't granted.
  - **Root cause of `Search failed: HTTP 429`:** Gemini native `google_search` hit free-tier Search quota and printed raw JSON. Added zero-quota **`FreeWebSearch.kt`** (DuckDuckGo Instant Answer + Google News RSS) summarized concisely via Flash-Lite (or raw top headline fallback), and restored **`gemini-3.5-flash-lite`** (confirmed live in AI Studio Rate Limits screenshot).
