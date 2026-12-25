package com.example.recording

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.os.SystemClock
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Experimental post-capture processing. No new microphone sources or permissions.
 * The original is never overwritten; a failed or incomplete conversion is discarded.
 * A short time/length budget limits delay of the existing call-finalization path.
 */
internal object V2AudioEnhancer {
    private const val MAX_DURATION_MS = 120_000L
    private const val BUDGET_MS = 4_000L
    private const val TIMEOUT_US = 10_000L

    fun enhance(original: File, durationMs: Long): File? {
        if (durationMs !in 1..MAX_DURATION_MS) return null
        val parent = original.parentFile ?: return null
        val candidate = try {
            File.createTempFile("ccms_v2_", ".m4a", parent)
        } catch (_: Exception) {
            return null
        }
        var keep = false
        try {
            transcode(original, candidate)
            val resultDuration = duration(candidate)
            if (candidate.length() <= 0L || resultDuration <= 0L ||
                abs(resultDuration - durationMs) > maxOf(750L, durationMs / 50L)
            ) return null
            keep = true
            return candidate
        } catch (_: Exception) {
            return null
        } finally {
            if (!keep) candidate.delete()
        }
    }

    private fun transcode(original: File, output: File) {
        val deadline = SystemClock.elapsedRealtime() + BUDGET_MS
        fun checkBudget() {
            check(SystemClock.elapsedRealtime() < deadline) { "V2 processing budget exceeded" }
        }

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var muxerStopped = false
        try {
            extractor.setDataSource(original.absolutePath)
            val audioTrack = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio track")
            extractor.selectTrack(audioTrack)
            val inputFormat = extractor.getTrackFormat(audioTrack)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("No audio MIME")
            val rate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            require(rate in 8000..48000 && channels in 1..2)
            inputFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)

            val dec = MediaCodec.createDecoderByType(mime)
            decoder = dec
            dec.configure(inputFormat, null, null, 0)
            dec.start()

            val outFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels)
            outFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            outFormat.setInteger(MediaFormat.KEY_BIT_RATE, if (rate >= 44100) 96000 else 64000)
            outFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder = enc
            enc.configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()

            val mx = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mx
            val encInfo = MediaCodec.BufferInfo()
            var track = -1
            var encodedPackets = 0
            var encoderEos = false

            fun drainEncoder(waitForEos: Boolean) {
                while (!encoderEos) {
                    checkBudget()
                    when (val index = enc.dequeueOutputBuffer(encInfo, if (waitForEos) TIMEOUT_US else 0L)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> if (!waitForEos) return
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted)
                            track = mx.addTrack(enc.outputFormat)
                            mx.start()
                            muxerStarted = true
                        }
                        else -> if (index >= 0) {
                            try {
                                val config = encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                                if (!config && encInfo.size > 0) {
                                    check(muxerStarted)
                                    val data = enc.getOutputBuffer(index) ?: error("Missing encoded buffer")
                                    data.position(encInfo.offset)
                                    data.limit(encInfo.offset + encInfo.size)
                                    mx.writeSampleData(track, data, encInfo)
                                    encodedPackets++
                                }
                                encoderEos = encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            } finally {
                                enc.releaseOutputBuffer(index, false)
                            }
                        }
                    }
                }
            }

            val processor = PcmGainProcessor()
            var framesWritten = 0L
            fun timestampUs(): Long = framesWritten * 1_000_000L / rate

            fun feedPcm(samples: ShortArray) {
                var offset = 0
                while (offset < samples.size) {
                    checkBudget()
                    drainEncoder(false)
                    val index = enc.dequeueInputBuffer(TIMEOUT_US)
                    if (index < 0) continue
                    val data = enc.getInputBuffer(index) ?: error("Missing encoder input")
                    data.clear()
                    data.order(ByteOrder.nativeOrder())
                    val available = minOf(samples.size - offset, data.remaining() / 2)
                    val count = available - available % channels
                    check(count > 0)
                    for (i in offset until offset + count) data.putShort(samples[i])
                    enc.queueInputBuffer(index, 0, count * 2, timestampUs(), 0)
                    framesWritten += count / channels
                    offset += count
                }
            }

            val decInfo = MediaCodec.BufferInfo()
            var inputEnded = false
            var outputEnded = false
            while (!outputEnded) {
                checkBudget()
                if (!inputEnded) {
                    val index = dec.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val data = dec.getInputBuffer(index) ?: error("Missing decoder input")
                        data.clear()
                        val size = extractor.readSampleData(data, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            dec.queueInputBuffer(index, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                            extractor.advance()
                        }
                    }
                }
                when (val index = dec.dequeueOutputBuffer(decInfo, TIMEOUT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = dec.outputFormat
                        check(format.getInteger(MediaFormat.KEY_SAMPLE_RATE) == rate)
                        check(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == channels)
                        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            check(format.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_16BIT)
                        }
                    }
                    else -> if (index >= 0) {
                        try {
                            if (decInfo.size > 0 &&
                                decInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0
                            ) {
                                check(decInfo.size % (2 * channels) == 0)
                                val raw = dec.getOutputBuffer(index) ?: error("Missing decoded buffer")
                                raw.position(decInfo.offset)
                                raw.limit(decInfo.offset + decInfo.size)
                                val pcm = ShortArray(decInfo.size / 2)
                                raw.slice().order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm)
                                val block = (rate / 50) * channels
                                var offset = 0
                                while (offset < pcm.size) {
                                    val count = minOf(block, pcm.size - offset)
                                    processor.process(pcm, offset, count)
                                    offset += count
                                }
                                feedPcm(pcm)
                            }
                            outputEnded = decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        } finally {
                            dec.releaseOutputBuffer(index, false)
                        }
                    }
                }
            }

            check(framesWritten > 0)
            while (true) {
                checkBudget()
                drainEncoder(false)
                val index = enc.dequeueInputBuffer(TIMEOUT_US)
                if (index >= 0) {
                    enc.queueInputBuffer(index, 0, 0, timestampUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    break
                }
            }
            drainEncoder(true)
            check(muxerStarted && encodedPackets > 0 && encoderEos)
            mx.stop()
            muxerStopped = true
        } finally {
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            if (muxerStarted && !muxerStopped) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun duration(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            runCatching { retriever.release() }
        }
    }
}
