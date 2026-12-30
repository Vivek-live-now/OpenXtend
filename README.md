# OpenXtend

**OpenXtend** is a 100% open-source, zero-telemetry, cloud-independent Android companion application for the **boAt Xtend** smartwatch (manufactured by Shenzhen DO Intelligent Technology / iDO, platform **ID206** on the **Realtek RTL8762D** SoC).

---

## Why OpenXtend?

The official `com.boat.Xtend.two` ("boAt Wave") app and the OEM `VeryFit` app depend on closed, remote cloud infrastructure:
1. When boAt's backend expired, **Alexa broke** and the **Watch Face Market died**.
2. OEM apps upload your steps, heart rate, and device telemetry to external foreign servers.
3. Official apps frequently break background connection on newer Android versions.

**OpenXtend replaces all of that with a clean, modern, offline-first Android app:**
* **Zero Cloud Dependency:** Runs 100% locally on your phone (optional user-supplied Gemini API key only for voice AI). No logins, no tracking, no OEM servers.
* **Instant Time, Format & Weather Sync:** Synchronizes RTC clock (`03 01`), 12h/24h format (`03 11`, 17-byte struct), and live weather directly over BLE.
* **Live Telemetry & V3 Health Sync:** Battery level/% and cell voltage (`mV`), steps, live HR (`02 A0`), plus hardware-verified V3 `0x0004` sync for Heart Rate (`0x03`), Stress (`0x02`), SpO2 (`0x01`), and Sleep (`0x07`).
* **Native Watch Voice / AI (`0x11` mSBC + `V3 0x0016`):** Captures the watch's live 16 kHz HFP wideband **mSBC** mic stream (`11 02`), decodes it in pure Kotlin (`MsbcDecoder`), transcribes/answers via Gemini with quota-saving controls (`GeminiQuotaSaver`), and renders replies **directly on the native Alexa watch screen** via `V3 0x0016`.
* **Direct Notifications & Hardware Controls:** Native `NotificationListenerService` converts WhatsApp, Telegram, Signal, SMS, and incoming call alerts into iDO `0x05` packets; controls cover Raise-to-Wake (`03 28`), Music Control (`03 2A`), Brightness (`03 32`), Wrist Hand (`03 22`), Continuous HR/SpO2/Stress (`03 25`/`03 44`/`03 45`), Reminders (`03 20`/`03 60`), DND (`03 29`), Find My Watch (`06 04`), and Reboot (`F0 01`).
* **Complete On-Device Watch Face Toolchain (`CloudDialMake` + `VeryWatchTool` on Android):**
  * **8 Built-in Native `240×280` Presets:** `Neko Peek`, `Saiyan Aura`, `Mochi Beam`, `Photo Dial` (`wallpaper.z`), `Cyber OLED`, `Minimal Analog` (with live complications), `Fitness HUD`, and `Solar Amber` — compiled natively in Kotlin (`NativeIwfBuilder` + `FastLz` `1024 B` blocks) with baked RGB565 vertical-gradient glyphs (`fgrender="0x0"`) and weather `-`/`°C`/`°F` glyphs.
  * **Import & Compile Project `.zip` Files:** Imports VeryWatchTool / CloudDialMake `.zip` projects (`iwf.json`, `iwf1.json`, `font.json`, PNG/BMP/JPG), renders a live WYSIWYG preview (including analog hand pivot rotation, digits, icons, `anima`, `progressbar`, `ring`), strips `_24bit`/`LZ4` traps, supports `MONO4` (`102`, `bpp == 4`), optionally scales `IDW13`/`IDW17`/`IDW18`/`IDW20`/`GTX03`/`GTX10` layouts to `240×280`, and compiles directly to `ID206`-safe `.iwf` / `.iwf.lz`.
  * **Inspect / Unpack Local `.iwf` & `.iwf.lz`:** Decodes embedded `RAW\0` previews (`0x85`, `BGR565`, `MONO4`, `ARGB8888`, `RGB222`, `JPG\0`), metadata, widget lists, and compatibility warnings *before* flashing, plus single-`RAW\0` `wallpaper.z` photo wallpapers (`V3 0x0032` clock style).
  * **Export Editable `.zip` Projects:** Exports any OpenXtend Studio design or unpacked `.iwf`/`.iwf.lz` as a standard VeryWatchTool/CloudDialMake `.zip` (`iwf.json`, `font.json`, PNG folders).
  * **Slot Management & Verified Flashing:** Fetch installed faces (`V3 0x0006`), switch/delete/prepare slots (`V3 0x0008`), auto-pick non-colliding filenames (`Auto Unique`), run a safe `D1 01`-only probe, and flash via ACK-verified `0xD1` over `0x0AF6`/`0x0AF7` with additive byte-sum verification.
* **GATT & Audio Stream Diagnostics:** Full GATT service/characteristic/descriptor reader + capability table dump (`02 02`, `02 07`, `02 F0`, `V3 0x001A`, `V3 0x0006`, `V3 0x0007`) and live watch-mic audio monitor/recorder with hex dump export.

