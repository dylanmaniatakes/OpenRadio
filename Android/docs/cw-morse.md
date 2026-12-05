# CW / Morse (MCW) in OpenRadio

Native Morse encoder and decoder for the CJ-1, plus a decode path for network audio.

## What it is, honestly

The module has **two channel types only**: `0x22` DMR and `0x23` analog FM. There is no CW/SSB mode and
no BFO, so a keyed *carrier* cannot be demodulated — through an FM discriminator it arrives as clicks.
What this feature does is therefore **MCW**: a keyed 400–1000 Hz tone on the FM channel, which is
exactly what repeater IDs, beacons and MCW QSOs are.

Practical consequences:

- **No HF, no 6 m.** Tuning is guarded to 136–174 and 400–480 MHz. This is not a CW receiver for the
  classic bands and never will be on this hardware.
- **No narrow filter.** 12.5/25 kHz FM front end, no 500 Hz CW filter: a strong neighbour captures the
  receiver, and sensitivity for a ~100 Hz-wide signal is roughly 20 dB worse than a real CW rig.
- Works best on **ROIP-borne or locally keyed MCW**, where the audio is clean by construction.

## Architecture

Three files under `Android/app/src/main/java/com/roip/mobile/radio/cw/`:

| File | Role |
|---|---|
| `MorseCodec.kt` | char↔Morse table, prosign tokens (`<AR> <SK> <BT> <KN> <KA> <AS> <VE>`), timing, PCM rendering at 8 kHz |
| `CwDecoder.kt` | streaming tone detector + keying segmenter + WPM tracker |
| `CwController.kt` | keys a message out of the radio (PTT + paced PCM into the voice serial) |
| `CwState.kt` | `CwSettings`, `CwUiState`, `CwTransmitResult` |

Wiring, all on top of existing hooks — no new serial commands:

- **TX**: `ComjotRadioController.startHotspotTransmitAudio()` (raises PTT with cmd `0x26` and the
  hardware PTT GPIO, then opens external PCM transmit) → `enqueueHotspotTransmitPcm(ShortArray)` per
  frame → `stopHotspotTransmitAudio()`. External PCM bypasses the mic conditioner, so amplitude and
  waveform are ours.
- **RX**: `startHotspotReceiveAudio(onPcm = { decoder.feed(it) }, playLocalMonitor = true)`. The callback
  fires on the bridge's receive thread with 160-sample frames, which is fine — decoding one 20 ms
  window costs 34 tone correlations.
- **ROIP audio is not wired yet.** `AllStarIaxRoipController.setNetworkAudioSink` is the hook, but
  hotspot mode already owns that sink, so tapping network audio needs a fan-out there first. Until
  then the decoder listens to the RF audio path only.
- **Stop RX only**: `ComjotRadioController.stopHotspotReceiveAudio()` → `ComjotAudioBridge.stopReceiveAudio()`
  (new, so the CW page can stop listening without killing a transmit session).

## Encoder details

- Element timing: `unit = 1200 / WPM` ms, 1:3:7 dot/dash/character-space ratios, optional Farnsworth
  spacing (`settings.farnsworthWpm` stretches only character and word gaps).
- Every element gets a **5 ms raised-cosine ramp**; hard-keying a sine on FM clicks and splatters.
- Peak amplitude 4200 (under the TX soft-limit threshold of 5200; the external path bypasses it anyway).
- The whole message is rendered up front, then streamed in **one 80-sample frame every 10 ms** with a
  4-frame prefill. This matters: `ComjotAudioBridge.offerTransmitFrame` drops the *oldest* frame on
  overflow, so over-feeding chops elements and under-feeding inserts silence. Pacing mirrors the
  bridge's own writer loop, with `delay()` for coarse waits and a yield-spin for the last 3 ms.
- Lead-in 250 ms, tail 200 ms, plus a 60 ms hold before unkeying so the last element clears the
  modulator.
- Requires the current profile to be **FM** — in DMR mode the voice serial carries vocoder frames, not
  PCM, so keying there produces noise. The UI blocks it with that explanation.

## Decoder details

1. **Tone detection.** 160-sample (20 ms) window, 40-sample (5 ms) hop, correlated against a 34-bin
   tone bank (350–1200 Hz in 25 Hz steps). `2·√(I²+Q²)/N` is the amplitude estimate. No temporal
   smoothing: the window already averages, and smoothing lengthens marks and shortens gaps
   *asymmetrically*, which corrupts the dot/dash ratio.
