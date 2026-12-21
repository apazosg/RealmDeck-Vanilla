package app.gamenative.ui.screen.wow.assistant

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal interface AssistantPcmTrack {
    fun play()
    fun write(bytes: ByteArray, offset: Int, length: Int): Int
    val playbackHeadPosition: Int
    val bufferSizeInFrames: Int
    fun stop()
    fun pause()
    fun flush()
    fun release()
}

/** Small PCM16 mono streaming sink for the assistant's 24 kHz response format. */
internal class AssistantStreamingAudio(
    private val onStarted: () -> Unit,
    private val onCompleted: () -> Unit,
    private val onError: () -> Unit,
    private val createTrack: () -> AssistantPcmTrack = ::createAndroidTrack,
) {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private val closed = AtomicBoolean(false)
    private val failed = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private val startedCallback = AtomicBoolean(false)
    private val callbackLock = Any()
    private val controlLock = Any()
    private val trackLifecycleLock = Any()
    private val trackRef = AtomicReference<AssistantPcmTrack?>(null)
    private var worker: Thread? = null

    fun offer(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        synchronized(controlLock) {
            if (closed.get() || failed.get() || finished.get()) return
            queue.offer(pcm.copyOf())
            if (worker == null) worker = Thread(::play, "assistant-audio").also { it.start() }
        }
    }

    fun finish() {
        if (finished.compareAndSet(false, true)) queue.offer(END)
    }

    fun close() {
        val (track, thread) = synchronized(controlLock) {
            if (!closed.compareAndSet(false, true)) return
            queue.clear()
            queue.offer(END)
            trackRef.get() to worker
        }
        synchronized(callbackLock) { }
        track?.let { current -> synchronized(trackLifecycleLock) {
            if (trackRef.get() === current) stopImmediately(current)
        } }
        thread?.interrupt()
    }

    private fun play() {
        var track: AssistantPcmTrack? = null
        var writtenBytes = 0L
        var trailingByte: Byte? = null
        var started = false
        try {
            track = createTrack()
            val stopCreatedTrack = synchronized(controlLock) {
                trackRef.set(track)
                closed.get()
            }
            if (stopCreatedTrack) {
                stopImmediately(track)
                return
            }
            while (!closed.get()) {
                val bytes = try { queue.take() } catch (_: InterruptedException) { if (closed.get()) break else continue }
                if (bytes === END) {
                    if (trailingByte != null) throw IllegalStateException("audio-invalid-pcm")
                    if (started) writeEndOfStreamPadding(track, writtenBytes / 2)
                    break
                }
                val data = if (trailingByte == null) bytes else byteArrayOf(trailingByte) + bytes
                val completeLength = data.size and -2
                trailingByte = if (completeLength < data.size) data.last() else null
                if (completeLength == 0) continue
                if (!started) {
                    track.play()
                    started = true
                }
                var offset = 0
                while (offset < completeLength && !closed.get()) {
                    val count = track.write(data, offset, completeLength - offset)
                    if (count < 0 || count > completeLength - offset) throw IllegalStateException("audio-write-failed")
                    if (count == 0) {
                        try { Thread.sleep(10) } catch (_: InterruptedException) { if (closed.get()) break }
                        continue
                    }
                    offset += count
                    writtenBytes += count
                    if (startedCallback.compareAndSet(false, true)) notifyCallback(onStarted)
                }
            }
            if (!closed.get() && started) {
                while (!closed.get() && (track.playbackHeadPosition.toLong() and 0xffffffffL) < writtenBytes / 2) {
                    try { Thread.sleep(20) } catch (_: InterruptedException) { if (closed.get()) break }
                }
                if (!closed.get()) notifyCallback(onCompleted)
            }
        } catch (_: Exception) {
            if (!closed.get()) {
                failed.set(true)
                queue.clear()
                notifyCallback(onError)
            }
        } finally {
            synchronized(trackLifecycleLock) {
                if (track != null && trackRef.compareAndSet(track, null)) {
                    runCatching { track.pause() }
                    runCatching { track.flush() }
                    runCatching { track.release() }
                }
            }
        }
    }

    private fun notifyCallback(callback: () -> Unit) {
        synchronized(callbackLock) { if (!closed.get()) callback() }
    }

    private fun stopImmediately(track: AssistantPcmTrack) {
        runCatching { track.pause() }
        runCatching { track.flush() }
        runCatching { track.stop() }
    }

    private fun writeEndOfStreamPadding(track: AssistantPcmTrack, contentFrames: Long) {
        val bufferFrames = track.bufferSizeInFrames.toLong()
        val playedFrames = track.playbackHeadPosition.toLong() and 0xffffffffL
        var remainingBytes = (bufferFrames - (contentFrames - playedFrames).coerceAtLeast(0)).coerceAtLeast(0) * BYTES_PER_FRAME
        while (remainingBytes > 0 && !closed.get()) {
            val silence = ByteArray(minOf(remainingBytes, 1024 * BYTES_PER_FRAME.toLong()).toInt())
            var offset = 0
            while (offset < silence.size && !closed.get()) {
                val count = track.write(silence, offset, silence.size - offset)
                if (count < 0 || count > silence.size - offset) throw IllegalStateException("audio-write-failed")
                if (count == 0) {
                    try { Thread.sleep(10) } catch (_: InterruptedException) { if (closed.get()) return }
                    continue
                }
                offset += count
                remainingBytes -= count
            }
        }
    }

    private companion object {
        const val SAMPLE_RATE = 24_000
        const val BYTES_PER_FRAME = 2
        val END = ByteArray(0)

        fun createAndroidTrack(): AssistantPcmTrack {
            val minBuffer = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuffer <= 0) throw IllegalStateException("audio-unavailable")
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE / 2))
                .build()
            return object : AssistantPcmTrack {
                override fun play() = track.play()
                override fun write(bytes: ByteArray, offset: Int, length: Int) = track.write(bytes, offset, length, AudioTrack.WRITE_BLOCKING)
                override val playbackHeadPosition get() = track.playbackHeadPosition
                override val bufferSizeInFrames get() = track.bufferSizeInFrames
                override fun stop() = track.stop()
                override fun pause() = track.pause()
                override fun flush() = track.flush()
                override fun release() = track.release()
            }
        }
    }
}
