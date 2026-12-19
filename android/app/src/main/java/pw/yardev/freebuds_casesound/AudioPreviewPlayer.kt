package pw.yardev.freebuds_casesound

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread

class AudioPreviewPlayer {
    @Volatile
    private var activeTrack: AudioTrack? = null

    fun play(pcmBytes: ByteArray) {
        stop()
        if (pcmBytes.isEmpty()) return

        thread(isDaemon = true, name = "pcm-preview") {
            val minBuf = AudioTrack.getMinBufferSize(
                16_000,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(pcmBytes.size)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(16_000)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            activeTrack = track
            try {
                track.write(pcmBytes, 0, pcmBytes.size)
                track.setNotificationMarkerPosition(pcmBytes.size / 2)
                track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(t: AudioTrack?) {
                        if (activeTrack === t) {
                            stop()
                        }
                    }

                    override fun onPeriodicNotification(t: AudioTrack?) {}
                })
                track.play()
            } catch (_: Throwable) {
                stop()
            }
        }
    }

    fun stop() {
        val t = activeTrack
        activeTrack = null
        if (t != null) {
            try {
                t.stop()
            } catch (_: Throwable) {
            }
            try {
                t.release()
            } catch (_: Throwable) {
            }
        }
    }
}
