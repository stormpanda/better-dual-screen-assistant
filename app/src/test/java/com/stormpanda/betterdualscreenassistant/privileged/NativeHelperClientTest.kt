package com.stormpanda.betterdualscreenassistant.privileged

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList

class NativeHelperClientTest {

    private data class RecordedFrame(val op: Int, val reqId: Int, val payload: ByteArray)

    private class FakeTransport(
        private val handler: (op: Int, reqId: Int, payload: ByteArray) -> Pair<Int, ByteArray>
    ) : NativeSocketTransport {
        val frames = CopyOnWriteArrayList<RecordedFrame>()
        private val pendingResp = ByteArrayOutputStream()
        private var readBuf = ByteArray(0)
        private var readPos = 0
        var closed = false
            private set

        override val outputStream: OutputStream = object : OutputStream() {
            private val writeBuf = ByteArrayOutputStream()

            override fun write(b: Int) {
                writeBuf.write(b)
            }

            override fun write(b: ByteArray, off: Int, len: Int) {
                writeBuf.write(b, off, len)
            }

            override fun flush() {
                val bytes = writeBuf.toByteArray()
                if (bytes.size < 12) return
                val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val op = bb.int
                val reqId = bb.int
                val plen = bb.int
                if (bytes.size < 12 + plen) return
                val payload = ByteArray(plen)
                bb.get(payload)
                writeBuf.reset()

                frames.add(RecordedFrame(op, reqId, payload))
                val (status, respPayload) = handler(op, reqId, payload)
                if (status == Int.MIN_VALUE) {
                    // Simulate abrupt EOF / broken socket
                    readBuf = ByteArray(0)
                    readPos = 0
                    return
                }
                val hdr = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(reqId)
                    .putInt(status)
                    .putInt(respPayload.size)
                    .array()
                pendingResp.reset()
                pendingResp.write(hdr)
                pendingResp.write(respPayload)
                readBuf = pendingResp.toByteArray()
                readPos = 0
            }
        }

        override val inputStream: InputStream = object : InputStream() {
            override fun read(): Int {
                if (readPos >= readBuf.size) return -1
                return readBuf[readPos++].toInt() and 0xff
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (readPos >= readBuf.size) return -1
                val avail = minOf(len, readBuf.size - readPos)
                System.arraycopy(readBuf, readPos, b, off, avail)
                readPos += avail
                return avail
            }
        }

        override fun close() {
            closed = true
        }
    }

