package org.talkingeye.nvda

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The audio side of the eSpeak NG driver.
 *
 * NVDA's Python bindings produce 16 bit PCM and expect the audio device to pace them: a write
 * blocks while the buffer is full. AudioTrack does that natively, so this object owns one track
 * and exposes open/write/drain/stop/pause/close to Python through Chaquopy.
 *
 * A track that is paused or uninitialised accepts nothing and reports a write of zero, which is
 * silence with no error anywhere. So this class never trusts the track: every zero result is
 * checked against playState and state, the track is resumed or rebuilt, and anything it cannot
 * fix is written to the diagnostic log once a second with a count.
 */
object EspeakAudio {

    private const val SLEEP_MS = 4L
    /** How long a playing track may refuse data before we treat it as dead and rebuild it. */
    private const val STALL_LIMIT_MS = 1500L
    private const val MAX_REPAIRS = 3
    private const val LOG_INTERVAL_MS = 1000L
    private const val DRAIN_LIMIT_MS = 30_000L
    /** Pause an idle low-latency track promptly after drain so HAL avoids ~180ms buffer timeouts. */
    private const val STANDBY_DELAY_MS = 60L

    @Volatile
    private var track: AudioTrack? = null

    @Volatile
    private var sampleRate = 22050

    @Volatile
    private var channels = 1

    @Volatile
    private var bitsPerSample = 16

    @Volatile
    private var paused = false

    @Volatile
    private var framesWritten = 0L

    @Volatile
    private var generation = 0L

    @Volatile
    private var activitySeq = 0L

