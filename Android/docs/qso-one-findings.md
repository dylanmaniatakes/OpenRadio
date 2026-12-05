# QSO One — decompile findings and OpenRadio mapping

Recorded 2026-12-05 from `QSO One.apk` as supplied by Dylan, then completed the same day by pulling the
ABI split off the installed app.

| | |
|---|---|
| Package | `com.qsoone.qso_one` |
| Version | 4.3.0 (versionCode 702), minSdk 24, targetSdk 36 |
| Base APK | 22,609,545 bytes, SHA-256 `5dbb95107aa53420560de833a20cf5bb9a1b19e096e928a47613ed23bcfd6734` |
| ABI split | `split_config.arm64_v8a.apk`, 35,775,753 bytes (pulled from the Pixel 10 Pro) |
| Runtime | Flutter (`io.flutter.embedding.android.FlutterActivity`), R8-obfuscated Java |
| Shell | `com.pairip.application.Application` (PairIP anti-tamper/licence wrapper) |
| Site | `qso1.net` (App Links `/net/`, `/beacon/r/`), deep links `qsoone://auth`, `connect`, `net`, `hf` |

Product: a **multi-mode digital-voice client for phones** — DMR, D-STAR, YSF, NXDN, P25, M17, AllStar,
EchoLink — plus a hosted voice-room product ("Beacon"), a shared HF listening network, directed-net
management with live transcription, and NWR weather radio.

## How the code was reached

The attached file was the **base APK only** (`requiredSplitTypes="base__abi,base__density"`): no `lib/`
directory, so all Dart logic lives in the ABI split. jadx on the base APK yields 3,576 `.java` files —
the Flutter engine, ~10 app classes and plugin shells, no business logic. Everything from "Native
libraries" onward is from the split:

```bash
adb shell pm path com.qsoone.qso_one      # base + split_config.arm64_v8a + en + xxhdpi
adb pull .../split_config.arm64_v8a.apk
unzip split_config.arm64_v8a.apk          # lib/arm64-v8a/*.so
strings -n 6 libapp.so > libapp.strings   # 88,591 literals
```

`libapp.so` is Dart AOT (28.7 MB, stripped): no class or method names survive, but the **string
literals do** — every persistence/DB key, log tag, endpoint and user-facing label. That inventories
features and confirms protocol families; it is not the framing code.

## What the base APK alone gave

| Evidence | Meaning |
|---|---|
| `com/cloudwebrtc/webrtc/**` | WebRTC audio transport (`flutter_webrtc`) |
| `com/hoho/android/usbserial/driver/{CdcAcm,Ch34x,Cp21xx,Ftdi,Prolific,GsmModem}` | `usb-serial-for-android` |
| `com/paramsen/noise`, `com/baseflow/geolocator`, `dexterous/flutterlocalnotifications` | noise suppression, location, scheduled notifications |
| `com/qsoone/beacon_voice/BeaconVoiceNative.java` | JNI for the Beacon voice codec: encode, decode, local tap, gain, stats |
| Manifest queries: `com.loudtalks` (Zello), Sonim/Kodiak/Kyocera/Honeywell/RugGear/Runbo PTT intents | rugged-phone PTT compatibility |
| `QsoPttAccessibilityService`, `PttIntentReceiver` | keycodes surfaced by other apps → PTT; 24 SOS broadcast actions |
| `QsoConnectionService`, `WeatherPlaybackService` | foreground sessions (`call`/`reg`), NWR playback service |
| `assets/` | reflector directories (D-STAR 906×2 + 97 + 28, M17 132/119, YSF, NXDN 167, P25 354), 1,027 NWR stations, 111 alert types, Silero VAD, 75 BLE PTT devices, 48 badges, `cty.csv` |

## Native libraries in the split

| Library | Size | What it proves |
|---|---|---|
| `libapp.so` | 28.7 MB | Dart AOT application |
| `libflutter.so` | 11.3 MB | Flutter engine |
| `libjingle_peerconnection_so.so` | 12.3 MB | **WebRTC** media (opus/RTP, ICE) |
| `libcodec2.so` | 352 KB | **Codec2** (M17 and low-bitrate voice) |
| `libqso_codec.so` | 581 KB | their codec wrapper; frames 49 / 72 / 88 / 883 bytes (`qc_enc_frame*`) |
| `libqso_beacon_voice.so` | 17.6 KB | Beacon-room voice path |
| `libonnxruntime.so` + `libsherpa-onnx-*` | 25.8 + 4.8 MB | **sherpa-onnx** on-device STT/TTS, gated by `silero_vad.onnx` |
| `libnoise.so` | 17 KB | noise suppression |
| `libsqlite3.so` | 1.7 MB | local DB (nets, recordings, log sync queue) |

