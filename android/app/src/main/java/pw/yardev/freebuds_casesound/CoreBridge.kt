package pw.yardev.freebuds_casesound

interface CoreSocketBridge {
    fun write(bytes: ByteArray): Boolean
    fun read(maxLen: Int): ByteArray?
}

interface CoreProgressCallback {
    fun onProgress(percent: Int, message: String)
}

object CoreBridge {
    init {
        System.loadLibrary("freebuds_casesound_core")
    }

    external fun nativeCoreVersion(): String
    external fun nativeDecodeAudio(bytes: ByteArray, ext: String): Long
    external fun nativeGetDuration(handle: Long): Float
    external fun nativeGetWaveform(handle: Long, bars: Int): FloatArray
    external fun nativeProcessClip(handle: Long, startSec: Float, durationSec: Float): ByteArray?
    external fun nativeFreeAudio(handle: Long)
    external fun nativeCheckInCase(socketBridge: CoreSocketBridge): IntArray?
    external fun nativeReadBoxToneState(socketBridge: CoreSocketBridge): IntArray?
    external fun nativeWriteBoxToneState(socketBridge: CoreSocketBridge, state: IntArray): String?
    external fun nativeFlashCaseSound(
        socketBridge: CoreSocketBridge,
        pcm: ByteArray,
        toneName: String,
        volume: Int,
        progressCallback: CoreProgressCallback,
    ): String?
}
