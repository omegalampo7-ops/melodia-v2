package com.melodia.net

/** Thin bridge to libchromaprint's C API. No fpcalc, no printf capture: PCM in, fingerprint out. */
object NativeChromaprint {
  init {
    System.loadLibrary("melodiafp")
  }

  /** Interleaved 16-bit PCM. Returns the compressed fingerprint, or null when Chromaprint refuses. */
  external fun fingerprintPcm(pcm: ShortArray, sampleRate: Int, channels: Int): String?

  external fun version(): String
}