> See [`docs/PROTOCOL_NOTES.md`](docs/PROTOCOL_NOTES.md) for the live **boAt Xtend** GATT dump, verified V3 CRC16 framing, `0x11` mSBC + `V3 0x0016` Alexa protocol, `0xD1` ACK state machine, `VeryWatchTool`/`CloudDialMake`/`VeryLoad` analysis, and A200 opcode audit notes.

---

## Protocol Specification

OpenXtend communicates with the watch using the **Realtek / iDO BLE Protocol**:

* **GATT Service:** `00000af0-0000-1000-8000-00805f9b34fb` (`0x0AF0`)
* **Control Write (Phone -> Watch):** `00000af6-0000-1000-8000-00805f9b34fb` (`0x0AF6`) — GET/SET/BIND/MSG/short V3/`0xD1` watch faces
* **Control Notify (Watch -> Phone):** `00000af7-0000-1000-8000-00805f9b34fb` (`0x0AF7`) — replies, events, `0xD1` ACKs
* **Bulk Write (Phone -> Watch):** `00000af1-0000-1000-8000-00805f9b34fb` (`0x0AF1`) — large V3 frames (`>50 B`), OTA
* **Bulk Notify (Watch -> Phone):** `00000af2-0000-1000-8000-00805f9b34fb` (`0x0AF2`) — bulk replies

### Packet Map:

| Command | Wire Bytes (Sent to `0x0AF6`) | Description |
| :--- | :--- | :--- |
| **Bind / Pair Watch** | `04 01 F1 01 01 02 02 01 00` | Triggers pairing checkmark on screen & locks bond |
| **Get Device Info** | `02 01` | Query FW version, Device ID, Battery status |
| **Get Battery** | `02 05` | Query level % and cell voltage in mV |
| **Get Live Activity**| `02 08` | Query real-time steps & distance |
| **Get Live Data** | `02 A0` | Query current steps, calories, distance, and live HR (byte 18) |
| **Set Time** | `03 01 [Y_LO] [Y_HI] [M] [D] [h] [m] [s] [dow] 00 00...` | 16-byte atomic RTC time sync |
| **Set Units / 12-24h** | `03 11 [dist] [wt] [temp] 00 [lang] [1=24h/2=12h] 00...` | 17-byte unit & clock format struct |
| **Raise to Wake** | `03 28 [AA/55] 05 01 00 00 17 3B` | `AA` = Enabled, `55` = Disabled |
| **Music Control** | `03 2A [AA/55] 55` | `AA` = Enabled, `55` = Disabled |
| **Brightness** | `03 32 ...` | 12-byte brightness / auto-brightness config |
| **Find Watch** | `06 04 [00/01]` | Triggers watch vibration motor (replaces legacy `03 21`) |
| **Incoming Call** | `05 01 01 01 00 [len] [Name...]` | Shows caller name on watch screen |
| **End Call** | `05 02 01` | Dismisses incoming call alert |
| **Alerts / Fallback** | `05 03 [chunks] [idx] [type] [len]...` | WhatsApp/Telegram/SMS alerts (optional AI fallback) |
| **Alexa Login / Audio** | `11 10 00` / RX `11 02` / TX `11 08` | Live 16 kHz HFP mSBC mic streaming (`2 × 57 B`/pkt) |
| **Alexa Native Reply** | V3 `0x0016` (RX ACK `[0x01]`) | Displays reply text on native Alexa watch screen |
| **Health Sync (V3)** | V3 `0x0004` (`0x01` SpO2, `0x02` Stress, `0x03` HR, `0x07` Sleep) | RX omits trailing CRC16 (`len = wire_len - 1`) |
| **Watch Faces (V3)** | V3 `0x0006` (list), `0x0008` (`1`=set, `2`=del, `3`=prep), `0x0032` (photo style) | Paired with `0xD1` upload (`1024 B` FastLZ, additive sum) |
| **Reboot Watch** | `F0 01` | Hardware reset |
| **Shutdown Watch**| `F0 03` | Power off |

> **Safety note:** Never send `0x03 0x27` — on iDO/A200 firmware it triggers **FACTORY DEFAULT** (`VBUS 115`), not screen timeout.

---

## vs. Desktop Tools (`VeryWatchTool` / `CloudDialMake` / `VeryLoad`)

| Area | OpenXtend (Android) | Desktop Toolchain |
| :--- | :--- | :--- |
| **Workflow** | Single Android app (preview, compile, inspect, unpack, flash) | 3 separate tools (Qt editor + Qt/C++ compiler + Python uploader) |
| **boAt Xtend (`ID206`) BLE** | Hardware-verified (`0x0006`, `0x0008`, `1024 B` FastLZ, no `D1 08`) | `VeryLoad` fails on boAt Xtend (`0x31`, `D1 08`, `4096 B` blocks) |
| **`.iwf` / `.iwf.lz` Compiler** | On-device FastLZ `.iwf.lz` + `MONO4` (`102`) + auto `240×280` scaling | `CloudDialMake` GUI outputs uncompressed `.iwf` only; `VeryWatchTool` build buttons are unwired |
| **Inspect & Unpack** | Decodes embedded `RAW\0` previews + exports editable `.zip` | `VeryWatchTool` only opens `iwf.json`, not compiled `.iwf` |
| **Custom Drag-and-Drop Art** | Preset + Studio toggles; export `.zip` for desktop pixel editing | Full freeform `QGraphicsScene` canvas & 45-field JSON inspector |

