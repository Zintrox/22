package com.dialplayer.app.wheel

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Sintetiza un clic (PCM 16 bit), lo guarda como WAV en caché y lo carga en SoundPool. */
class ClickSound(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        ).build()
    private val id: Int

    init {
        // Con la frecuencia nativa, Android puede usar la ruta de baja latencia
        val rate = (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 44100
        val file = File(context.cacheDir, "click_$rate.wav")
        if (!file.exists()) file.writeBytes(wav(rate))
        id = pool.load(file.path, 1)
    }

    fun play() { pool.play(id, 0.4f, 0.4f, 1, 0, 1f) }

    fun release() = pool.release()

    private fun wav(rate: Int): ByteArray {
        val samples = rate * 8 / 1000 // 8 ms
        val bytes = samples * 2
        val b = ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
        // Cabecera RIFF/WAVE: PCM mono
        b.put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray())
        b.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
        b.putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(bytes)
        // Tono agudo + ruido, con caída exponencial muy rápida
        val noise = java.util.Random(7)
        for (i in 0 until samples) {
            val t = i.toDouble() / rate
            val wave = 0.6 * sin(2 * PI * 3200 * t) + 0.4 * (noise.nextDouble() * 2 - 1)
            b.putShort((wave * exp(-t * 900) * 22000).toInt().toShort())
        }
        return b.array()
    }
}
