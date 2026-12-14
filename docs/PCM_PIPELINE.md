# Native PCM producer pipeline

The Oboe ring is single-producer/single-consumer per deck. Exactly one decoder
worker may write to a deck at a time; the real-time Oboe callback is the sole
consumer.

## NativePcmQueueWriter

- Accepts interleaved stereo Float32 PCM from a decoder worker.
- Splits large decoded buffers into bounded blocks.
- Checks free queue capacity before each enqueue.
- Retries temporary full-ring rejections rather than dropping audio.
- Supports cooperative cancellation and thread interruption.
- Never sleeps, allocates, decodes, or waits inside the Oboe callback.

## Integration status

The writer and its queue boundary are implemented and unit-tested with a fake
consumer. NativeAudioEngine now implements the same sink interface. The
compressed-media decoder workers are not connected yet, and the writer must
only be run from one worker per deck. Media3 remains the audible playback path
until the complete decode -> PCM converter -> resampler -> queue -> Oboe route
is wired and tested.
