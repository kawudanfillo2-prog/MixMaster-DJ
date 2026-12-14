package com.mixmasterdj

/**
 * Native Oboe shared-clock mixer foundation.
 *
 * PCM input is interleaved stereo Float32 in the device-independent [-1, 1]
 * range. Producers must enqueue from worker threads, never from the Oboe
 * callback. This engine is intentionally not wired to ExoPlayer yet: a
 * compressed-media decoder and pitch-preserving stretcher must feed it before
 * it can replace the current audible deck path.
 */
class NativeAudioEngine {
    companion object {
        init {
            System.loadLibrary("mixmaster_audio")
        }
    }

    external fun nativeStart(): Int
    external fun nativeStop()
    external fun nativeEnqueue(deck: Int, stereoPcm: FloatArray, frames: Int): Boolean
    external fun nativeSetMix(gainA: Float, gainB: Float, crossfade: Float)
    external fun nativeSampleRate(): Int

    fun enqueueDeckPcm(deck: Int, stereoPcm: FloatArray): Boolean {
        require(deck in 0..1) { "Deck must be 0 (A) or 1 (B)" }
        require(stereoPcm.size % 2 == 0) { "Stereo PCM must contain L/R sample pairs" }
        return nativeEnqueue(deck, stereoPcm, stereoPcm.size / 2)
    }
}
