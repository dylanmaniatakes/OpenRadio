# QSO One — decompile findings and OpenRadio mapping

Recorded 2026-12-05 from `QSO One.apk` as supplied by Dylan.

| | |
|---|---|
| File | `QSO One.apk`, 22,609,545 bytes |
| SHA-256 | `5dbb95107aa53420560de833a20cf5bb9a1b19e096e928a47613ed23bcfd6734` |
| Package | `com.qsoone.qso_one` |
| Version | 4.3.0 (versionCode 702), minSdk 24, targetSdk 36 |
| Runtime | **Flutter** (`io.flutter.embedding.android.FlutterActivity` → `MainActivity`), R8-obfuscated Java |
| Shell | `com.pairip.application.Application` (PairIP anti-tamper/licence wrapper) |
| Site | `qso1.net` (App Links for `/net/` and `/beacon/r/`), deep links `qsoone://auth`, `qsoone://connect`, `qsoone://net`, `qsoone://hf` |

## Read this first: the app logic is not in this APK

This is an **ABI-split** bundle (`android:requiredSplitTypes="base__abi,base__density"`). The attached
file is the *base* APK only — 27 MB, 537 entries, **no `lib/` directory**, so there is no
`libapp.so`. That means:

- No Dart sources and no Dart AOT snapshot: all business logic, the radio protocols, every screen and
  every network client live in the missing `split_config.arm64_v8a.apk`.
- jadx gives 3,576 `.java` files, but they are the Flutter engine, ~10 app-specific classes, and the
  bundled plugins' Android halves.
- What follows is therefore a **feature-and-stack inventory**, not a protocol decode. Getting the real
  logic needs the ABI split pulled from the installed app (see "Next extraction step" at the end).

Everything below is evidence-backed: file names, asset inventories, Java classes, string literals.

## Stack (what the plugins prove)

| Evidence | Meaning |
|---|---|
| `com/cloudwebrtc/webrtc/**` | **WebRTC** is the audio transport (`flutter_webrtc`): opus/RTP, ICE, jitter buffer handled by libwebrtc |
| `com/hoho/android/usbserial/driver/{CdcAcm,Ch34x,Cp21xx,Ftdi,Prolific,GsmModem}` | `usb-serial-for-android` — QSO One drives **USB serial radios**: CH340, CP210x, FTDI, PL2303, CDC-ACM, plus GSM modem |
| `com/paramsen/noise` | Noise-suppression library (native) |
| `com/baseflow/geolocator`, `dexterous/flutterlocalnotifications` | Location, scheduled notifications |
| `com/qsoone/beacon_voice/BeaconVoiceNative.java` | JNI bridge for the **beacon voice codec**: `nativeCreate/Init/Process/ReadTap/SetEnabled/SetLive/SetUserGain/Stats` + an RX side (`nativeRxCreate/Process/Read/SetActive/Stats`), i.e. encode + decode + local tap + stats. The `.so` is in the missing split |
| `AndroidManifest` queries: `com.loudtalks` (Zello), `com.zello.ptt.down`, Sonim/Kodiak/Kyocera/Honeywell/RugGear/Runbo PTT intents | Deliberate compatibility with rugged-phone PTT keys and Zello |
| `QsoPttAccessibilityService` | Accessibility service that maps hardware **keycodes seen in other apps** to PTT |
| `PttIntentReceiver` | ~24 SOS/emergency broadcast actions (RugGear, Sonim, Bittium, Kodiak, Kyocera, MCx, SOS1/2) |
| `QsoConnectionService` | Foreground service with session kinds `call` and `reg`, mediaPlayback + microphone + dataSync types, `onTimeout` handling for the 6 h dataSync limit |
| `WeatherPlaybackService` | Dedicated media-playback service for NWR weather audio (`PLAY`/`PAUSE`/`STOP` intents) |
| `RECORD_AUDIO`, `CAPTURE_AUDIO_OUTPUT`, `MODIFY_AUDIO_SETTINGS` | full-duplex audio + capture |
| Play Billing + `billing.properties` | subscription/IAP |

## Feature inventory (from assets)

