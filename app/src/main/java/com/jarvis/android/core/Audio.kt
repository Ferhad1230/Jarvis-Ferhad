package com.jarvis.android.core

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.util.concurrent.ArrayBlockingQueue
import kotlin.math.abs
import kotlin.math.min

/** main.py: _listen_audio (PyAudio 16 kHz mono) qarşılığı. VOICE_COMMUNICATION mənbəyi echo-cancel istifadə edir. */
class MicCapture(private val onChunk: (ByteArray, Float) -> Unit) {
    @Volatile private var running = false
    @Volatile private var recorder: AudioRecord? = null
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    @Synchronized fun start(): Boolean {
        if (running) return true
        val rate = 16000
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val chunk = 2048 // ~64 ms, brauzer klienti ilə eyni
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, chunk * 4),
            )
        } catch (e: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        recorder = rec
        running = true
        thread = Thread {
            try {
                rec.startRecording()
                val buf = ByteArray(chunk)
                while (running) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    onChunk(buf.copyOf(n), rms(buf, n))
                }
            } catch (_: Exception) {
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                rec.release()
                if (recorder === rec) recorder = null
            }
        }.also { it.name = "jarvis-mic"; it.isDaemon = true; it.start() }
        return true
    }

    @Synchronized fun stop() {
        running = false
        try { recorder?.stop() } catch (_: Exception) {}
        val worker = thread
        thread = null
        if (worker !== Thread.currentThread()) try { worker?.join(300) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    private fun rms(buf: ByteArray, n: Int): Float {
        var sum = 0L
        var i = 0
        val cnt = n / 2
        while (i + 1 < n) {
            val s = (buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)
            sum += abs(s.toShort().toInt())
            i += 2
        }
        return if (cnt == 0) 0f else min(1f, (sum.toFloat() / cnt) / 6000f)
    }
}

/** Gemini PCM16 output. A turn ends only after AudioTrack has played its frames. */
class PcmPlayer(private val onLevel: (Float) -> Unit, private val onIdle: () -> Unit) {
    private data class Packet(val pcm: ByteArray?, val epoch: Long, val version: Long)

    private val lock = Any()
    private val queue = java.util.concurrent.LinkedBlockingQueue<Packet>()
    @Volatile private var running = false
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    private var epoch = 0L
    private var version = 0L
    private var drainedVersion = -1L
    private var writtenFrames = 0L

    @Synchronized fun start() {
        if (running) return
        val rate = 24000
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(minBuf, 8192) * 2)
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        synchronized(lock) {
            track = t
            writtenFrames = 0
            running = true
            t.play()
        }
        thread = Thread {
            try {
                while (running) {
                    val packet = queue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS) ?: continue
                    val pcm = packet.pcm
                    if (pcm == null) {
                        awaitDrain(packet)
                        continue
                    }
                    onLevel(peak(pcm))
                    var offset = 0
                    while (offset < pcm.size && running) {
                        val n = synchronized(lock) {
                            if (packet.epoch != epoch) -1
                            else {
                                val count = t.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                                if (count > 0) writtenFrames += count / 2
                                count
                            }
                        }
                        if (n < 0) break
                        if (n == 0) Thread.sleep(5) else offset += n
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: IllegalStateException) {
                // The track may have been released during shutdown.
            }
        }.also { it.name = "jarvis-player"; it.isDaemon = true; it.start() }
    }

    fun write(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        synchronized(lock) {
            if (!running) return
            version++
            queue.offer(Packet(pcm, epoch, version))
        }
    }

    fun finishTurn() {
        synchronized(lock) {
            if (running) queue.offer(Packet(null, epoch, version))
        }
    }

    private fun awaitDrain(packet: Packet) {
        while (running) {
            val result = synchronized(lock) {
                if (packet.epoch != epoch || packet.version != version) -1
                else {
                    val head = (track?.playbackHeadPosition?.toLong() ?: 0L) and 0xffffffffL
                    if (head >= writtenFrames) {
                        drainedVersion = version
                        1
                    } else 0
                }
            }
            if (result < 0) return
            if (result > 0) {
                onLevel(0f)
                onIdle()
                return
            }
            Thread.sleep(10)
        }
    }

    fun isDrained(): Boolean = synchronized(lock) { drainedVersion == version }

    fun flush() {
        synchronized(lock) {
            epoch++
            version++
            drainedVersion = version
            writtenFrames = 0
            queue.clear()
            try {
                track?.pause()
                track?.flush()
                if (running) track?.play()
            } catch (_: IllegalStateException) {}
        }
        onLevel(0f)
    }

    @Synchronized fun stop() {
        synchronized(lock) {
            running = false
            epoch++
            queue.clear()
            try { track?.stop() } catch (_: IllegalStateException) {}
            try { track?.release() } catch (_: IllegalStateException) {}
            track = null
        }
        val worker = thread
        thread = null
        worker?.interrupt()
        if (worker !== Thread.currentThread()) try { worker?.join(300) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    private fun peak(b: ByteArray): Float {
        var m = 0
        var i = 0
        while (i + 1 < b.size) {
            val s = abs(((b[i].toInt() and 0xFF) or (b[i + 1].toInt() shl 8)).toShort().toInt())
            if (s > m) m = s
            i += 2
        }
        return min(1f, m / 20000f)
    }
}