    private fun leInt(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun leStr(s: String): ByteArray {
        val utf8 = s.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(4 + utf8.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(utf8.size)
            .put(utf8)
            .array()
    }

    private fun readStr(payload: ByteArray, offset: Int = 0): Pair<String, Int> {
        val bb = ByteBuffer.wrap(payload, offset, payload.size - offset).order(ByteOrder.LITTLE_ENDIAN)
        val len = bb.int
        val bytes = ByteArray(len)
        bb.get(bytes)
        return String(bytes, Charsets.UTF_8) to (offset + 4 + len)
    }

    @Before
    fun setUp() {
        NativeHelperClient.resetForTesting()
    }

    @After
    fun tearDown() {
        NativeHelperClient.resetForTesting()
    }

    @Test
    fun `connectAndRegister and fast or transient RPCs round-trip binary frames cleanly`() {
        val createdTransports = mutableListOf<FakeTransport>()
        var registeredArgs = ""
        var propSetKey = ""
        var propSetVal = ""
        var putSettingKey = ""
        var backlightBlanked = false
        var frozenArg = true

        NativeHelperClient.transportFactory = { _ ->
            FakeTransport { op, _, payload ->
                when (op) {
                    NativeHelperClient.OP_REGISTER_CLIENT -> {
                        val (appPkg, o1) = readStr(payload, 0)
                        val (stockPkg, o2) = readStr(payload, o1)
                        val replaceStock = payload[o2].toInt() != 0
                        val sysfs = payload[o2 + 1].toInt() != 0
                        val themeHint = payload[o2 + 2].toInt() != 0
                        registeredArgs = "$appPkg|$stockPkg|$replaceStock|$sysfs|$themeHint"
                        NativeHelperClient.STATUS_OK to leInt(NativeHelperClient.PROTOCOL_VERSION)
                    }
                    NativeHelperClient.OP_PING ->
                        NativeHelperClient.STATUS_OK to leInt(NativeHelperClient.PROTOCOL_VERSION)
                    NativeHelperClient.OP_READ_FILE -> {
                        val (path, _) = readStr(payload)
                        assertEquals("/sys/class/hwmon/hwmon0/temp1_input", path)
                        NativeHelperClient.STATUS_OK to leStr("42000")
                    }
                    NativeHelperClient.OP_GET_SYSTEM_PROP ->
                        NativeHelperClient.STATUS_OK to leStr("0,1")
                    NativeHelperClient.OP_SET_SYSTEM_PROP -> {
                        val (k, o1) = readStr(payload, 0)
                        val (v, _) = readStr(payload, o1)
                        propSetKey = k
                        propSetVal = v
                        NativeHelperClient.STATUS_OK to ByteArray(0)
                    }
                    NativeHelperClient.OP_SET_BACKLIGHT_POWER -> {
                        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
                        val panel = bb.int
                        backlightBlanked = bb.get().toInt() != 0
                        assertEquals(1, panel)
                        NativeHelperClient.STATUS_OK to byteArrayOf(1)
                    }
                    NativeHelperClient.OP_SET_STOCK_FROZEN_FOR_BROADCAST -> {
                        frozenArg = payload[0].toInt() != 0
                        NativeHelperClient.STATUS_OK to byteArrayOf(1)
                    }
                    NativeHelperClient.OP_IS_STOCK_ASSISTANT_ACTIVE ->
                        NativeHelperClient.STATUS_OK to byteArrayOf(0)
                    NativeHelperClient.OP_SUPPRESS_STOCK_ASSISTANT ->
                        NativeHelperClient.STATUS_OK to byteArrayOf(1)
                    NativeHelperClient.OP_PUT_SYSTEM_SETTING -> {
                        val (ns, o1) = readStr(payload, 0)
                        val (k, _) = readStr(payload, o1)
                        putSettingKey = "$ns:$k"
                        NativeHelperClient.STATUS_OK to ByteArray(0)
                    }
                    NativeHelperClient.OP_GET_SF_FLIPS ->
                        NativeHelperClient.STATUS_OK to leInt(1337)
                    else -> NativeHelperClient.STATUS_OK to ByteArray(0)
                }
            }.also { createdTransports.add(it) }
        }

        assertTrue(
            NativeHelperClient.connectAndRegister(
                appPackageName = "com.stormpanda.betterdualscreenassistant",
                stockPackageName = "com.retroidpocket.dualscreen.assistant",
                replaceStockPreferred = true,
                blankViaBacklightSysfs = true,
                osThemeActiveHint = false
            )
        )
        assertEquals(
            "com.stormpanda.betterdualscreenassistant|com.retroidpocket.dualscreen.assistant|true|true|false",
            registeredArgs
        )
        assertTrue(NativeHelperClient.isConnected())
        assertTrue(NativeHelperClient.ping())
        assertEquals("42000", NativeHelperClient.readFile("/sys/class/hwmon/hwmon0/temp1_input"))
        assertEquals("0,1", NativeHelperClient.getSystemProperty("sys.temp.disabled.touch", "0,0"))
        assertTrue(NativeHelperClient.setSystemProperty("sys.temp.disabled.touch", "1,0"))
        assertEquals("sys.temp.disabled.touch", propSetKey)
        assertEquals("1,0", propSetVal)
        assertTrue(NativeHelperClient.setBacklightPower(1, true))
        assertTrue(backlightBlanked)
        assertTrue(NativeHelperClient.setStockFrozenForBroadcast(false))
        assertFalse(frozenArg)
        assertEquals(false, NativeHelperClient.isStockAssistantActive())
        assertEquals(true, NativeHelperClient.suppressStockAssistant())
        assertTrue(NativeHelperClient.putSystemSetting("system", "dual_screen_display_mode", "2"))
        assertEquals("system:dual_screen_display_mode", putSettingKey)
        assertEquals(1337, NativeHelperClient.getSurfaceFlingerFlips())

        // Verify transient calls closed their own socket while control transport remained open
        assertFalse(createdTransports.first().closed)
        assertTrue(createdTransports.last().closed)
    }

    @Test
    fun `control RPC EOF disconnects and notifies listener cleanly`() {
        var failPing = false
        var disconnectNotified = 0
        NativeHelperClient.onDisconnectedListener = { disconnectNotified++ }
        NativeHelperClient.transportFactory = { _ ->
            FakeTransport { op, _, _ ->
                when (op) {
                    NativeHelperClient.OP_REGISTER_CLIENT ->
                        NativeHelperClient.STATUS_OK to leInt(NativeHelperClient.PROTOCOL_VERSION)
                    NativeHelperClient.OP_PING ->
                        if (failPing) (Int.MIN_VALUE to ByteArray(0))
                        else (NativeHelperClient.STATUS_OK to leInt(NativeHelperClient.PROTOCOL_VERSION))
                    else -> NativeHelperClient.STATUS_OK to ByteArray(0)
                }
            }
        }

        assertTrue(
            NativeHelperClient.connectAndRegister(
                "com.stormpanda.betterdualscreenassistant",
                "com.odin.dualscreen.assistant",
                replaceStockPreferred = true,
                blankViaBacklightSysfs = false,
                osThemeActiveHint = false
            )
        )
        assertTrue(NativeHelperClient.ping())

        failPing = true
        assertFalse(NativeHelperClient.ping())
        assertFalse(NativeHelperClient.isConnected())
        assertNull(NativeHelperClient.readFile("/proc/stat"))
        assertEquals(1, disconnectNotified)
    }
}