| Asset | Count | Feature it implies |
|---|---|---|
| `assets/dstar/xlx_reflectors.json`, `xrf_reflectors.json` | 906 each | D-STAR XLX/XRF reflector directory |
| `assets/dstar/dcs_reflectors.json`, `ref_reflectors.json` | 28 / 97 | D-STAR DCS + REF directories |
| `assets/m17/reflectors_seed.json`, `dvref_urfd_reflectors.json` | 132 / 119 | **M17** reflectors (seeded from pistar.uk M17_Hosts.txt) |
| `assets/ysf/*` | — | **YSF** (System Fusion) reflector directory |
| `assets/nxdn/nxdn_reflectors_builtin.json` | 167 | **NXDN** reflectors |
| `assets/p25/dvref_p25_reflectors.json` | 354 | **P25** reflectors (DVRef, CC-BY-4.0) |
| `assets/weather/nwr_stations.json` | 1,027 | NWR weather-radio station list from `api.weather.gov/radio` |
| `assets/weather/alert_types.json` | 111 | NWS alert type vocabulary (`api.weather.gov/alerts/types`) |
| `assets/weather/zip_centroids.txt.gz`, `place_centroids.txt.gz` | — | ZIP/place → lat-lon for alert geofencing |
| `assets/silero/silero_vad.onnx` | 644 KB | **Silero VAD** neural voice-activity detector (ONNX) |
| `assets/dxcc/cty.csv` | — | Offline DXCC/callsign→entity table |
| `assets/beacon/base.pack`, `base_index.json`, `world_110m.json` | — | Beacon map: pre-built index + world geometry for the beacon view |
| `assets/ptt/pttlist.json` | 75 BLE + 1 remote | Known **BLE PTT buttons** (service/characteristic UUIDs + `buttonMode` HID codes) |
| `assets/badges/*.svg` | 48 | Gamification badges (grids, countries, distance, M17, nets, contacts) |
| `assets/help/hamvoip_credentials_help.md` | — | **HamVoIP** parallel registration support (see below) |
| `assets/certs/cacert.pem` | — | Bundled CA store (custom trust for API/WS calls) |

Product positioning: a **multi-mode digital-voice and HF/ROIP client for phones** — D-STAR, M17, YSF,
NXDN, P25 reflectors, AllStar/IAX, HF links, beacons over a map, weather radio, WebRTC media, USB-serial
and BLE PTT hardware, rugged-phone key mapping, badges.

## Two findings worth reading in full

**1. HamVoIP parallel registration (`help/hamvoip_credentials_help.md`).** AllStar nodes hardened by
HamVoIP (K4FXC) reject IAX2 callers whose password is not in HamVoIP's database, answering "No authority
found". QSO One keeps a *second* registration loop against `register.hamvoip.org` with an optional
HamVoIP password, and uses that same password for outbound auth because stock AllStarLink nodes accept
it too. That is directly portable to OpenRadio's AllStar path and costs almost nothing.

**2. PTT key surface.** The app ships a ready-made compatibility table: BLE button UUIDs/HID codes for
75 devices, `queries` entries for Sonim/Kodiak/Kyocera/Honeywell/RugGear/Runbo/Zello PTT intents, and
24 SOS broadcast actions. OpenRadio's hardware button mapping is keyboard-event only today.

## Mapping to OpenRadio

OpenRadio today: DMR (BrandMeister/TGIF/FreeDMR) + AllStar ROIP + CJ-1 FM/DMR RF control + memories +
hotspot bridging + scanner. Column "Fit" is my read of how it lands in this codebase.

