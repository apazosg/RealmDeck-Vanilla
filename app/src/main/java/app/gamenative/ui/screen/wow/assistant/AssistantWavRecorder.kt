package app.gamenative.ui.screen.wow.assistant

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

internal class AssistantWavRecorder(
    private val file: File,
    private val onSpeechPause: (AssistantWavRecorder) -> Unit,
) {
    private val stopping = AtomicBoolean(false)
    private val pauseDetector = SpeechPauseDetector()
    private val recorder: AudioRecord
    private val thread: Thread
    @Volatile private var recordingError: Exception? = null
    @Volatile var reachedSizeLimit: Boolean = false
        private set

    init {
        val bufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        require(bufferSize > 0) { "No se pudo preparar el micrófono." }
        recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize,
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            error("No se pudo preparar el micrófono.")
        }
        try {
            recorder.startRecording()
        } catch (error: Exception) {
            recorder.release()
            throw error
        }
        thread = Thread(::record, "assistant-wav-recorder").apply { start() }
    }

    fun requestStop() {
        if (stopping.compareAndSet(false, true)) runCatching { recorder.stop() }
    }

    fun stopAndWait(): Exception? {
        requestStop()
        thread.join()
        return recordingError
    }

    // Read only after stopAndWait(), when the capture thread has finished updating it.
    fun detectedSpeech(): Boolean = pauseDetector.heardSpeech

    private fun record() {
        var output: RandomAccessFile? = null
        var dataSize = 0L
        try {
            output = RandomAccessFile(file, "rw")
            output.setLength(0)
            output.write(ByteArray(WAV_HEADER_SIZE))
            val samples = ShortArray(BUFFER_SAMPLES)
            val bytes = ByteArray(BUFFER_SAMPLES * 2)
            var pauseReported = false
            while (!stopping.get()) {
                val count = recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    if (!stopping.get()) error("No se pudo capturar audio ($count).")
                    break
                }
                if (count == 0) continue
                val remainingSamples = ((MAX_WAV_SIZE_BYTES - WAV_HEADER_SIZE - dataSize) / 2L).toInt()
                val acceptedCount = minOf(count, remainingSamples)
                if (acceptedCount <= 0) {
                    reachedSizeLimit = true
                    if (!pauseReported) onSpeechPause(this)
                    break
                }
                var energy = 0L
                for (index in 0 until acceptedCount) {
                    val sample = samples[index].toInt()
                    energy += sample * sample
                    bytes[index * 2] = sample.toByte()
                    bytes[index * 2 + 1] = (sample shr 8).toByte()
                }
                output.write(bytes, 0, acceptedCount * 2)
                dataSize += acceptedCount * 2L
                if (!pauseReported && acceptedCount > 0 && pauseDetector.update(energy, acceptedCount)) {
                    pauseReported = true
                    onSpeechPause(this)
                }
                if (dataSize >= MAX_WAV_SIZE_BYTES - WAV_HEADER_SIZE) {
                    reachedSizeLimit = true
                    if (!pauseReported) onSpeechPause(this)
                    break
                }
            }
        } catch (error: Exception) {
            recordingError = error
        } finally {
            runCatching { recorder.release() }
            try {
                if (output != null) {
                    output.seek(0)
                    writeHeader(output, dataSize)
                    output.close()
                }
            } catch (error: Exception) {
                recordingError = recordingError ?: error
                runCatching { output?.close() }
            }
        }
    }

    private fun writeHeader(output: RandomAccessFile, dataSize: Long) {
        output.writeBytes("RIFF")
        output.writeInt(Integer.reverseBytes((dataSize + 36).toInt()))
        output.writeBytes("WAVE")
        output.writeBytes("fmt ")
        output.writeInt(Integer.reverseBytes(16))
        output.writeShort(java.lang.Short.reverseBytes(1).toInt())
        output.writeShort(java.lang.Short.reverseBytes(1).toInt())
        output.writeInt(Integer.reverseBytes(SAMPLE_RATE))
        output.writeInt(Integer.reverseBytes(SAMPLE_RATE * 2))
        output.writeShort(java.lang.Short.reverseBytes(2).toInt())
        output.writeShort(java.lang.Short.reverseBytes(16).toInt())
        output.writeBytes("data")
        output.writeInt(Integer.reverseBytes(dataSize.toInt()))
    }

    private class SpeechPauseDetector {
        private var noiseRms = 0.0
        private var voicedSamples = 0
        private var samplesSinceVoice = 0
        var heardSpeech = false
            private set

        fun update(energy: Long, count: Int): Boolean {
            val rms = sqrt(energy.toDouble() / count)
            val threshold = if (voicedSamples >= SPEECH_SAMPLES) {
                maxOf(50.0, noiseRms * 2)
            } else {
                maxOf(80.0, noiseRms * 3)
            }
            if (rms >= threshold) {
                voicedSamples = (voicedSamples + count).coerceAtMost(SPEECH_SAMPLES)
            } else {
                voicedSamples = 0
                noiseRms += (rms - noiseRms) * 0.05
            }
            if (voicedSamples >= SPEECH_SAMPLES) {
                heardSpeech = true
                samplesSinceVoice = 0
            } else if (heardSpeech) {
                // Short peaks count toward the pause unless they turn into sustained speech.
                samplesSinceVoice += count
            }
            return heardSpeech && voicedSamples == 0 && samplesSinceVoice >= PAUSE_SAMPLES
        }
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val BUFFER_SAMPLES = 320
        const val WAV_HEADER_SIZE = 44
        const val MAX_WAV_SIZE_BYTES = 3 * 1024 * 1024
        const val SPEECH_SAMPLES = SAMPLE_RATE / 10 // 100 ms
        const val PAUSE_SAMPLES = SAMPLE_RATE * 13 / 10 // 1.3 s
    }
}