---

## Architecture & Codebase

```
OpenXtend/
├── app/
│   ├── src/main/java/org/openxtend/
│   │   ├── MainActivity.kt                 # Jetpack Compose UI shell & tabs
│   │   ├── OpenXtendApp.kt                 # Application lifecycle & service launcher
│   │   ├── ai/
│   │   │   ├── GeminiService.kt            # Audio transcription & AI replies
│   │   │   └── GeminiQuotaSaver.kt         # Rate/quota protection helpers
│   │   ├── ble/
│   │   │   ├── IdoGattAttributes.kt        # UUID constants
│   │   │   ├── IdoBleManager.kt            # BluetoothLeScanner, FIFO queue & V3/D1 flows
│   │   │   ├── IdoPacketEncoder.kt         # V1/V2 packet builders (GET, SET, MSG)
│   │   │   ├── IdoPacketDecoder.kt         # Telemetry & event parser
│   │   │   ├── IdoV3Protocol.kt            # V3 CRC16 framing, 0x0004/0x0006/0x0008/0x0016/0x0032
│   │   │   └── IdoBulkTransferManager.kt   # ACK-verified 0xD1 uploader & container validator
│   │   ├── data/
│   │   │   └── WatchSettingsRepository.kt  # Local persisted settings
│   │   ├── model/
│   │   │   └── WatchModels.kt              # Connection state & telemetry dataclasses
│   │   ├── service/
│   │   │   ├── WatchSyncService.kt         # Persistent foreground service
│   │   │   └── NotificationCollectorService.kt # Android NotificationListenerService
│   │   ├── util/
│   │   │   ├── AudioUtils.kt               # Peak normalization & WAV helpers
│   │   │   ├── MsbcDecoder.kt              # Pure-Kotlin 16 kHz HFP mSBC decoder
│   │   │   └── WatchAudioPlayer.kt         # Local playback of captured watch audio
│   │   ├── watchface/
│   │   │   ├── FastLz.kt                   # Pure-Kotlin FastLZ level-2 block codec (1024 B)
│   │   │   ├── NativeIwfBuilder.kt         # Native iwf\0, RAW\0 (0x85/MONO4) & wallpaper.z builder
│   │   │   ├── IwfContainerCodec.kt        # .iwf/.iwf.lz inspector, RAW decoder, ZIP compiler/exporter
│   │   │   ├── WatchFaceGenerator.kt       # Studio preview renderer & local IWF1 exporter
│   │   │   └── WatchFaceModels.kt          # Presets, styles, widgets & config models
│   │   ├── weather/
│   │   │   └── WeatherService.kt           # Live weather sync
│   │   └── ui/
│   │       ├── components/                 # Shared UI components
│   │       ├── screens/                    # Dashboard, Controls, Notifications, WatchFace Studio
│   │       └── theme/                      # OLED tactical dark theme
│   └── src/test/java/org/openxtend/
│       ├── AudioUtilsTest.kt               # Audio processing unit tests
│       ├── GeminiQuotaSaverTest.kt         # Quota-saving unit tests
│       ├── IdoExtendedProtocolTest.kt      # Extended opcode unit tests
│       ├── IdoPacketDecoderTest.kt         # Telemetry decoding unit tests
│       ├── IdoPacketEncoderTest.kt         # Wire-format unit tests
│       ├── IdoV3ProtocolTest.kt            # V3 framing & dial/voice payload tests
│       ├── IwfContainerCodecTest.kt        # RAW/MONO4, inspector & ZIP adapter tests
│       ├── MsbcDecoderTest.kt              # mSBC CRC-8 & decoder tests
│       ├── NativeIwfBuilderTest.kt         # FastLZ, iwf\0, wallpaper.z & D1 probe tests
│       └── WatchFaceGeneratorTest.kt       # Preview & metadata unit tests
```

---

## Building & Installing

### Requirements:
* Android SDK 34 (compileSdk 34, minSdk 26)
* JDK 17+
* Gradle 8.4 (via wrapper)

### Build APKs:
```bash
./gradlew assembleDebug assembleRelease
```
Outputs:
* `app/build/outputs/apk/debug/app-debug.apk`
* `app/build/outputs/apk/release/app-release.apk`

### Run Unit Tests:
```bash
./gradlew testDebugUnitTest
```

> CI runs unit tests and builds signed release + debug APKs automatically on every push via [`.github/workflows/android.yml`](.github/workflows/android.yml).
