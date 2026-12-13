# Community issue triage

Incoming reports, what they actually mean in this codebase, and where the fix lands. GitHub issue
numbers are kept so the reply thread can be answered from here.

Status: open → investigating → fixed (verified on hardware) → answered.

## #1 — "Crashes after a few minutes of running, goes completely deaf"

Reporter: boy77777777777-cyber, 2026-08-20. No logcat, no device detail.

**Reading of the symptom.** "Goes deaf" is the audio path, not an Android crash: the app keeps
drawing while RX audio stops. The RX side of `ComjotAudioBridge` runs on a bare `Thread`
(`runReceiveLoop`) and its error path does `receiveRunning.set(false)` and returns — the thread dies
silently and nothing ever restarts it. Any serial hiccup (module reset, PTT transition, USB/audio
focus change) therefore leaves a UI that looks alive and a radio that hears nothing. A `Thread.sleep`
in a hot loop plus per-frame `viewModelScope.launch` in the hotspot bridge also makes the SoC more
likely to hit that hiccup on a low-end device.

**Investigate.** Which failure comes first on a long run: RX thread exit, AudioTrack starvation, or
the module dropping to a non-tuned state after a PTT cycle. Reproduce with
`adb logcat -s ComjotAudio:V ComjotRadio:V` while the radio idles for 10+ minutes and while keying
repeatedly.

**Fix direction.** Supervise the RX loop (reopen + resume with backoff instead of dying), expose a
stall counter, add a watchdog in the ViewModel that restarts the bridge when bytes stop arriving, and
drop the per-frame coroutine launches in favour of one bounded queue + worker.

## #2 — "Mapable button option doesn't map features to the correct button"

**Reading of the symptom.** Two separate defects in `MainActivity`:

1. The CJ-1's key events reach the app by *two* routes — `dispatchKeyEvent` and vendor broadcasts
   (`android.intent.action.PTT.down/.up`, `com.android.ptt.key.*`, `com.interphone.ptt.*`,
   `ACTION_VIDEO_DOWN/UP`). The dispatch route honours user mappings; the broadcast route calls
   `handleHardwarePtt()` directly, so a PTT key mapped to another action still just keys PTT, and a
   mapped VIDEO key is ignored.
2. `hardwareButtonInput()` assumes generic Android codes (`CAMERA`, `F1`–`F4`, `STEM_PRIMARY`,
   `L1/R1`, `HEADSETHOOK`, 130). The CJ-1's own keylayout decides what those physical keys send, so
   labels in the picker can be wrong for the actual hardware.

**Investigate.** Dump the device's keylayouts and watch real events:
`adb shell ls /system/usr/keylayout /vendor/usr/keylayout`, `adb shell getevent -l` (the vendor
input device), `adb shell dumpsys input | grep -A20 -i key`.

**Fix direction.** Route broadcast button events through the same mapping layer as key events, add a
"last key seen" diagnostic in the mapper so a button can be identified by pressing it, and correct
the picker labels/keycodes from the actual keylayout dump.

## #3 — "I can't find a way to adjust the squelch"

Squelch exists in the protocol (`ComjotPacket.setAnalogGroup` payload byte 10, 0–9) and in the memory
editor (`ComjotField.SQUELCH`), but there is no control on the operating screen — so it is effectively
unreachable unless the user re-saves a memory. Reported as "can't find it" rather than "it is
missing", which matches.

**Fix direction.** Live squelch control on the FM/scanner operating panel that writes the current
profile back to the module, plus the value shown in the channel status readout.

## Also queued (performance / QoL, not reported)

- Programming a channel took ~6 s of pure sleep on top of ~10 s of blocking sysfs writes. Replaced
  fixed sleeps with response-driven waits (early exit when the module answers, same ceiling) and a
  warm path that skips the RF power cycle for repeat programs in the same mode. Measured on the
  handset: **cold 12.8 s, warm 0.37–0.43 s** (previously every program paid the cold cost).
- The CJ-1 module never talks unprompted, so "wait for a frame" alone is useless on a cold start —
  the fast path probes with the version packet and stops as soon as a `0x34` frame comes back
  (observed: answered after 6 probes, ~1.5 s, where the old code slept a flat 5 s either way).
- Writing `/sys/bus/platform/drivers/dmr_gpio/auctusctl` and `dmr_pwr` **blocks for ~1.5 s per write**
  on this hardware. That, not UART throughput, is what remains in the cold path; the warm path must
  not touch those nodes at all.
- Measured on the handset: a physical key reports `KEYCODE_F9 (code 139, scan 67)` and is unmapped, so
  at least one radio key currently does nothing. The mapper's new "Last input:" line is how the rest
  get identified — press each key once and record the result here.
