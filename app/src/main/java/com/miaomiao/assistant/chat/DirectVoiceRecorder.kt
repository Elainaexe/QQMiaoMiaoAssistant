package com.miaomiao.assistant.chat

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

object DirectWave {
    fun header(bytes: Int, sampleRate: Int = 16_000): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + bytes); put("WAVEfmt ".toByteArray()); putInt(16)
        putShort(1); putShort(1); putInt(sampleRate); putInt(sampleRate * 2); putShort(2); putShort(16)
        put("data".toByteArray()); putInt(bytes)
    }.array()
}

/** Short, local microphone capture for transcription; no playback, calls or voice synthesis. */
class DirectVoiceRecorder(private val output: File) {
    @Volatile private var recording = false
    @Volatile private var discarded = false
    @Volatile private var failure: Throwable? = null
    private var audio: AudioRecord? = null
    private var worker: Thread? = null

    @Suppress("MissingPermission")
    fun start() {
        check(audio == null)
        val minimum = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        require(minimum > 0) { "设备不支持语音转文字录音" }
        val size = maxOf(4096, minimum * 2)
        val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, 16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        if (recorder.state != AudioRecord.STATE_INITIALIZED) { recorder.release(); error("无法打开麦克风") }
        audio = recorder
        try {
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "无法开始录音" }
            recording = true
        } catch (e: Exception) { recorder.release(); audio = null; throw e }
        worker = Thread({
            try {
                RandomAccessFile(output, "rw").use { file ->
                    file.setLength(0); file.write(DirectWave.header(0))
                    val buffer = ByteArray(size)
                    var written = 0
                    // Stay below the transcription service's 120-second limit.
                    val limit = 16_000 * 2 * 115
                    while (recording && written < limit) {
                        val count = recorder.read(buffer, 0, minOf(buffer.size, limit - written))
                        if (count < 0) { if (recording) error("录音中断"); break }
                        if (count > 0) { file.write(buffer, 0, count); written += count }
                    }
                    file.seek(0); file.write(DirectWave.header(written))
                }
            } catch (e: Throwable) { failure = e }
            finally {
                recording = false
                runCatching { if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
                if (discarded) output.delete()
            }
        }, "miaomiao-chat-record").apply { isDaemon = true; start() }
    }

    private fun stop() {
        recording = false
        val recorder = audio
        runCatching { if (recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop() }
        worker?.join(1500)
        runCatching { recorder?.release() }; audio = null
        check(worker?.isAlive != true) { "录音结束失败，请重新尝试" }
    }

    fun finish(): File {
        stop()
        failure?.let { throw IllegalStateException("录音失败，请重新尝试", it) }
        check(!discarded && output.length() > 44) { "没有录到声音，请按住后说话" }
        return output
    }

    fun cancel() {
        discarded = true
        runCatching { stop() }
        output.delete()
    }
}
