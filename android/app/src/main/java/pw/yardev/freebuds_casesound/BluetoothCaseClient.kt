package pw.yardev.freebuds_casesound

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

data class FreeBudsDevice(
    val name: String,
    val mac: String,
    val connected: Boolean,
)

class AndroidSppBridge(private val socket: BluetoothSocket) : CoreSocketBridge, Closeable {
    private val inStream = socket.inputStream
    private val outStream = socket.outputStream
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile
    private var closed = false

    init {
        thread(isDaemon = true, name = "bt-spp-reader") {
            val buf = ByteArray(2048)
            try {
                while (!closed) {
                    val n = inStream.read(buf)
                    if (n <= 0) break
                    queue.put(buf.copyOf(n))
                }
            } catch (_: Throwable) {
                // Socket closed or disconnected
            } finally {
                closed = true
            }
        }
    }

    override fun write(bytes: ByteArray): Boolean {
        return try {
            outStream.write(bytes)
            outStream.flush()
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun read(maxLen: Int): ByteArray? {
        if (closed && queue.isEmpty()) return null
        val chunk = try {
            queue.poll(2500, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            null
        } ?: return null

        return if (chunk.size <= maxLen) {
            chunk
        } else {
            // Unlikely since buffer is 2048 and maxLen is 2048
            chunk.copyOf(maxLen)
        }
    }

    override fun close() {
        closed = true
        try {
            socket.close()
        } catch (_: Throwable) {
        }
    }
}

object BluetoothCaseClient {
    private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private fun adapter(context: Context): BluetoothAdapter? {
        val mgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    @SuppressLint("MissingPermission")
    private fun isDeviceConnected(device: BluetoothDevice): Boolean {
        return try {
            val m = device.javaClass.getMethod("isConnected")
            (m.invoke(device) as? Boolean) ?: false
        } catch (_: Throwable) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun listFreeBuds(context: Context): List<FreeBudsDevice> {
        val bt = adapter(context) ?: return emptyList()
        val bonded = try {
            bt.bondedDevices
        } catch (_: Throwable) {
            return emptyList()
        } ?: return emptyList()

        return bonded
            .mapNotNull { dev ->
                val name = dev.name ?: return@mapNotNull null
                val nl = name.lowercase()
                if ("freebuds" !in nl && "freeclip" !in nl) return@mapNotNull null
                FreeBudsDevice(
                    name = name,
                    mac = dev.address,
                    connected = isDeviceConnected(dev),
                )
            }
            .distinctBy { it.mac.lowercase() }
            .sortedWith(
                compareBy<FreeBudsDevice>(
                    {
                        val nl = it.name.lowercase()
                        when {
                            "pro 5" in nl -> 0
                            "freeclip" in nl -> 1
                            "pro" in nl -> 2
                            else -> 3
                        }
                    },
                    { !it.connected },
                    { it.name },
                )
            )
    }

    @SuppressLint("MissingPermission")
    fun connect(context: Context, mac: String): Result<AndroidSppBridge> {
        val bt = adapter(context)
            ?: return Result.failure(IllegalStateException("Bluetooth adapter not available"))
        val device = try {
            bt.getRemoteDevice(mac)
        } catch (t: Throwable) {
            return Result.failure(IllegalArgumentException("Invalid MAC: $mac", t))
        }

        // Try direct RFCOMM channel 1 first (fastest, avoids slow SDP lookup on Huawei SPP)
        val candidates = listOf(
            {
                @Suppress("DEPRECATION")
                val m = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as BluetoothSocket
            },
            {
                @Suppress("DEPRECATION")
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as BluetoothSocket
            },
            { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
            { device.createRfcommSocketToServiceRecord(SPP_UUID) },
        )

        var lastErr: Throwable? = null
        for (factory in candidates) {
            var sock: BluetoothSocket? = null
            try {
                sock = factory()
                sock.connect()
                return Result.success(AndroidSppBridge(sock))
            } catch (t: Throwable) {
                lastErr = t
                try {
                    sock?.close()
                } catch (_: Throwable) {
                }
            }
        }
        return Result.failure(
            IllegalStateException(
                "Could not connect to earbuds (${lastErr?.message ?: "open the case"})"
            )
        )
    }
}
