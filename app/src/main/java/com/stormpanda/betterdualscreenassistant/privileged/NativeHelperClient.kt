package com.stormpanda.betterdualscreenassistant.privileged

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

interface NativeSocketTransport : Closeable {
    val inputStream: InputStream
    val outputStream: OutputStream
}

/**
 * Binary RPC + persistent control socket client for the UID 0 C++ daemon (`libbdsa_helper.so`)
 * bound on abstract Unix socket `\0bdsa_native_helper_v1`.
 */
object NativeHelperClient {

    private const val TAG = "NativeHelperClient"
    const val SOCKET_NAME = "bdsa_native_helper_v1"
    const val PROTOCOL_VERSION = 1

    const val OP_PING = 1
    const val OP_REGISTER_CLIENT = 2
    const val OP_UPDATE_WATCHDOG_STATE = 3
    const val OP_SET_DEVICE_INTERACTIVE = 4
    const val OP_READ_FILE = 5
    const val OP_GET_SYSTEM_PROP = 6
    const val OP_SET_SYSTEM_PROP = 7
    const val OP_SET_BACKLIGHT_POWER = 8
    const val OP_PUT_SYSTEM_SETTING = 9
    const val OP_SET_STOCK_SUPPRESSION_ACTIVE = 10
    const val OP_IS_STOCK_ASSISTANT_ACTIVE = 11
    const val OP_SUPPRESS_STOCK_ASSISTANT = 12
    const val OP_SET_STOCK_FROZEN_FOR_BROADCAST = 13
    const val OP_FORCE_STOP_PACKAGE = 14
    const val OP_LOCK_SCREEN = 15
    const val OP_GET_SF_FLIPS = 16
    const val OP_GET_DIAGNOSTICS = 17
    const val OP_SHUTDOWN = 18

    const val STATUS_OK = 0
    private const val FAST_RPC_TIMEOUT_MS = 3_000
    private const val SLOW_RPC_TIMEOUT_MS = 10_000
    private const val MAX_PAYLOAD_BYTES = 256 * 1024

    private val controlLock = Any()
    private val nextRequestId = AtomicInteger(1)

    @Volatile
    private var controlTransport: NativeSocketTransport? = null

    @Volatile
    private var connected: Boolean = false

    @Volatile
    var onDisconnectedListener: (() -> Unit)? = null

    internal var transportFactory: ((timeoutMs: Int) -> NativeSocketTransport)? = null

    private fun openTransport(timeoutMs: Int): NativeSocketTransport {
        transportFactory?.let { return it(timeoutMs) }
        val socket = LocalSocket(LocalSocket.SOCKET_STREAM)
        try {
            socket.connect(LocalSocketAddress(SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT))
            socket.soTimeout = timeoutMs
        } catch (t: Throwable) {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
            throw t
        }
        return object : NativeSocketTransport {
            override val inputStream: InputStream = socket.inputStream
            override val outputStream: OutputStream = socket.outputStream
            override fun close() = socket.close()
        }
    }

    fun isConnected(): Boolean = connected && controlTransport != null

    fun disconnect() {
        val wasConnected: Boolean
        synchronized(controlLock) {
            wasConnected = connected
            closeControlLocked(notify = false)
        }
        if (wasConnected) {
            onDisconnectedListener?.invoke()
        }
    }

    internal fun resetForTesting() {
        synchronized(controlLock) {
            closeControlLocked(notify = false)
        }
        transportFactory = null
        onDisconnectedListener = null
        nextRequestId.set(1)
    }

    fun connectAndRegister(
        appPackageName: String,
        stockPackageName: String,
        replaceStockPreferred: Boolean,
        blankViaBacklightSysfs: Boolean,
        osThemeActiveHint: Boolean
    ): Boolean {
        synchronized(controlLock) {
            closeControlLocked(notify = false)
            return try {
                val transport = openTransport(FAST_RPC_TIMEOUT_MS)
                val payload = PayloadWriter().apply {
                    writeString(appPackageName)
                    writeString(stockPackageName)
                    writeBoolean(replaceStockPreferred)
                    writeBoolean(blankViaBacklightSysfs)
                    writeBoolean(osThemeActiveHint)
                }.toByteArray()
                val res = transactOnTransport(transport, OP_REGISTER_CLIENT, payload)
                if (res == null || res.status != STATUS_OK) {
                    closeQuietly(transport)
                    false
                } else {
                    val version = PayloadReader(res.payload).readIntOrNull()
                    if (version != PROTOCOL_VERSION) {
                        Log.w(TAG, "Protocol version mismatch: got=$version expected=$PROTOCOL_VERSION")
                        closeQuietly(transport)
                        false
                    } else {
                        controlTransport = transport
                        connected = true
                        true
                    }
                }
            } catch (_: Throwable) {
                connected = false
                controlTransport = null
                false
            }
        }
    }

