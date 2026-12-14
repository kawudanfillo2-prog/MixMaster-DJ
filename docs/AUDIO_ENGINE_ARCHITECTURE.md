# Audio Engine Architecture Decision Record

Date: 2026-12-14
Status: Accepted for implementation

## Decision

Move the final two-deck audio path away from two independent high-level players and toward one native low-latency mixer:

- **Oboe 1.11.0** provides the Android-native output stream.
- **One shared output clock** mixes Deck A and Deck B into a single stereo PCM stream.
- **Per-deck decode workers** decode compressed media outside the audio callback and feed bounded PCM queues.
- **Per-deck pitch-preserving time-stretch processors** alter tempo independently from musical pitch.
- **BEATLOCK** remains the master/follower sync coordinator and applies tempo and beat/bar phase targets.
- EQ, gain and the equal-power crossfader are applied before the single Oboe output.

## Current verified implementation

- [x] Oboe 1.11.0 Prefab dependency and CMake native build wiring.
- [x] Native Oboe low-latency stereo output stream and JNI lifecycle.
- [x] Two bounded preallocated stereo Float32 PCM queues.
- [x] Atomic whole-block enqueue: a full queue rejects the entire block rather than accepting a truncated block.
- [x] Allocation-free callback mixer with equal-power crossfader and per-deck gain.
- [x] Per-deck three-band EQ with bounded controls and callback-owned filter state.
- [x] Queue-depth and callback-underflow diagnostics exposed through JNI.
- [x] Per-deck play gating: paused decks retain queued PCM and do not accumulate false underrun counts.
- [x] Host-side native regression tests for queue capacity, wraparound, SPSC ordering under concurrency, crossfader endpoints, neutral EQ, underflow silence and clipping.
- [x] Android CI compiles and runs the host native DSP regression tests.
- [x] Android CI builds the Oboe native library and debug APK.

## Not yet complete

- [x] Initial per-deck MediaExtractor/MediaCodec decode worker feeds PCM converter, sample-rate conversion and bounded native queue writer.
- [x] Per-deck queue flush request/ack protocol lets the audio callback discard old queued frames after its producer has stopped.
- [x] Oboe stream start/stop control calls are serialized so two deck workers cannot race while opening the single shared output stream.
- [ ] Wire decoder workers to Compose transport and verify simultaneous audible Deck A/Deck B playback through Oboe.
- [ ] Connect pitch-preserving time-stretch to the PCM queues.
- [ ] Route all audible Deck A and Deck B playback through this native mixer. Media3 remains the audible playback implementation until the Compose transport is wired to the decoder workers.
- [ ] Add stream restart/recovery and verify audio route changes on physical devices.
- [ ] Integrate sample-clock-aware BEATLOCK phase and drift correction with the native playback path.
- [ ] Measure output latency, underruns and long-play stability on different Android chipsets.

## Real-time callback rules

The Oboe callback must not allocate/free memory, lock, sleep, read files, decode compressed media, perform network I/O, or run BPM analysis. Work outside the callback must use one producer per deck or add explicit serialization. The queue clear operation is only valid after the stream is stopped and the producer is quiescent.

## References

- Oboe low-latency audio: https://developer.android.com/games/sdk/oboe/low-latency-audio
- OboeDJ sample: https://github.com/google/oboe/tree/main/samples/OboeDJ
- SoundTouch: https://github.com/Tencent-RTC/soundtouch
- SoundTouch Android binding and LGPL note: https://github.com/hipxel/soundtouch-android
- Serato Beat Sync: https://support.serato.com/hc/en-us/articles/227627128-Beat-Sync
- Mixxx EngineSync design: https://github.com/mixxxdj/mixxx/wiki/Developer-Guide-SyncLock
