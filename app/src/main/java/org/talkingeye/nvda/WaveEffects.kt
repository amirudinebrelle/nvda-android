package org.talkingeye.nvda

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * Plays NVDA's short PCM WAV feedback sounds (start, exit, error, mode cues) independently of
 * [EspeakAudio], so interface chimes do not interrupt or stall active speech output.
 */
object WaveEffects {

    @JvmStatic
    fun playPcm(
        pcm: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        synchronous: Boolean,
    ): Boolean {
        if (pcm.isEmpty() || sampleRate <= 0 || channels <= 0) {
            DiagnosticLog.detailed("WaveEffects invalid args len=${pcm.size} rate=$sampleRate ch=$channels")
            return false
        }
        val encoding = if (bitsPerSample == 8) {
            AudioFormat.ENCODING_PCM_8BIT
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        val channelMask = if (channels >= 2) {
            AudioFormat.CHANNEL_OUT_STEREO
        } else {
            AudioFormat.CHANNEL_OUT_MONO
        }
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding)
        if (minBuf <= 0) {
            DiagnosticLog.detailed("WaveEffects unsupported format rate=$sampleRate ch=$channels bits=$bitsPerSample minBuf=$minBuf")
            return false
        }
        val bytesPerFrame = (bitsPerSample / 8).coerceAtLeast(1) * channels
        val durationMs = ((pcm.size.toLong() * 1000L) / (sampleRate.toLong() * bytesPerFrame)).coerceIn(20L, 4000L)
        val rawBuffer = maxOf(minBuf, (pcm.size / 2).coerceAtLeast(minBuf))
        val bufferSize = ((rawBuffer + bytesPerFrame - 1) / bytesPerFrame) * bytesPerFrame

        val task = Runnable {
            var track: AudioTrack? = null
            try {
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(encoding)
                            .setSampleRate(sampleRate)
                            .setChannelMask(channelMask)
                            .build(),
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    DiagnosticLog.detailed("WaveEffects track not initialized state=${track.state}")
                    return@Runnable
                }
                track.play()
                var offset = 0
                while (offset < pcm.size) {
                    val wrote = track.write(pcm, offset, pcm.size - offset)
                    if (wrote <= 0) {
                        DiagnosticLog.detailed("WaveEffects write failed wrote=$wrote offset=$offset/${pcm.size}")
                        break
                    }
                    offset += wrote
                }
                DiagnosticLog.detailed("WaveEffects play len=$offset/${pcm.size} rate=$sampleRate ch=$channels dur=${durationMs}ms sync=$synchronous")
                try {
                    Thread.sleep(durationMs + 80L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                try {
                    track.stop()
                } catch (_: Throwable) {
                }
            } catch (problem: Throwable) {
                DiagnosticLog.detailed("WaveEffects play failed: ${problem.javaClass.simpleName}: ${problem.message}")
            } finally {
                try {
                    track?.release()
                } catch (_: Throwable) {
                }
            }
        }

        if (synchronous) {
            task.run()
        } else {
            Thread(task, "nvda-wave-effect").apply { isDaemon = true }.start()
        }
        return true
    }
}
