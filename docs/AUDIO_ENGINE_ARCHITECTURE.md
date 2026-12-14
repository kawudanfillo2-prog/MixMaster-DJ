# Audio Engine Architecture Decision Record

Date: 2026-12-14
Status: Accepted for the next implementation phase

## Decision

Move the final two-deck audio path away from two independent high-level players and toward one native low-latency mixer:

- **Oboe 1.11.0** provides the Android-native output stream. Request low-latency performance mode, try exclusive sharing where available, use a data callback, and adapt to the device's actual sample rate.
- **One shared output clock** mixes Deck A and Deck B into a single stereo PCM stream.
- **Per-deck decode workers** decode compressed media outside the audio callback and feed preallocated/bounded PCM queues.
- **Per-deck time-stretch processors** alter tempo independently from pitch. SoundTouch 2.2 is the first candidate, subject to its LGPL-2.1 obligations and distribution review.
- **BEATLOCK** remains the master/follower sync coordinator. It calculates target tempo and beat/bar phase; the native audio layer applies those targets without blocking or seeking repeatedly during normal drift correction.
- EQ, gain and the equal-power crossfader are applied in the mixer before the single Oboe output. The current three-band EQ uses bounded one-pole crossover bands; it is a functional foundation, not a studio-grade steep-slope crossover.

## Why this choice

Google's official Oboe samples now include **OboeDJ**, described by its maintainers as a high-performance, low-latency DJ sample with two independent playback decks and real-time scratching. That makes it a strong Android-native reference for the audio-output and deck-management layer.

The OboeDJ sample README describes its sample player's variable-speed linear interpolation. That is useful for a demonstration and scratching, but simple resampling changes pitch as speed changes. MixMaster needs a separate pitch-preserving time-stretch stage for normal beat matching, so its sync path will not simply copy a linear-rate player.

The BEATLOCK product behavior follows the established distinction documented by Serato:
- **Tempo Sync** matches the tempo but does not guarantee bar/beat phase.
- **Beat Sync** uses beat grids to align tempo, beats and bar position.

Mixxx's published EngineSync architecture is another useful open design reference: a central coordinator chooses a leader and propagates BPM/beat distance to follower decks. MixMaster's coordinator is independently implemented in Kotlin.

## Audio callback safety requirements

The Oboe callback is a real-time path. It must not:
- Allocate/free memory.
- Read files, decode compressed media or perform network I/O.
- Wait on mutexes, sleep or block on another thread.
- Run full BPM/beat-grid analysis.
- Perform unpredictable, heavy processing.

All buffers and processing state should be prepared before audio starts. Deck decoders and beat analysis run on worker threads. The callback performs only bounded PCM reads, time-stretch processing that has been benchmarked for the device, gain/EQ and mixing. Underflow/overrun counters must be visible to diagnostics.

## Current implementation progress

- [x] Added Oboe 1.11.0 Prefab dependency and CMake native build wiring.
- [x] Added a native Oboe low-latency stereo output stream.
- [x] Added two bounded preallocated stereo PCM queues and callback-side equal-power gain/crossfade mixing.
- [x] Added a Kotlin JNI facade for stream lifecycle, PCM enqueue, mixer controls and actual output sample-rate reporting.
- [x] Added per-deck three-band low/mid/high EQ in the native mixer, with bounded +/-12 dB Kotlin controls and callback-owned filter state.
- [ ] Connect compressed-media decoders and pitch-preserving time-stretch to the PCM queues.
- [ ] Route the audible Deck A/Deck B playback path through this native mixer. Until then, Media3 remains the audible playback implementation.

## Implementation phases

1. **Native output proof:** add Oboe through its official Maven prefab package and build a minimal JNI output stream. Verify stream open/reopen, route changes, sample rate, callback continuity and Android CI.
2. **Shared-clock two-deck mixer:** create preallocated per-deck PCM queues and deterministic gain/crossfade. Add synthetic PCM tests for channel mapping, clipping headroom, crossfade endpoints and both decks playing simultaneously.
3. **Pitch-preserving tempo:** integrate a time-stretch processor and test 0.5x–2.0x range for pitch stability, latency and transient smearing.
4. **BEATLOCK integration:** apply target rate and phase at controlled audio-frame positions, replacing the current Media3 500 ms playhead controller.
5. **Media decode:** stream MP3/AAC/FLAC/WAV decode into the queues without loading entire songs into RAM.
6. **Device verification:** measure output latency and underruns on multiple Android chipsets; listen with headphones and speakers through long mixes.

## Current limitations

The current app is still on Media3 ExoPlayer for audible playback. The Kotlin BEATLOCK decision logic, PCM analysis and bounded phase controller are prototypes. Media3 speed changes alter pitch; no native Oboe mixer or pitch-preserving stretcher is yet connected to the decks. Passing JVM unit tests and producing a debug APK does not prove glitch-free audio or production beat accuracy on real music.

## Reference sources

- Oboe Android low-latency guide: https://developer.android.com/games/sdk/oboe/low-latency-audio
- OboeDJ sample overview: https://github.com/google/oboe/tree/main/samples/OboeDJ
- OboeDJ native engine reference: https://github.com/google/oboe/tree/main/samples/OboeDJ/src/main/cpp
- Oboe releases: https://github.com/google/oboe/releases
- SoundTouch: https://github.com/Tencent-RTC/soundtouch
- SoundTouch Android binding and LGPL note: https://github.com/hipxel/soundtouch-android
- Serato Sync: https://support.serato.com/hc/en-us/articles/18087141499151-Sync
- Serato Beat Sync: https://support.serato.com/hc/en-us/articles/227627128-Beat-Sync
- Serato Tempo Sync: https://support.serato.com/hc/en-us/articles/227627168-Tempo-Sync
- Mixxx EngineSync guide: https://github.com/mixxxdj/mixxx/wiki/Developer-Guide-SyncLock