## Endpoints

`qso1.net`, `relay.qso1.net` (media relay), `ids.qso1.net` (identity), `*.supabase.co` (account,
badges, net sync), `dvref.com`, `pistar.uk`, `xreflector.net`, `allstarlink.org`, `echolink.org`,
`radioid.net`, `brandmeister.network` API, `logbook.qrz.com`, `xmldata.qrz.com`, `hamqth.com`,
`callook.info`, `hamthings.it`, `rowetel.com` (Codec2 reference).

## Decoded feature surface

Counts are literal hits in `libapp.strings`.

**Digital voice.** DMR (1,674; BrandMeister/TGIF/FreeDMR/DMR+/VK-DMR/AMCOMM, hotspot ESSID + password,
selfcare, static TGs, and a **DMR Scanner** with per-talkgroup dwell), D-STAR (XLX/XRF/DCS/REF),
YSF/FCS, NXDN, P25, M17, AllStar over **IAX2** (iaxrpt-style config, call tokens, `ulaw/adpcm/gsm`),
**EchoLink** (direct + public-proxy mode, inbound calls, callsign auth), BrandMeister parrot test.
Per-network credential slots: `qso_one_asl_credentials`, `qso_one_dmrplus_credentials`,
`qso_one_vkdmr_credentials`, `qso_one_hamqth_credentials`, plus a **HamVoIP password**
(`conn_iaxrpt_credentials`, "with HamVOIP password").

**Beacon** (769 hits) — *not* an RF beacon: their hosted **voice rooms**, with friends, presence, rooms
by name, proximity discovery, supporter/badges monetisation, and its own voice codec. The base-APK
`beacon/base.pack` + `world_110m.json` are the room/map view, not a transmitter.

**Nets** — `net_control_callsign`, `net_sessions`, `beacon_net_checkin/checkout`, `net_reminder`,
`net_log_private`, `net_reminder_record_ledger_v1`: directed-net management (net control, check-in
list, scheduled reminders on exact alarms, private log) **with live transcription** — cloud
(`cohereTranscribe`) or on-device sherpa. The check-in list syncs; transcript and audio do not.

**HF Listen** (33 log-tag hits) — a community network of shared HF receivers: pick a band, the app
selects "the best" receiver, streams its audio, favourites per account, refuses to run while connected
to a station.

**Codec behaviour** — built-in codec by default; optional **AMBE-3000 over USB**, with an explicit
warning that AMBE latency is too high for live voice, so the built-in path is used anyway.
`voice_compressor` and `adaptive_stream` settings.

**Other** — NWR weather radio, DXCC table, DX alerts, QRZ Logbook upload with a sync queue, Bluetooth
PTT (`conn_external_ptt_bt_name`, `bt_ptt_diagnostic`, 75-device BLE table), rugged PTT/SOS intents,
accessibility PTT, badges, Play Billing, translations.

**No Morse/CW anywhere.** One incidental `wpM` string — no keyer, decoder or sidetone settings.
OpenRadio's new CW page is a differentiator, not a copy.

## Two findings worth reading in full

**1. HamVoIP parallel registration (`help/hamvoip_credentials_help.md`).** AllStar nodes hardened by
HamVoIP (K4FXC) reject IAX2 callers whose password is not in HamVoIP's database, answering "No authority
found". QSO One keeps a *second* registration loop against `register.hamvoip.org` with an optional
HamVoIP password and reuses it for outbound auth (stock AllStarLink nodes accept it too). Directly
portable to OpenRadio's AllStar path, and the split confirms the app is a real IAX2 client
(`iaxrpt`-style `type=user, context=iaxrpt, auth=md5`, call tokens, `ulaw/adpcm/gsm`).

**2. PTT key surface.** Ready-made compatibility table: BLE button UUIDs/HID codes for 75 devices,
`queries` entries for Sonim/Kodiak/Kyocera/Honeywell/RugGear/Runbo/Zello PTT intents, and 24 SOS
broadcast actions. OpenRadio's hardware button mapping is keyboard-event only today.

## Mapping to OpenRadio