| QSO One capability | OpenRadio status | Where it would live | Fit / effort |
|---|---|---|---|
| D-STAR / M17 / YSF / NXDN / P25 reflector directories (static JSON + DVRef/pistar sources) | absent | new `radio/roip/` protocol workers + `data/` directory models; reuse the memory/provider UI pattern | **M17 first**: open spec, tiny frame format, fits the project's ethos. Reflector directory is a day; a real M17 voice client is a protocol project (codec2/opus payload, 3200 bps frames). D-STAR/YSF/NXDN/P25 are much bigger lifts |
| WebRTC media transport | absent (IAX2 + DMR UDP) | would replace/augment the ROIP media plane | architectural, not a feature — only worth it if WebRTC interop is the goal |
| Beacon mode (periodic position/voice beacon, map index, native codec tap) | absent | `radio/beacon/` + a map view; GPS already available via `updateHotspotFromDeviceLocation` | greenfield but self-contained; the native codec `.so` would need replacing with an existing Kotlin/NDK codec |
| NWR weather radio (station list, alert types, ZIP geofencing, playback service) | absent | `data/weather/` + Compose page + `AudioTrack` (no separate service needed) | **easiest high-value port**: pure HTTPS JSON + audio streaming, no radio hardware involved |
| Silero VAD | amplitude gate only (`HOTSPOT_AUDIO_GATE` in `MainViewModel`) | `radio/vad/` used at the hotspot TX gate | good fit — replaces a peak threshold with real speech detection; ONNX Runtime Android dependency (~15 MB) or a small hand-rolled energy+ZCR VAD first |
| BLE PTT buttons (75 devices) | keyboard/hardware-button mapping only | `MainActivity` key handling + new BLE HID reader | medium: needs a BLE GATT client and the button table; the table itself is copyable data |
| Rugged-phone PTT/SOS intents (Zello, Sonim, Kodiak, Kyocera, Honeywell, RugGear, Runbo, 24 SOS actions) | absent | `PttIntentReceiver`-equivalent + manifest `<queries>` | low effort, high compatibility payoff on the exact handhelds this project targets |
| Accessibility-service PTT capture (keycodes surfaced by other apps) | absent | new accessibility service | works, but Play policy-unfriendly; sideload-only feature |
| AllStar + HamVoIP parallel registration | AllStar IAX only | `AllStarIaxRoipController` | **small, high value** — one extra registration loop + a password field |
| Offline DXCC `cty.csv` (callsign → entity/continent) | online `CallsignLookupClient` only | `data/DxccTable.kt` loaded from assets | small, makes the caller card work offline |
| Full usb-serial driver set (CH340/CP210x/FTDI/PL2303/CDC-ACM) | CP210x-only via `ComjotNativeSerial` | swap in `usb-serial-for-android` for the *control* path (leave the voice port on `/dev/ttyS0`) | medium; directly serves the "more radios" roadmap |
| Foreground-service session model (`call`/`reg`, FGS timeout handling) | partial (hotspot jobs in the ViewModel) | `QsoConnectionService`-style service | useful hardening, not a user-facing feature |
| Badges / gamification, Play Billing | absent | — | deliberately skip: wrong product shape for OpenRadio |
| PairIP shell / R8 obfuscation | — | — | not applicable (OpenRadio is open source) |

## Suggested order, if this becomes a work plan

1. **HamVoIP registration** — hours, fixes real AllStar connection failures.
2. **Offline DXCC** — hours, no new permissions.
3. **NWR weather radio** — a day or two, uses no CJ-1 hardware so it can be tested on any phone.
4. **M17 reflector directory + RX monitor** — the interesting one; start with the directory and a
   monitor-only client.
5. **VAD at the hotspot gate** — improves existing hotspot bridging.
6. **Rugged PTT/SOS intent table + BLE PTT** — makes the CJ-1/rugged-handheld story better than stock.

## Next extraction step (to decode the actual logic)

The Dart AOT snapshot is missing from this file. To get it:

```bash
adb shell pm path com.qsoone.qso_one         # lists base.apk + split_config.<abi>.apk + split_config.<dpi>.apk
adb pull /data/app/.../split_config.arm64_v8a.apk
unzip -o split_config.arm64_v8a.apk 'lib/*'
```

Then either `strings lib/arm64-v8a/libapp.so` (fast, yields UI text, endpoint hostnames, channel
names) or a Dart-aware tool (`blutter`, `darter`) against `libapp.so` for class/function structure.
With that, the protocol implementations (M17/YSF/D-STAR framing, beacon codec, HF link protocol) become
decodable instead of inferred. Nothing in this document depends on that step — but every "how do they
frame it" question does.