    fun ping(): Boolean {
        val res = callControl(OP_PING) ?: return false
        if (res.status != STATUS_OK) return false
        val version = PayloadReader(res.payload).readIntOrNull()
        return version == PROTOCOL_VERSION
    }

    fun updateWatchdogState(replaceStockPreferred: Boolean, osThemeActiveHint: Boolean): Boolean {
        val payload = PayloadWriter().apply {
            writeBoolean(replaceStockPreferred)
            writeBoolean(osThemeActiveHint)
        }.toByteArray()
        return callControl(OP_UPDATE_WATCHDOG_STATE, payload)?.status == STATUS_OK
    }

    fun setDeviceInteractive(interactive: Boolean): Boolean {
        val payload = PayloadWriter().apply {
            writeBoolean(interactive)
        }.toByteArray()
        return callControl(OP_SET_DEVICE_INTERACTIVE, payload)?.status == STATUS_OK
    }

    fun setStockSuppressionActive(active: Boolean): Boolean {
        val payload = PayloadWriter().apply {
            writeBoolean(active)
        }.toByteArray()
        return callControl(OP_SET_STOCK_SUPPRESSION_ACTIVE, payload)?.status == STATUS_OK
    }

    fun readFile(path: String): String? {
        val payload = PayloadWriter().apply {
            writeString(path)
        }.toByteArray()
        val res = callControl(OP_READ_FILE, payload) ?: return null
        if (res.status != STATUS_OK) return null
        return PayloadReader(res.payload).readStringOrNull()
    }

    fun getSystemProperty(key: String, defaultValue: String = ""): String? {
        val payload = PayloadWriter().apply {
            writeString(key)
            writeString(defaultValue)
        }.toByteArray()
        val res = callControl(OP_GET_SYSTEM_PROP, payload) ?: return null
        if (res.status != STATUS_OK) return null
        return PayloadReader(res.payload).readStringOrNull() ?: defaultValue
    }

    fun setSystemProperty(key: String, value: String): Boolean {
        val payload = PayloadWriter().apply {
            writeString(key)
            writeString(value)
        }.toByteArray()
        return callControl(OP_SET_SYSTEM_PROP, payload)?.status == STATUS_OK
    }

    fun setBacklightPower(panelIndex: Int, blanked: Boolean): Boolean {
        val payload = PayloadWriter().apply {
            writeInt(panelIndex)
            writeBoolean(blanked)
        }.toByteArray()
        val res = callControl(OP_SET_BACKLIGHT_POWER, payload) ?: return false
        if (res.status != STATUS_OK) return false
        return PayloadReader(res.payload).readBooleanOrNull() ?: false
    }

    fun putSystemSetting(namespace: String, key: String, value: String): Boolean {
        val payload = PayloadWriter().apply {
            writeString(namespace)
            writeString(key)
            writeString(value)
        }.toByteArray()
        return callTransient(OP_PUT_SYSTEM_SETTING, payload)?.status == STATUS_OK
    }

    fun isStockAssistantActive(): Boolean? {
        val res = callTransient(OP_IS_STOCK_ASSISTANT_ACTIVE) ?: return null
        if (res.status != STATUS_OK) return null
        return PayloadReader(res.payload).readBooleanOrNull()
    }

    fun suppressStockAssistant(): Boolean? {
        val res = callTransient(OP_SUPPRESS_STOCK_ASSISTANT) ?: return null
        if (res.status != STATUS_OK) return null
        return PayloadReader(res.payload).readBooleanOrNull()
    }

    fun setStockFrozenForBroadcast(frozen: Boolean): Boolean {
        val payload = PayloadWriter().apply {
            writeBoolean(frozen)
        }.toByteArray()
        val res = callControl(OP_SET_STOCK_FROZEN_FOR_BROADCAST, payload) ?: return false
        if (res.status != STATUS_OK) return false
        return PayloadReader(res.payload).readBooleanOrNull() ?: true
    }

    fun forceStopPackage(packageName: String): Boolean {
        val payload = PayloadWriter().apply {
            writeString(packageName)
        }.toByteArray()
        return callTransient(OP_FORCE_STOP_PACKAGE, payload)?.status == STATUS_OK
    }

