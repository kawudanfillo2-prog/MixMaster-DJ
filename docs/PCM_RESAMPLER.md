# PCM sample-rate conversion

The native Oboe mixer consumes interleaved stereo Float32 PCM at the device's
active output sample rate. Compressed media decoders may return 44.1 kHz,
48 kHz, or other supported sample rates, so decoded frames must be converted
before they are enqueued.

## StreamingStereoResampler

- Accepts interleaved stereo Float32 samples.
- Converts between supported sample rates from 8 kHz to 192 kHz.
- Preserves fractional source position between decoder chunks.
- Keeps stereo channels separate and clamps non-finite/out-of-range values.
- Performs allocation and interpolation on a decoder worker thread, never in
  the Oboe real-time callback.
- Flushes all output frames whose timestamps fall within the source duration;
  EOS edge extension keeps the duration-derived output frame count exact.

This is a streaming linear interpolation stage. It is not a high-quality
band-limited resampler and it is not pitch-preserving time-stretch. A production
release should compare a polyphase/band-limited implementation on music material
and measure aliasing before calling the converter studio-grade.

## Tests

The unit tests check same-rate identity, exact 44.1-to-48 kHz and 48-to-44.1 kHz
duration frame counts, chunk-boundary invariance, stereo separation, invalid
sample handling, and invalid input rates.

## Integration status

The converter is a tested worker-side building block. It is not yet connected to
compressed-media decode workers or the native PCM queues. Media3 remains the
audible deck path until the full decoder/queue path is integrated and tested.
