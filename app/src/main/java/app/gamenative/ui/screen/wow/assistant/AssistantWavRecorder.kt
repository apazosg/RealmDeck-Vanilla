package app.gamenative.ui.screen.wow.assistant

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal class AssistantWavRecorder(private val file: File) {
    private val stopping = AtomicBoolean(false)
    private val maxAmplitude = AtomicInteger()
    private val recorder: AudioRecord
    private val thread: Thread
    @Volatile private var recordingError: Exception? = null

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

    fun maxAmplitude(): Int = maxAmplitude.getAndSet(0)

    fun requestStop() {
        if (stopping.compareAndSet(false, true)) runCatching { recorder.stop() }
    }

    fun stopAndWait(): Exception? {
        requestStop()
        thread.join()
        return recordingError
    }

    private fun record() {
        var output: RandomAccessFile? = null
        var dataSize = 0L
        try {
            output = RandomAccessFile(file, "rw")
            output.setLength(0)
            output.write(ByteArray(WAV_HEADER_SIZE))
            val samples = ShortArray(BUFFER_SAMPLES)
            val bytes = ByteArray(BUFFER_SAMPLES * 2)
            while (!stopping.get()) {
                val count = recorder.read(samples, 0, samples.size, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    if (!stopping.get()) error("No se pudo capturar audio ($count).")
                    break
                }
                var peak = 0
                for (index in 0 until count) {
                    val sample = samples[index].toInt()
                    peak = maxOf(peak, kotlin.math.abs(sample))
                    bytes[index * 2] = sample.toByte()
                    bytes[index * 2 + 1] = (sample shr 8).toByte()
                }
                maxAmplitude.updateAndGet { maxOf(it, peak) }
                output.write(bytes, 0, count * 2)
                dataSize += count * 2L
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

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val BUFFER_SAMPLES = 320
        const val WAV_HEADER_SIZE = 44
    }
}