    fun lockScreen(): Boolean {
        return callTransient(OP_LOCK_SCREEN)?.status == STATUS_OK
    }

    fun getSurfaceFlingerFlips(): Int? {
        val res = callControl(OP_GET_SF_FLIPS) ?: return null
        if (res.status != STATUS_OK) return null
        return PayloadReader(res.payload).readIntOrNull()
    }

    fun shutdown(): Boolean {
        val ok = if (isConnected()) {
            callControl(OP_SHUTDOWN)?.status == STATUS_OK
        } else {
            callTransient(OP_SHUTDOWN)?.status == STATUS_OK
        }
        disconnect()
        return ok
    }

    private fun callControl(op: Int, payload: ByteArray = EMPTY_BYTES): RpcResponse? {
        var shouldNotifyDisconnect = false
        val result = synchronized(controlLock) {
            val transport = controlTransport ?: return@synchronized null
            try {
                val res = transactOnTransport(transport, op, payload)
                if (res == null) {
                    shouldNotifyDisconnect = connected
                    closeControlLocked(notify = false)
                }
                res
            } catch (_: Throwable) {
                shouldNotifyDisconnect = connected
                closeControlLocked(notify = false)
                null
            }
        }
        if (shouldNotifyDisconnect) {
            onDisconnectedListener?.invoke()
        }
        return result
    }

    private fun callTransient(op: Int, payload: ByteArray = EMPTY_BYTES): RpcResponse? {
        return try {
            openTransport(SLOW_RPC_TIMEOUT_MS).use { transport ->
                transactOnTransport(transport, op, payload)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun closeControlLocked(notify: Boolean) {
        val t = controlTransport
        controlTransport = null
        connected = false
        closeQuietly(t)
        if (notify) {
            onDisconnectedListener?.invoke()
        }
    }

    private fun closeQuietly(closeable: Closeable?) {
        if (closeable == null) return
        try {
            closeable.close()
        } catch (_: Throwable) {
        }
    }

    private data class RpcResponse(val status: Int, val payload: ByteArray)

    private fun transactOnTransport(
        transport: NativeSocketTransport,
        op: Int,
        payload: ByteArray
    ): RpcResponse? {
        val reqId = nextRequestId.getAndIncrement()
        val reqHeader = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(op)
            .putInt(reqId)
            .putInt(payload.size)
            .array()

        val out = transport.outputStream
        out.write(reqHeader)
        if (payload.isNotEmpty()) {
            out.write(payload)
        }
        out.flush()

        val inp = transport.inputStream
        val respHeaderBytes = readExact(inp, 12) ?: return null
        val hdrBuf = ByteBuffer.wrap(respHeaderBytes).order(ByteOrder.LITTLE_ENDIAN)
        val respReqId = hdrBuf.int
        val status = hdrBuf.int
        val respLen = hdrBuf.int
        if (respReqId != reqId || respLen < 0 || respLen > MAX_PAYLOAD_BYTES) {
            return null
        }
        val respPayload = if (respLen == 0) EMPTY_BYTES else (readExact(inp, respLen) ?: return null)
        return RpcResponse(status, respPayload)
    }

    private fun readExact(input: InputStream, count: Int): ByteArray? {
        val buf = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buf, offset, count - offset)
            if (read < 0) {
                throw EOFException("Unexpected EOF after $offset/$count bytes")
            }
            offset += read
        }
        return buf
    }

    private class PayloadWriter {
        private val out = ByteArrayOutputStream()

        fun writeBoolean(value: Boolean) {
            out.write(if (value) 1 else 0)
        }

        fun writeInt(value: Int) {
            val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
            out.write(bytes)
        }

        fun writeString(value: String) {
            val utf8 = value.toByteArray(Charsets.UTF_8)
            writeInt(utf8.size)
            if (utf8.isNotEmpty()) {
                out.write(utf8)
            }
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private class PayloadReader(bytes: ByteArray) {
        private val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        fun readBooleanOrNull(): Boolean? {
            if (buf.remaining() < 1) return null
            return buf.get().toInt() != 0
        }

        fun readIntOrNull(): Int? {
            if (buf.remaining() < 4) return null
            return buf.int
        }

        fun readStringOrNull(): String? {
            val len = readIntOrNull() ?: return null
            if (len < 0 || len > buf.remaining()) return null
            val bytes = ByteArray(len)
            buf.get(bytes)
            return String(bytes, Charsets.UTF_8)
        }
    }

    private val EMPTY_BYTES = ByteArray(0)
}
