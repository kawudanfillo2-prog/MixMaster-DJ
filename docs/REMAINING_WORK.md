# MixMaster DJ — Remaining Work and Release Gates

This is the live scope checklist. A foundation is not marked complete until it is connected to real playback and verified on Android devices.

## Verified foundations already in the repository

- [x] Android Kotlin + Jetpack Compose application foundation.
- [x] Two independent Media3 deck players and local audio/video-container selection (video currently supplies its audio track only).
- [x] Per-deck play/pause, seek, cue point and basic 4-second loop.
- [x] Equal-power crossfader and per-deck gain UI foundation.
- [x] PCM decode analysis, BPM estimate, 128-bin waveform preview and provisional beat-grid markers.
- [x] Bidirectional BEATLOCK decision logic: A can follow B and B can follow A; prototype tempo ratio, conditional phase/bar seek and bounded drift follower.
- [x] Oboe 1.11.0 native stereo output stream and JNI lifecycle.
- [x] Two bounded preallocated stereo Float32 SPSC PCM queues with atomic whole-block enqueue.
- [x] Allocation-free native callback mixer with equal-power crossfader, per-deck gain and three-band EQ DSP.
- [x] Per-deck play gating, queue-depth and callback-underrun diagnostics.
- [x] Host-side native regression tests for queue capacity/wraparound/concurrency, crossfader endpoints, neutral EQ, underrun silence and clipping.
- [x] Pure Kotlin decoder PCM format converter for mono/stereo PCM16 and Float32 to interleaved stereo Float32, with unit tests for channel mapping, clamping, offsets and invalid input.
- [x] Streaming stereo sample-rate conversion between supported rates, with rational source-frame timing, exact duration frame-count tests, chunk-boundary tests and EOS flushing. This is a tested building block, not yet wired to the native decoder queues.
- [x] Native PCM queue writer with bounded block splitting, queue-capacity back-pressure, retry on temporary rejection and cooperative cancellation; unit-tested with a fake queue sink.
- [x] Initial per-deck MediaExtractor/MediaCodec audio decoder worker feeding the decoded PCM pipeline and native queue, with pre-roll, pause/resume and worker cancellation.
- [x] Safe per-deck queue flush acknowledgement handled by the Oboe callback so a stopped decoder can replace one deck without clearing the other.
- [x] Dual-deck decoder lifecycle controller with independent Deck A/B ownership, safe stop/join-before-replace ordering, and tests for failed stops and isolation.
- [x] Decoded PCM pipeline composing PCM16/Float32 conversion and streaming sample-rate conversion into native stereo Float32 buffers, with worker-side unit tests.
- [x] Android CI is configured to compile/run native DSP regression tests and build the Oboe library plus debug APK. Check the Actions run for the current commit before treating it as passed.

## Remaining work — 12 major work packages

1. [ ] **Connect native audio to real decks:** wire the new MediaCodec decoder workers into Compose transport and make native Oboe the sole audible path for both decks; finish seek/cue/loop/EOS/replacement coordination and verify deck A/B simultaneously on devices. Media3 remains the current UI audible path until this integration is completed.
2. [ ] **Pitch-preserving time-stretch:** integrate a suitable processor (for example SoundTouch after license review) so tempo changes do not change singer/instrument pitch; add transient and sound-quality tests.
3. [ ] **Production BEATLOCK integration:** move tempo and phase correction into the shared audio-frame clock; stable phase/bar/downbeat lock, leader changes, rate limits, no audible speed pumping and bidirectional tests.
4. [ ] **Professional beat analysis:** strengthen onset/spectral-flux analysis, harmonic tempo disambiguation and confidence scoring; validate on real Hausa/Afrobeat, sparse intros, syncopation and live tracks.
5. [ ] **Editable beat grid:** manual beat/downbeat adjustment, re-analysis, saved grid metadata and correction UI.
6. [ ] **Full waveform and transport display:** long-track waveform navigation, zoom/overview, beat markers, accurate playhead and cue markers.
7. [ ] **Jog wheels and scratching:** touch/drag platter, pitch bend, nudge and actual scratch audio behavior with responsive gestures.
8. [ ] **Pitch controls:** pitch fader, fine nudge and safe pitch range connected to native time-stretch.
9. [ ] **Complete mixer and monitoring:** verify per-deck gain/EQ in the audible native path; add filters, channel meters, clipping protection and headphone cue monitoring.
10. [ ] **Performance tools:** hot cues, loop lengths/roll, quantize, slip mode and sampler pads.
11. [ ] **Effects and recording:** usable FX chain, sample/record controls, mix capture, WAV/MP3 export and storage permissions.
12. [ ] **Video mixing and library:** actual video rendering/mixing, playlists, library search/sort, metadata/artwork and persistent track analysis.

## Release verification gates

- [ ] Unit tests for sync decisions, beat-grid math, decoder edge cases, time-stretch and mixer DSP.
- [ ] Android CI builds debug and release variants on the latest commit.
- [ ] Real-device tests on more than one Android chipset and audio route.
- [ ] Long-duration dual-deck playback with no audible dropouts or runaway drift.
- [ ] Listening tests on labeled real-world Hausa/Afrobeat tracks and other challenging material.
- [ ] Verify every visible control is functional; hide or disable controls not yet implemented.
- [ ] Review third-party licenses/notices before release.
- [ ] Produce and install a signed release APK/AAB and complete final acceptance testing.

## Important status note

The app remains a prototype, not a finished professional DJ application. The native Oboe mixer and DSP foundations exist, but they are not yet the audible playback path for Deck A and Deck B. Media3 playback-speed changes alter pitch and are not a substitute for DJ time-stretch. The BEATLOCK decision/controller is preliminary until it is connected to native sample-clock timing and validated by listening/device tests.