2. **Keying state.** Hysteresis against both the adaptive noise floor (on ≈ 3×, off ≈ 1.6×) and the
   tracked peak level (on ≈ 0.55×, off ≈ 0.45×). The peak-relative part is what matters: it puts the
   transition where the window straddles the edge.
3. **Edge placement.** At a transition, `envelope / peak` is the fraction of the window still filled
   with tone. Rising edge ⇒ the tone sits at the end of the window, so the edge is that fraction back;
   falling edge ⇒ the tone sits at the start, so it is `1 − fraction` back. Both cases land on the
   real edge to a few ms; using one formula for both is what makes marks and gaps drift long.
4. **Speed estimate.** A mark and the gap after it are either (3 units, 1 unit) — dash + element gap —
   or (1 unit, 3+ units) — dot + character/word gap. A wide ratio identifies the 1-unit run within the
   first two runs; the sliding-window minimum (8 runs) then keeps it honest, and the estimate can
   never exceed the shortest run observed × 1.15 (a long trailing gap paired with a dash otherwise
   inflates the unit and turns every dash into a dot).
5. **Deferred segmentation.** Runs accumulate until the speed estimate is settled (a ratio hit or
   three runs); a boundary is only acted on once it is. This is what makes a 5 WPM first character
   decode correctly — decided against the 20 WPM default, `P` would come out as `T`.
6. **Boundaries.** Spaces are binned in units: `≥1.8` ends a character, `≥5` also emits a word space.
   Marks classify at flush time (`> 2×unit` = dash), so a char's own marks benefit from the estimate
   refined by its later elements. WPM = `1200 / unit`.
7. **Trailing character.** Nothing follows the last element, so an idle run of 8 units (3 s while the
   speed is still unknown) closes the pending character. The threshold must sit above the 7-unit word
   gap or it cuts real gaps in half and loses spaces.
8. Output: characters via callback, plus a `CwDecoderStatus` snapshot (keyed, tone Hz, WPM, level,
   24-bin spectrum) for the UI, and an optional `onRun` diagnostics hook.

Known limitation: Farnsworth-encoded *receive* audio with very long character gaps can read as word
gaps, because the segmentation compares everything to the element unit. Sending Farnsworth is fine;
decoding it robustly would need a second gap estimator.

## UI

New **CW** top button on the main screen (`OperatorHeader`) opens a full page (`ui/CwPanel.kt`, wired in
`ui/RoipApp.kt` beside Settings and Memories):

- keyer: message field, WPM stepper (5–40), tone stepper (400–1000 Hz), Farnsworth switch, carrier-hold
  estimate, unsupported-character warning, SEND / STOP with progress
- decoder: LISTEN / STOP LISTENING, CLEAR, WPM / tone / keyed / level readouts, 24-bar spectrum,
  scrolling decoded text

State lives in its own `cwState` flow on the ViewModel rather than inside `AppUiState`, so the CW page
does not touch the giant state class or its `copy()` sites.

## Tests

`Android/app/src/test/java/com/roip/mobile/radio/cw/MorseCodecTest.kt` (plain JVM JUnit, no device):

- table and reverse-table sanity, PARIS = 50 units at 20 WPM
- **round trip**: encoder → decoder must return the exact message at 5/13/20/25/35 WPM for several
  messages, at 450/600/700/800/950 Hz
- round trip survives added noise
- decoder WPM accuracy within ±6 WPM
- prosigns, unsupported characters, Farnsworth spacing, tone sanity (peak + zero mean)

Run: `cd Android && ./gradlew :app:testDebugUnitTest`

## Bench checklist (needs a real CJ-1)

1. FM profile programmed to a simplex frequency (e.g. 446.000) or a repeater's input.
2. CW page → SEND with a short message; confirm PTT engages, audio is a clean tone with no clicks, and
   the module unkeys at the end (watch `0x36` events).
3. Loop the app back on a second receiver (or a second radio on the same channel) and check the decoder
   recovers the text; note WPM and tone reported.
4. Scanner mode on a live repeater: confirm a repeater CW ID decodes (MCW), and that a raw keyed
   carrier does not.
5. Repeat at low TX power into a dummy load with a second receiver to check element weighting by ear.
