# MixMaster DJ — Remaining Work and Release Gates

This checklist preserves the agreed product scope. A UI control is not considered complete until its action is connected to real audio processing and verified on a device.

## Implemented prototype foundations

- [x] Android Kotlin + Jetpack Compose app foundation.
- [x] Two independent Media3 deck players.
- [x] Local audio/video-container picker (video is used as an audio source; no video mixing/rendering yet).
- [x] Per-deck play/pause, seek, cue point and basic 4-second loop.
- [x] Equal-power crossfader.
- [x] PCM decode analysis, BPM estimate, 128-bin waveform preview and provisional beat-grid markers.
- [x] Independent bidirectional SYNC actions: A follows B; B follows A.
- [x] Prototype tempo ratio, conditional phase/bar alignment and bounded drift follower.
- [x] Synthetic BPM/drift regression tests and successful Android CI/debug APK artifact on the latest checked commit.

## Remaining work — 12 major work packages

1. [ ] **Native shared-clock audio engine:** Oboe/AAudio output, one stereo mixer clock, preallocated PCM queues, underrun diagnostics and device route handling.
2. [ ] **Pitch-preserving time-stretch:** tempo changes without changing singer/instrument pitch; transient and sound-quality tests.
3. [ ] **Production BEATLOCK integration:** move sync correction into audio-frame timing, stable phase lock, bar/downbeat handling, leader changes, rate limits and no audible speed pumping.
4. [ ] **Professional beat analysis:** stronger onset/spectral-flux analysis, harmonic tempo disambiguation, confidence scoring and BPM range validation on real Hausa/Afrobeat tracks.
5. [ ] **Editable beat grid:** manual beat/downbeat adjustment, re-analysis, saved grid metadata and grid correction UI.
6. [ ] **Full waveform and transport display:** long-track waveform navigation, zoom/overview, beat markers, accurate playhead and cue markers.
7. [ ] **Jog wheels and scratching:** touch/drag platter, pitch bend, nudge, scratch audio behavior and responsive gesture handling.
8. [ ] **Pitch controls:** pitch fader, fine nudge and safe range behavior connected to the native time-stretch path.
9. [ ] **Mixer and EQ:** per-deck gain, 3-band EQ, filters, channel meters, clipping protection and headphone cue monitoring.
10. [ ] **Performance tools:** hot cues, loop lengths/roll, quantize, slip mode and sampler pads.
11. [ ] **Effects and recording:** usable FX chain, sample/record controls, mix capture, WAV/MP3 export and storage permissions.
12. [ ] **Video mixing and library:** actual video rendering/mixing, playlists, library search/sort, metadata/artwork and persistent track analysis.

## Release verification gates

- [ ] Unit tests for sync decisions, beat-grid math, decoder edge cases and mixer DSP.
- [ ] Android CI builds debug and release variants.
- [ ] Real-device tests on more than one Android chipset and audio route.
- [ ] Long-duration dual-deck playback with no audible dropouts or runaway drift.
- [ ] Listening tests on labeled real-world tracks, including Hausa/Afrobeat, syncopated percussion, sparse intros, live recordings and tempo changes.
- [ ] Verify all controls on the UI are functional; hide or disable anything not yet implemented.
- [ ] Review third-party licenses/notices before release.
- [ ] Produce and install a signed release APK/AAB and complete a final acceptance test.

## Important status note

The current app is still a functional prototype, not a finished professional DJ application. Media3 playback-speed changes alter pitch; they are not a replacement for pitch-preserving DJ time-stretch. The current beat grid and phase controller are preliminary and need real-track listening/device validation. The latest checked GitHub Actions run for commit `bff2e852a0473ebf8b1ee477f4aec5bc1855f1c0` passed both Android build and Android CI and produced a debug APK artifact; this does not prove production audio quality.
