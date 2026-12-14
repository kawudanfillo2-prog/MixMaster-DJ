# Decoded PCM pipeline

`DecodedPcmPipeline` composes two worker-side stages:

1. `PcmConverter` reads decoder PCM16 or Float32, mono or stereo, and produces
   owned interleaved stereo Float32 samples.
2. `StreamingStereoResampler` converts those samples to the active Oboe output
   sample rate, preserving source-frame timing across decoder chunks.

The pipeline is one instance per deck/decoder worker. It does not retain or
modify MediaCodec's reusable ByteBuffer, and it must never run in the Oboe
real-time callback. `finish()` flushes the final output frames at decoder EOS.

The pipeline is tested with mono PCM16 upsampling, stereo channel preservation,
Float32 offsets, EOS behavior and unsupported multichannel input.

It is a tested decode-to-PCM building block. A MediaCodec/MediaExtractor worker
and the actual route into the native queue still need to be connected.
