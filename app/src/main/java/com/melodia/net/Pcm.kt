package com.melodia.net

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Decodes an audio file to interleaved 16-bit PCM with the platform codecs. Nothing leaves the device. */
object Pcm {

  data class Audio(val samples: ShortArray, val sampleRate: Int, val channels: Int) {
    val seconds: Int get() = if (sampleRate > 0 && channels > 0) samples.size / channels / sampleRate else 0
  }

  fun decode(file: File, maxSeconds: Int = 120): Audio? = runCatching {
    val ex = MediaExtractor()
    ex.setDataSource(file.absolutePath)
    var track = -1
    var format: MediaFormat? = null
    for (i in 0 until ex.trackCount) {
      val f = ex.getTrackFormat(i)
      val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
      if (mime.startsWith("audio/")) { track = i; format = f; break }
    }
    if (track < 0 || format == null) return null
    ex.selectTrack(track)
    val mime = format.getString(MediaFormat.KEY_MIME)!!
    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    val codec = MediaCodec.createDecoderByType(mime)
    codec.configure(format, null, null, 0)
    codec.start()

    val out = ArrayList<Short>(rate * channels * 30)
    val info = MediaCodec.BufferInfo()
    val limit = maxSeconds.toLong() * 1_000_000L
    var sawInputEnd = false
    var done = false
    while (!done) {
      if (!sawInputEnd) {
        val inIdx = codec.dequeueInputBuffer(10_000)
        if (inIdx >= 0) {
          val buf = codec.getInputBuffer(inIdx)!!
          val n = ex.readSampleData(buf, 0)
          if (n < 0) {
            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            sawInputEnd = true
          } else {
            codec.queueInputBuffer(inIdx, 0, n, ex.sampleTime, 0)
            ex.advance()
          }
        }
      }
      val outIdx = codec.dequeueOutputBuffer(info, 10_000)
      if (outIdx >= 0) {
        if (info.size > 0) {
          val buf: ByteBuffer = codec.getOutputBuffer(outIdx)!!
          buf.position(info.offset)
          buf.limit(info.offset + info.size)
          val s = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
          while (s.hasRemaining()) out.add(s.get())
        }
        codec.releaseOutputBuffer(outIdx, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
        if (info.presentationTimeUs > limit) done = true
      } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEnd && info.size == 0 && out.size > 0) {
        done = true
      }
    }
    codec.stop(); codec.release(); ex.release()
    Audio(out.toShortArray(), rate, channels)
  }.getOrNull()
}
