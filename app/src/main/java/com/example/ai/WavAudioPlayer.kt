package com.example.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class WavAudioPlayer(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private var tempFile: File? = null

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    fun playWavBytes(wavBytes: ByteArray, onError: (String) -> Unit = {}) {
        stop()
        try {
            val outFile = File(context.cacheDir, "tts_report_${System.currentTimeMillis()}.wav")
            outFile.writeBytes(wavBytes)
            tempFile = outFile

            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(outFile.absolutePath)
                setOnCompletionListener {
                    stop()
                }
                setOnErrorListener { _, what, extra ->
                    stop()
                    onError("Audio playback error ($what/$extra)")
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = player
            _isPlaying.value = true
        } catch (e: Exception) {
            stop()
            onError(e.localizedMessage ?: "Failed to play synthesized speech")
        }
    }

    fun stop() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Exception) {
        } finally {
            mediaPlayer = null
            _isPlaying.value = false
            tempFile?.delete()
            tempFile = null
        }
    }
}