OpenRadio today: DMR (BrandMeister/TGIF/FreeDMR) + AllStar ROIP + CJ-1 FM/DMR RF control + memories +
hotspot bridging + scanner + **CW keyer/decoder**. "Fit" is a read of this codebase, not of QSO One.

| QSO One capability | OpenRadio | Where it would live | Fit / effort |
|---|---|---|---|
| HamVoIP parallel registration for AllStar | absent (AllStar IAX only) | `AllStarIaxRoipController` | **small, high value** — additive registration loop + a password field |
| Offline DXCC (`cty.csv`), hamqth/QRZ/callook lookups | online `CallsignLookupClient` only | `data/DxccTable.kt` loaded from assets | small; caller card works offline |
| NWR weather radio (stations, alerts, playback) | absent | `data/weather/` + Compose page + `AudioTrack` (no service needed) | **easiest high-value port** — HTTPS JSON + audio, no CJ-1 needed |
| Nets: net control, check-ins, reminders, private log | absent | new `net/` module + local DB, `AlarmManager` | medium; fits the "dedicated smart radio" story |
| Live transcription of received audio (sherpa-onnx + Silero VAD) | absent, VAD unused | `radio/speech/` fed from the same PCM tap as the CW decoder | **sleeper feature**: the tap exists; ONNX Runtime Android ~15 MB |
| Silero VAD at the hotspot gate | amplitude gate only (`HOTSPOT_AUDIO_GATE`) | `radio/vad/` | small once ONNX is in; or a hand-rolled energy+ZCR VAD first |
| HF Listen (shared remote receivers) | absent | new `hf/` client + directory | large — needs a server and a receiver community |
| M17 / D-STAR / YSF / NXDN / P25 network clients | absent | `radio/roip/` protocol workers | M17 first (open spec, Codec2, 3200 bps frames); the others are protocol projects |
| EchoLink client (direct + proxy) | absent | `radio/roip/EchoLinkController` | medium; separate protocol, needs a proxy for inbound |
| DMR Scanner across talkgroups with dwell | partial (RF scanner only) | `DirectDmrRoipController` | small; a timer on the existing TG subscribe path |
| BLE PTT buttons (75 devices) | keyboard/hardware mapping only | `MainActivity` + BLE HID reader | medium; the table is copyable data |
| Rugged PTT/SOS intent table (24 SOS actions) | absent | `PttIntentReceiver`-equivalent + manifest `<queries>` | low effort, high compatibility payoff |
| Full usb-serial driver set (CH340/CP210x/FTDI/PL2303/CDC-ACM) | CP210x-only via `ComjotNativeSerial` | `usb-serial-for-android` on the *control* path (voice stays on `/dev/ttyS0`) | medium; serves the "more radios" roadmap |
| Built-in Codec2 voice path | AMBE 2450x1150 only (`cpp/imbe_vocoder`) | `cpp/` | only if M17 or a low-bitrate mode is added |
| AMBE-3000 over USB | n/a | — | skip: QSO One itself calls the latency unusable for live voice |
| Foreground-service session model (`call`/`reg`, FGS timeout) | partial (hotspot jobs in the ViewModel) | `QsoConnectionService`-style service | useful hardening, not user-facing |
| WebRTC transport, Beacon rooms, badges, Billing | absent | — | different product shape; don't chase it |
| Accessibility-service PTT capture | absent | new accessibility service | works, Play-policy unfriendly; sideload-only |
| CW / Morse | **shipped in OpenRadio**, absent in QSO One | — | — |

## Suggested order, if this becomes a work plan

1. **HamVoIP registration** — hours, fixes real AllStar connection failures.
2. **Offline DXCC** — hours, no new permissions.
3. **NWR weather radio** — a day or two, tests on any phone.
4. **DMR scanner dwell** — small, improves an existing screen.
5. **Live transcription** (sherpa-onnx + Silero VAD on the existing PCM tap) — most novel port.
6. **Nets** (control/check-ins/reminders) — bigger, but it is what makes the app useful during a net.
7. **M17 directory + monitor** — the interesting protocol project; start read-only.

## Notes for future work on this app

- `libapp.so` strings are the map; there are no symbol names. Anything about *framing* needs a
  Dart-aware tool (blutter/darter) against `libapp.so`, which yields structure more than readable logic.
- It is a hosted product: Beacon rooms, HF Listen and cloud transcription depend on their servers. Only
  the on-device parts (codecs, VAD, scanner, PTT) are portable as-is.
- PairIP (`com.pairip`) is an integrity shell; it does not affect static analysis here.
