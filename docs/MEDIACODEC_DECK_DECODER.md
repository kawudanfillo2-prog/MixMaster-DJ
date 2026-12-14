# MediaCodec deck decoder

`MediaCodecDeckDecoder` is the per-deck compressed-media decode worker.

- Finds the first audio track in an audio file or video container.
- Uses MediaExtractor and MediaCodec outside the Oboe callback.
- Converts decoder PCM16/Float32 to interleaved stereo Float32.
- Resamples to the active native Oboe output rate.
- Sends bounded PCM blocks to one deck's SPSC queue with back-pressure.
- Starts playback after a pre-roll buffer is available.
- Supports pause/resume and bounded stop/join.
- Flushes only the selected deck after its prior producer has stopped, using a
  callback-owned discard acknowledgement so the other deck is not flushed.

The worker is an initial native-deck playback path. It is not yet connected to
Compose's existing Play/Pause/Seek/Cue/Loop controls. Pause/resume is supported
by the worker, but exact seek, cue/loop repositioning, and track replacement
still need transport-to-decoder coordination. Device-level tests are required
to measure actual audio, underruns, route changes and long-play stability.