    private val stateLock = Any()
    private val standbyExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "espeak-audio-standby").apply { isDaemon = true }
    }
    private var standbyTask: ScheduledFuture<*>? = null

    private var bytesWritten = 0L
    private var writeCalls = 0L
    private var rebuilds = 0
    private var repairs = 0
    private var lastError = "none"

    private val lastLogAt = ConcurrentHashMap<String, Long>()
    private val suppressed = ConcurrentHashMap<String, Int>()
    private val logLock = Any()

    /**
     * Open a track for the given format and leave it playing.
     *
     * @return true when a playable track is ready, false when the device refused the format.
     */
    @JvmStatic
    @Synchronized
    fun open(sampleRate: Int, channels: Int, bitsPerSample: Int): Boolean {
        closeInternal()
        this.sampleRate = sampleRate
        this.channels = channels
        this.bitsPerSample = bitsPerSample
        val encoding =
            if (bitsPerSample == 8) AudioFormat.ENCODING_PCM_8BIT else AudioFormat.ENCODING_PCM_16BIT
        val channelMask =
            if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val bytesPerFrame = (bitsPerSample / 8) * channels
        val minBuffer = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding)
        if (minBuffer <= 0) {
            DiagnosticLog.add(
                "EspeakAudio open refused: rate=$sampleRate channels=$channels minBuffer=$minBuffer" +
                    " (device does not support this format)",
            )
            lastError = "unsupported format, minBuffer=$minBuffer"
            return false
        }
        // Low-latency speech buffer (~40ms target, floored at minBuffer) to avoid 300ms startup lag.
        val bufferBytes = maxOf(minBuffer, sampleRate / 1000 * 40 * bytesPerFrame)

        var built: AudioTrack? = null
        for (attempt in 0 until 2) {
            val size = if (attempt == 0) bufferBytes else maxOf(minBuffer * 2, bufferBytes * 2)
            val candidate =
                try {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(encoding)
                                .setSampleRate(sampleRate)
                                .setChannelMask(channelMask)
                                .build(),
                        )
                        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                        .setBufferSizeInBytes(size)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                } catch (problem: Throwable) {
                    DiagnosticLog.add("EspeakAudio build failed (attempt $attempt): $problem")
                    null
                }
            if (candidate != null && candidate.state == AudioTrack.STATE_INITIALIZED) {
                built = candidate
                DiagnosticLog.add(
                    "EspeakAudio open rate=$sampleRate channels=$channels minBuffer=$minBuffer" +
                        " buffer=$size state=${candidate.state} playState=${candidate.playState}",
                )
                break
            }
            if (candidate != null) {
                DiagnosticLog.add(
                    "EspeakAudio track not initialized (attempt $attempt):" +
                        " state=${candidate.state} buffer=$size",
                )
                try {
                    candidate.release()
                } catch (ignored: Throwable) {
                }
            }
        }
        if (built == null) {
            lastError = "no initialized track for rate=$sampleRate channels=$channels"
            DiagnosticLog.add("EspeakAudio open failed: $lastError")
            return false
        }
        synchronized(stateLock) {
            cancelStandbyLocked()
            track = built
            paused = true
            framesWritten = 0L
            generation++
            activitySeq++
        }
        bytesWritten = 0L
        writeCalls = 0L
        rebuilds = 0
        repairs = 0
        DiagnosticLog.add("EspeakAudio ready (standby): playState=${built.playState}")
        return true
    }

    /**
     * Write one chunk, pacing on the device. Returns the number of bytes accepted.
     *
     * A short return means audio was dropped, which the caller logs: never silent.
     */
    @JvmStatic
    fun write(data: ByteArray): Int {
        var current: AudioTrack
        var gen: Long
        synchronized(stateLock) {
            cancelStandbyLocked()
            activitySeq++
            current = track ?: return 0
            gen = generation
            if (paused) {
                current = wakeFromStandby(current, "write") ?: return 0
                gen = generation
            }
        }
        var offset = 0
        var stalledFor = 0L
        var repairsHere = 0
        while (offset < data.size) {
            if (generation != gen || track !== current) {
                return offset
            }
            val written =
                try {
                    current.write(data, offset, data.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                } catch (problem: Throwable) {
                    lastError = "write threw: $problem"
                    report("EspeakAudio write threw: $problem")
                    return offset
                }
            if (written > 0) {
                offset += written
                stalledFor = 0
                continue
            }

            val state = stateOf(current)
            val playState = playStateOf(current)
            if (state != AudioTrack.STATE_INITIALIZED) {
                lastError = "state=$state"
                if (repairsHere < MAX_REPAIRS) {
                    repairsHere++
                    synchronized(stateLock) {
                        if (generation != gen) return offset
                        current = rebuild("state=$state") ?: return offset
                        gen = generation
                    }
                    continue
                }
                report("EspeakAudio track unusable state=$state after $repairsHere repairs")
                return offset
            }
            if (playState != AudioTrack.PLAYSTATE_PLAYING) {
                lastError = "playState=$playState"
                if (repairsHere < MAX_REPAIRS) {
                    repairsHere++
                    synchronized(stateLock) {
                        if (generation != gen) return offset
                        current = resume(current, "write found playState=$playState") ?: return offset
                    }
                    continue
                }
                report("EspeakAudio track will not play, playState=$playState")
                return offset
            }
            if (written < 0) {
                lastError = "write returned $written"
                report("EspeakAudio write error $written state=$state playState=$playState")
                return offset
            }

            // A playing track that accepts nothing: the buffer is full, which is normal pacing,
            // until it lasts long enough to mean the track is dead.
            stalledFor += SLEEP_MS
            if (stalledFor >= STALL_LIMIT_MS) {
                lastError = "stalled ${stalledFor}ms while playing"
                if (repairsHere < MAX_REPAIRS) {
                    repairsHere++
                    stalledFor = 0
                    synchronized(stateLock) {
                        if (generation != gen) return offset
                        current = rebuild("no progress for ${STALL_LIMIT_MS}ms while playing") ?: return offset
                        gen = generation
                    }
                    continue
                }
                report("EspeakAudio stalled ${stalledFor}ms with playState=$playState, giving up")
                return offset
            }
            try {
                Thread.sleep(SLEEP_MS)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return offset
            }
        }
        val bytesPerFrame = (bitsPerSample / 8) * channels
        synchronized(stateLock) {
            if (generation == gen && bytesPerFrame > 0) {
                framesWritten += (offset / bytesPerFrame).toLong()
            }
        }
        bytesWritten += offset
        writeCalls++
        return offset
    }

    /** Wait until everything written has been played, so "done speaking" means silent. */
    @JvmStatic
    fun drain() {
        var current: AudioTrack
        var gen: Long
        synchronized(stateLock) {
            current = track ?: return
            gen = generation
            if (framesWritten <= 0L || headOf(current) >= framesWritten) {
                scheduleStandbyLocked(current, gen, activitySeq)
                return
            }
            if (paused) {
                cancelStandbyLocked()
                current = resume(current, "drain found the track paused") ?: return
                gen = generation
            }
        }
        val deadline = System.currentTimeMillis() + DRAIN_LIMIT_MS
        while (true) {
            // Cancelled or rebuilt underneath us: the head position we were waiting on is gone.
            if (generation != gen || track !== current) {
                return
            }
            // Read the target every pass: a cancel resets it, and then there is nothing to wait for.
            if (headOf(current) >= framesWritten) {
                synchronized(stateLock) {
                    if (generation == gen && track === current) {
                        scheduleStandbyLocked(current, gen, activitySeq)
                    }
                }
                return
            }
            if (stateOf(current) != AudioTrack.STATE_INITIALIZED) {
                report("EspeakAudio drain: track state=${stateOf(current)}")
                return
            }
            if (playStateOf(current) != AudioTrack.PLAYSTATE_PLAYING) {
                synchronized(stateLock) {
                    if (generation != gen) return
                    current = resume(current, "drain found playState=${playStateOf(current)}") ?: return
                }
            }
            if (System.currentTimeMillis() > deadline) {
                report("EspeakAudio drain gave up after ${DRAIN_LIMIT_MS}ms, head=${headOf(current)} of $framesWritten")
                return
            }
            try {
                Thread.sleep(5)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    /**
     * Drop whatever is queued and leave the track ready for the next utterance.
     *
     * AudioTrack pauses and flushes but stays paused, and a paused track accepts nothing:
     * that is silence for the rest of the session. So the track is always resumed here.
     */
    @JvmStatic
    @Synchronized
    fun stop() {
        synchronized(stateLock) {
            cancelStandbyLocked()
            val current = track ?: return
            generation++
            activitySeq++
            // Already drained: put an active track straight into standby rather than leaving it
            // polling empty buffers, while skipping flush overhead.
            if (headOf(current) >= framesWritten) {
                framesWritten = 0L
                if (!paused && playStateOf(current) == AudioTrack.PLAYSTATE_PLAYING) {
                    try {
                        current.pause()
                    } catch (ignored: IllegalStateException) {
                    }
                }
                paused = true
                return
            }
            try {
                current.pause()
                current.flush()
                paused = true
                framesWritten = 0L
            } catch (problem: IllegalStateException) {
                lastError = "stop: $problem"
                report("EspeakAudio stop failed: $problem, rebuilding")
                rebuild("stop failed")?.let { logThrottled("stop-rebuild", "EspeakAudio stop: rebuilt") }
            }
        }
    }

    @JvmStatic
    fun currentGeneration(): Long = generation

    @JvmStatic
    @Synchronized
    fun pause(switch: Boolean) {
        synchronized(stateLock) {
            cancelStandbyLocked()
            activitySeq++
            val current = track ?: return
            try {
                if (switch) {
                    current.pause()
                    paused = true
                } else {
                    current.play()
                    paused = false
                }
            } catch (problem: IllegalStateException) {
                lastError = "pause($switch): $problem"
                report("EspeakAudio pause($switch) failed: $problem")
            }
        }
    }

    @JvmStatic
    @Synchronized
    fun close() {
        // Only worth a line when there was a track: NVDA closes players that were never opened.
        val hadTrack = track != null
        closeInternal()
        if (hadTrack) logThrottled("close", "EspeakAudio closed")
    }

    @JvmStatic
    fun isOpen(): Boolean = track != null

    @JvmStatic
    fun streamType(): Int = AudioManager.STREAM_MUSIC

    /** One line of truth for the diagnostic log, called by nvwave after opening. */
    /**
     * True when everything written has actually been played.
     *
     * Say all needs this: it reads one piece at a time and must wait for the sink to catch up
     * before moving to the next, otherwise the whole text is queued at once and stopping is
     * impossible. A closed or rebuilt track counts as idle, because there is nothing left playing.
     */
    @JvmStatic
    fun idle(): Boolean {
        val current = track ?: return true
        return try {
            headOf(current) >= framesWritten
        } catch (ignored: IllegalStateException) {
            true
        }
    }

    @JvmStatic
    fun describe(): String {
        val current = track ?: return "closed rate=$sampleRate channels=$channels bits=$bitsPerSample"
        return "rate=$sampleRate channels=$channels bits=$bitsPerSample" +
            " state=${stateOf(current)} playState=${playStateOf(current)}" +
            " frames=$framesWritten bytes=$bytesWritten calls=$writeCalls" +
            " rebuilds=$rebuilds repairs=$repairs lastError=$lastError"
    }

    private fun closeInternal() {
        synchronized(stateLock) {
            cancelStandbyLocked()
            activitySeq++
            val current = track ?: return
            track = null
            paused = false
            framesWritten = 0L
            generation++
            try {
                current.pause()
                current.flush()
            } catch (ignored: IllegalStateException) {
            }
            try {
                current.release()
            } catch (problem: Throwable) {
                DiagnosticLog.add("EspeakAudio release: $problem")
            }
        }
    }

    private fun cancelStandbyLocked() {
        standbyTask?.cancel(false)
        standbyTask = null
    }

    private fun scheduleStandbyLocked(targetTrack: AudioTrack, expectedGen: Long, expectedSeq: Long) {
        cancelStandbyLocked()
        standbyTask = standbyExecutor.schedule(
            {
                synchronized(stateLock) {
                    if (
                        track === targetTrack &&
                        generation == expectedGen &&
                        activitySeq == expectedSeq &&
                        !paused &&
                        headOf(targetTrack) >= framesWritten
                    ) {
                        try {
                            if (playStateOf(targetTrack) == AudioTrack.PLAYSTATE_PLAYING) {
                                targetTrack.pause()
                            }
                            paused = true
                            DiagnosticLog.detailed("EspeakAudio standby pause after drain")
                        } catch (ignored: IllegalStateException) {
                        }
                    }
                }
            },
            STANDBY_DELAY_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    /** Resume from intentional standby without counting it as a failure repair. */
    private fun wakeFromStandby(current: AudioTrack, why: String): AudioTrack? =
        resumeInternal(current, why, countAsRepair = false)

    /** Resume a paused track unexpectedly paused, and if it will not resume, rebuild it. */
    private fun resume(current: AudioTrack, why: String): AudioTrack? =
        resumeInternal(current, why, countAsRepair = true)

    private fun resumeInternal(current: AudioTrack, why: String, countAsRepair: Boolean): AudioTrack? {
        try {
            current.play()
            paused = false
            if (countAsRepair) {
                repairs++
                logThrottled("resume", "EspeakAudio resumed: $why")
            }
            return current
        } catch (problem: Throwable) {
            lastError = "resume failed: $problem"
            report("EspeakAudio resume failed ($why): $problem")
            return rebuild("resume failed")
        }
    }

    /** Throw the track away and open a fresh one with the same format. */
    private fun rebuild(why: String): AudioTrack? {
        rebuilds++
        logThrottled("rebuild", "EspeakAudio rebuilding: $why")
        val rate = sampleRate
        val channelCount = channels
        val bits = bitsPerSample
        val reopened = open(rate, channelCount, bits)
        if (!reopened) {
            report("EspeakAudio rebuild failed for rate=$rate channels=$channelCount bits=$bits")
            return null
        }
        // The head position of the new track starts at zero, so anything counted against the old
        // one would make drain wait forever.
        framesWritten = 0L
        return track
    }

    private fun stateOf(current: AudioTrack): Int =
        try {
            current.state
        } catch (ignored: Throwable) {
            AudioTrack.STATE_UNINITIALIZED
        }

    private fun playStateOf(current: AudioTrack): Int =
        try {
            current.playState
        } catch (ignored: Throwable) {
            AudioTrack.PLAYSTATE_STOPPED
        }

    private fun headOf(current: AudioTrack): Long =
        try {
            current.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        } catch (ignored: Throwable) {
            0L
        }

    /** Log at most one line per key per second, with a count of what was held back. */
    private fun logThrottled(key: String, text: String) {
        if (DiagnosticLog.isDetailedEnabled()) {
            DiagnosticLog.add("audio[$key] $text")
            return
        }
        val now = System.currentTimeMillis()
        synchronized(logLock) {
            val last = lastLogAt[key] ?: 0L
            if (now - last < LOG_INTERVAL_MS) {
                suppressed[key] = (suppressed[key] ?: 0) + 1
                return
            }
            lastLogAt[key] = now
            val held = suppressed[key] ?: 0
            suppressed[key] = 0
            // The spoken text is the user's screen content. Only its length is logged.
            DiagnosticLog.add("say " + text.length + " chars" + (if (held > 0) " (and $held more)" else ""))
        }
    }

    private fun report(text: String) {
        logThrottled("failure", text)
    }
}
