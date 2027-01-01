# OpenXtend

[![Android CI](https://github.com/Vivek-live-now/OpenXtend/actions/workflows/android.yml/badge.svg)](https://github.com/Vivek-live-now/OpenXtend/actions/workflows/android.yml)
[![Latest Release](https://img.shields.io/github/v/release/Vivek-live-now/OpenXtend?color=00E5FF)](https://github.com/Vivek-live-now/OpenXtend/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

**OpenXtend** is a 100% open-source, zero-telemetry, cloud-independent Android companion application for the **boAt Xtend** smartwatch (manufactured by Shenzhen DO Intelligent Technology / iDO, platform **ID206** on the **Realtek RTL8762D** SoC).

---

## Live Hardware & App Gallery

### Running Live on boAt Xtend (`ID206, fw 15`)

| Custom `J.A.R.V.I.S. 2` Hybrid Face (`v3.4.3`) | Native Alexa Screen — Gemini AI Science | Native Alexa Screen — Gemini AI Joke |
| :---: | :---: | :---: |
| <img src="docs/images/watch-jarvis-live.jpg" width="260" alt="J.A.R.V.I.S. 2 watch face live on boAt Xtend showing 10:57:15 AM, FRI 01, 82%, JARVIS, 27 steps" /> | <img src="docs/images/watch-alexa-kepler.jpg" width="260" alt="Live Gemini AI Kepler's laws answer rendered natively on boAt Xtend Alexa screen" /> | <img src="docs/images/watch-alexa-joke.jpg" width="260" alt="Live Gemini AI joke rendered natively on boAt Xtend Alexa screen" /> |

### Inside the Android App

| Watch Face Studio & Live Flash | Cloud-Dial Canvas Editor | Assets & BG Generator | Layers (29 Widgets) |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/app-watchface-studio.jpg" width="210" alt="Watch Face Studio hero preview and live D1 02 00 transfer" /> | <img src="docs/images/app-editor-canvas.jpg" width="210" alt="Cloud-Dial Studio drag-and-drop canvas editor" /> | <img src="docs/images/app-editor-assets.jpg" width="210" alt="Root images manager and procedural background generator" /> | <img src="docs/images/app-editor-layers.jpg" width="210" alt="29-widget layer list with reorder and auto-prune" /> |

| Presets, Templates & Library | Gemini AI Voice Log | Hardware Controls | Notification Bridge |
| :---: | :---: | :---: | :---: |
| <img src="docs/images/app-presets-templates.jpg" width="210" alt="Watch face presets, Ultimate templates, and local library" /> | <img src="docs/images/app-gemini-ai.jpg" width="210" alt="Gemini AI voice history and 0x11 mSBC status" /> | <img src="docs/images/app-controls.jpg" width="210" alt="Hardware controls with safety-guarded 0x03 0x27 timeout" /> | <img src="docs/images/app-alerts.jpg" width="210" alt="Notification bridge test pipeline and per-app filters" /> |

### JARVIS Extreme AI (`v3.7.1`)

| Live Actions & `V3 0x0016` ACK | Free Live Web Search & Follow-Ups | Multi-Turn Persona & Hinglish Wit |
| :---: | :---: | :---: |
| <img src="docs/images/app-jarvis-actions.jpg" width="240" alt="Instant WhatsApp launch, Wi-Fi settings, live Jan 1 headlines, and V3 0x0016 ACK" /> | <img src="docs/images/app-jarvis-web.jpg" width="240" alt="Free DuckDuckGo + Google News RSS cricket score and multi-turn Q&A" /> | <img src="docs/images/app-jarvis-wit.jpg" width="240" alt="JARVIS persona with Hinglish humor, name memory, and calculus on wrist" /> |

---

## Why OpenXtend?

The official `com.boat.Xtend.two` ("boAt Wave") app and the OEM `VeryFit` app depend on closed, remote cloud infrastructure:
1. When boAt's backend expired, **Alexa broke** and the **Watch Face Market died**.
2. OEM apps upload your steps, heart rate, and device telemetry to external servers.
3. Official apps frequently drop background connections on newer Android versions.

**OpenXtend replaces all of that with a clean, modern, offline-first Android app:**
* **Zero Cloud Dependency:** Runs 100% locally on your phone (optional user-supplied Gemini API key only for voice AI). No logins, no tracking, no OEM servers.
* **Instant Time, Format & Weather Sync:** Synchronizes RTC clock (`03 01`), 12h/24h format (`03 11`, 17-byte struct), and live weather (`0A 01` + `0A 02`) directly over BLE.
* **Live Telemetry & Health History:** Battery % and cell voltage (`mV`), steps, live HR (`02 A0`), V3 `0x0004` sync for Heart Rate (`0x03`), Stress (`0x02`), SpO2 (`0x01`), and Sleep (`0x07`), concentric **Activity Rings** (with **Active Move kcal** separated from raw watch **BMR + Active** total), 24-hour step bars, sparkline trend cards, Training workout tracker, Profile/Goals/Badges, Watch Shortcuts, and local JSON backup.
* **JARVIS Extreme AI (`0x11` mSBC + `V3 0x0016` + 26 Safe Tools):** Captures the watch's live 16 kHz HFP wideband **mSBC** mic stream (`11 02`), decodes it in pure Kotlin (`MsbcDecoder`), and renders replies **directly on the native Alexa watch screen** via `V3 0x0016`. Includes **26 allowlisted watch/phone tools** (multi-tool batching), **multi-turn memory** (3-min TTL), **persona/language/name** (`JARVIS`, `Hinglish`, `Hindi`, `Coach`, `Tactical`, `Custom`), **Memory Bank notes**, **One-Phrase Modes** (`Sleep`/`Focus`/`Gym`/`Morning`), **Smart Home HTTP(S) Webhooks**, **native `RemoteInput` quick-reply**, **Calendar event reading**, **16-app launcher** (instant via Overlay + notification fallback), **offline fast-path (0 API calls)**, **Google Search grounding**, and automatic zero-quota **DuckDuckGo + Google News RSS** live web search fallback.
* **Verified Watch Alarms & Find My Phone:** Byte-exact **V3 `0x000E` / `0x000F`** 10-slot alarms (with live readback & ACK verification) and hardware-fixed **`07 02`** Find My Phone polarity (`00` start / `01` stop, loop/vibrator cleanup with zero echo loops).
* **Direct Notifications & Hardware Controls:** Native `NotificationListenerService` converts WhatsApp, Telegram, Signal, SMS, Instagram, and incoming call alerts into iDO `0x05` packets; controls cover Raise-to-Wake (`03 28`), Music Control (`03 2A`), Brightness (`03 32`), Wrist Hand (`03 22`), Continuous HR/SpO2/Stress (`03 25`/`03 44`/`03 45`), Reminders (`03 20`/`03 60`), DND (`03 29`), Find My Watch (`06 04`), Reboot (`F0 01`), Shutdown (`F0 03`), and clean **Exit App & Auto-Stop on Disconnect**.
* **On-Device Watch Face Studio (`240×280` ID206):**
  * **19 Ready-to-Edit Presets & Templates:** 8 Studio presets (`Neko Peek`, `Saiyan Aura`, `Mochi Beam`, `Photo Dial`, `Cyber OLED`, `Minimal Analog`, `Fitness HUD`, `Solar Amber`) + 11 Ultimate templates (`J.A.R.V.I.S.`, `Arabic 1–12`, `Neon Hybrid`, `LED Matrix Pro`, `Roman Gold`, `Diver Night`, `Chrono Sport`, `LCD Retro`, `Bauhaus Dots`, `Hollow Neon`, `Clean Blank`).
  * **Full Cloud-Dial Editor (29 Widget Types):** Tap/drag canvas, grid & snap, Box/Clean selection toggle, undo/redo, persistent font & analog drafts, live mini preview, auto-pruning of unused assets, live watch-reported KB budget (`V3 0x0006` `maxSize`), and pinch/pan **Image Crop & Adjuster** (`Cover`/`Fit`/`Blur Fill`, brightness, contrast, saturation, vignette, dim, rotate, flip).
  * **Rich Typography & Analog Assets:** **18 built-in fonts** (including `Stark Dot`, `Stark Grid`, `HUD Bevel`, `Wide Cyber`, `Stencil`, `Double Line`, `Sport Italic`, `Cute Round`) + custom `.ttf`/`.otf` import, **30 curated swatches + custom `#RRGGBB`/RGB picker**, gradients, italic skew, drop shadows, pill/border/underline badges, kerning/tighten, **12 analog dials**, **12 hand/needle styles**, **14 stickers**, and **6 procedural backgrounds**.
  * **Import, Inspect, Compile & Export:** Imports/exports standard `.zip` projects (`iwf.json`, `font.json`, PNG folders), inspects local `.iwf` / `.iwf.lz` / `wallpaper.z` (`RAW\0` `0x85`, `BGR565`, `MONO4`, `ARGB8888`, `RGB222`, `JPG\0`), compiles `1024 B` FastLZ `.iwf.lz` with `fgrender="0x0"` baked RGB565 glyphs, auto-bakes `custom/content` labels into crisp PNG icons, saves faces to a local Library, shares bezel mockup PNGs, and flashes via ACK-verified `0xD1` over `0x0AF6`/`0x0AF7`.
* **5 App Themes & Diagnostics:** `Cyber`, `Midnight`, `Solar`, and more; full GATT service/characteristic/capability inspector (`02 02`, `02 07`, `02 F0`, `V3 0x001A`, `V3 0x0006`, `V3 0x0007`) and live watch-mic audio capture/playback/hex log.

> See [`docs/PROTOCOL_NOTES.md`](docs/PROTOCOL_NOTES.md) for the live **boAt Xtend** GATT dump, V3 CRC16 framing, `0x11` mSBC + `V3 0x0016` Alexa protocol, `0xD1` ACK state machine, `VeryWatchTool`/`CloudDialMake`/`VeryLoad` findings, and verified `fw 15` widget behavior.

---

## boAt Xtend (`ID206, fw 15`) Watch Face Widget Status

| Status | Widgets / Features |
| :--- | :--- |
| **Verified Working** | `hour`, `min`, `second`, `apm` (`en_am`/`en_pm` in 12h mode), `date`, `day`, `week` (`en_sun..sat` incl. `en_tue`, `en_thur`), `step`, `heartrate`, `calorie`, `distance`, `battery`, `content` (auto-baked to PNG `icon`), `progressbar`, analog hands (`h.png`/`m.png`/`ss.png`), single-RAW `wallpaper.z` (`V3 0x0032` `location=1..9`) |
| **Ignored by `fw 15`** | `custom/weather` (blank on `.iwf` faces even though Watch Weather app shows live synced temp), `anima` (frozen on frame 0), `secondlo`, raw unbaked `content` text |

---

## Protocol Specification

OpenXtend communicates with the watch using the **Realtek / iDO BLE Protocol**:

* **GATT Service:** `00000af0-0000-1000-8000-00805f9b34fb` (`0x0AF0`)
* **Control Write (Phone -> Watch):** `00000af6-0000-1000-8000-00805f9b34fb` (`0x0AF6`) — GET/SET/BIND/MSG/V3/`0xD1` watch faces
* **Control Notify (Watch -> Phone):** `00000af7-0000-1000-8000-00805f9b34fb` (`0x0AF7`) — replies, events, `0xD1` ACKs
* **Bulk Write (Phone -> Watch):** `00000af1-0000-1000-8000-00805f9b34fb` (`0x0AF1`) — large V3 frames (`>50 B`), OTA
* **Bulk Notify (Watch -> Phone):** `00000af2-0000-1000-8000-00805f9b34fb` (`0x0AF2`) — bulk replies

### Packet Map

| Command | Wire Bytes (Sent to `0x0AF6`) | Description |
| :--- | :--- | :--- |
| **Bind / Pair Watch** | `04 01 F1 01 01 02 02 01 00` | Triggers pairing checkmark on screen & locks bond |
| **Get Device Info** | `02 01` | Query FW version, Device ID, Battery status |
| **Get Battery** | `02 05` | Query level % and cell voltage in mV |
| **Get Live Data** | `02 A0` | Steps, total kcal (incl. resting BMR), distance, live HR (byte 18) |
| **Set Time** | `03 01 [Y_LO] [Y_HI] [M] [D] [h] [m] [s] [dow] 00 00...` | 16-byte atomic RTC time sync |
| **Set Units / 12-24h** | `03 11 [dist] [wt] [temp] 00 [lang] [1=24h/2=12h] 00...` | 17-byte unit & clock format struct |
| **Raise to Wake** | `03 28 [AA/55] 05 01 00 00 17 3B` | `AA` = Enabled, `55` = Disabled |
| **Music Control** | `03 2A [AA/55] 55` | `AA` = Enabled, `55` = Disabled |
| **Brightness** | `03 32 ...` | 12-byte brightness / auto-brightness config |
| **Weather Sync** | `03 2D AA ...`, `0A 01` (18 B), `0A 02` (20 B) | Enables & pushes current + 3-day forecast & city |
| **Find Watch** | `06 04 [00/01]` | Triggers watch vibration motor (replaces legacy `03 21`) |
| **Watch Alarms (V3)** | V3 `0x000E` (set) / `0x000F` (get) | 10-slot alarms (`status=0x55` active / `0xAA` hidden, `repeat` bit0=ON) |
| **Find Phone (Watch→Phone)** | RX `07 02` (`00`=start, `01`=stop) / `03 26` | Synchronized looping ringtone + vibrator with debounce |
| **Incoming Call** | `05 01 01 01 00 [len] [Name...]` | Shows caller name on watch screen |
| **End Call** | `05 02 01` | Dismisses incoming call alert |
| **Alerts / Fallback** | `05 03 [chunks] [idx] [type] [len]...` | WhatsApp/Telegram/SMS/Instagram alerts |
| **Alexa Login / Audio** | `11 10 00` / RX `11 02` / TX `11 08` | Live 16 kHz HFP mSBC mic streaming (`2 × 57 B`/pkt) |
| **Alexa Native Reply** | V3 `0x0016` (RX ACK `[0x01]`) | Displays reply text on native Alexa watch screen |
| **Health Sync (V3)** | V3 `0x0004` (`0x01` SpO2, `0x02` Stress, `0x03` HR, `0x07` Sleep) | RX omits trailing CRC16 (`len = wire_len - 1`) |
| **Watch Faces (V3)** | V3 `0x0006` (list), `0x0008` (`1`=set, `2`=del, `3`=prep), `0x0032` (photo style) | Paired with `0xD1` upload (`1024 B` FastLZ, additive sum) |
| **Reboot Watch** | `F0 01` | Hardware reset |
| **Shutdown Watch** | `F0 03` | Power off |

> **Safety notes:** Never send `0x03 0x27` — on iDO/A200 firmware it triggers **FACTORY DEFAULT** (`VBUS 115`), not screen timeout. `0x03 0x22` controls Wrist L/R (not anti-lost), and `0x03 0x30` controls notifications (not HR alert).

---

## Architecture & Codebase

```text
OpenXtend/
├── app/
│   ├── src/main/java/org/openxtend/
│   │   ├── MainActivity.kt                  # Jetpack Compose UI shell & tabs
│   │   ├── OpenXtendApp.kt                  # Application lifecycle & service launcher
│   │   ├── ai/
│   │   │   ├── GeminiService.kt             # Audio/text AI, multi-turn & Search grounding
│   │   │   ├── GeminiQuotaSaver.kt          # Quota protection & 0-API fast-path router
│   │   │   ├── WatchVoiceActions.kt         # 26 allowlisted watch/phone/JARVIS tools
│   │   │   ├── JarvisStore.kt               # Persona, memory, notes, modes & webhooks
│   │   │   └── FreeWebSearch.kt             # Zero-quota DDG + Google News RSS fallback
│   │   ├── ble/
│   │   │   ├── IdoGattAttributes.kt         # UUID constants
│   │   │   ├── IdoBleManager.kt             # Scanner, FIFO queue & V3/D1 flows
│   │   │   ├── IdoPacketEncoder.kt          # V1/V2 packet builders (GET, SET, MSG)
│   │   │   ├── IdoPacketDecoder.kt          # Telemetry & event parser
│   │   │   ├── IdoV3Protocol.kt             # V3 CRC16 framing, 0x0004/0006/0008/0016/0032
│   │   │   └── IdoBulkTransferManager.kt    # ACK-verified 0xD1 uploader & validator
│   │   ├── data/
│   │   │   ├── HealthHistoryRepository.kt   # Daily snapshots, active kcal, workouts, goals
│   │   │   ├── WatchFaceLibraryRepository.kt# Local saved watch face library
│   │   │   └── WatchSettingsRepository.kt   # Local persisted settings
│   │   ├── model/
│   │   │   └── WatchModels.kt               # Connection state & telemetry dataclasses
│   │   ├── service/
│   │   │   ├── WatchSyncService.kt          # Persistent foreground service
│   │   │   └── NotificationCollectorService.kt # Android NotificationListenerService
│   │   ├── util/
│   │   │   ├── AudioUtils.kt                # Peak normalization & WAV helpers
│   │   │   ├── MsbcDecoder.kt               # Pure-Kotlin 16 kHz HFP mSBC decoder
│   │   │   └── WatchAudioPlayer.kt          # Local playback of captured watch audio
│   │   ├── watchface/
│   │   │   ├── FastLz.kt                    # Pure-Kotlin FastLZ level-2 codec (1024 B)
│   │   │   ├── NativeIwfBuilder.kt          # Native iwf\0, RAW\0 (0x85/MONO4) & wallpaper.z
│   │   │   ├── IwfContainerCodec.kt         # Inspector, RAW decoder, ZIP compiler/exporter
│   │   │   ├── WatchFaceAssetStudio.kt      # 18 fonts, 12 dials, 12 hands, 14 stickers, prune
│   │   │   ├── StudioTemplates.kt           # 11 Ultimate ready-to-edit templates
│   │   │   ├── WatchFaceGenerator.kt        # Studio preview renderer & local IWF1 exporter
│   │   │   └── WatchFaceModels.kt           # Presets, styles, widgets & config models
│   │   ├── weather/
│   │   │   └── WeatherService.kt            # Open-Meteo live weather sync
│   │   └── ui/
│   │       ├── components/                  # Shared UI components
│   │       ├── screens/                     # Dashboard, Health, Controls, Alerts, Studio & Cropper
│   │       └── theme/                       # 5 customizable OLED themes
│   └── src/test/java/org/openxtend/         # Pure-JVM unit tests (codec, BLE, V3, mSBC, kcal)
├── docs/
│   ├── images/                              # Hardware photos & app screenshots
│   └── PROTOCOL_NOTES.md                    # Live captures, opcodes & fw 15 findings
├── LICENSE                                  # MIT License
└── README.md
```

---

## Building & Installing

### Download Pre-Built APKs
Grab the latest signed **Release** or **Debug** APK from [**GitHub Releases**](https://github.com/Vivek-live-now/OpenXtend/releases/latest).

### Build From Source
**Requirements:** Android SDK 34 (`compileSdk 34`, `minSdk 26`), JDK 17+, Gradle 8.4 (wrapper included).

```bash
./gradlew assembleDebug assembleRelease
./gradlew testDebugUnitTest
```

> CI runs unit tests and builds signed Release + Debug APKs automatically on every push via [`.github/workflows/android.yml`](.github/workflows/android.yml).

---

## License

This project is licensed under the **MIT License** — see the [`LICENSE`](LICENSE) file for details.
