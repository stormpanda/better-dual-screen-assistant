package com.stormpanda.betterdualscreenassistant.ui.statusbar

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stormpanda.betterdualscreenassistant.R
import com.stormpanda.betterdualscreenassistant.ui.theme.LocalTccColors
import com.stormpanda.betterdualscreenassistant.ui.theme.LocalTccLookSpec
import com.stormpanda.betterdualscreenassistant.ui.theme.aynDp
import com.stormpanda.betterdualscreenassistant.ui.theme.aynSp
import com.stormpanda.betterdualscreenassistant.ui.theme.supportsRetroidPixelLabelFont
import com.stormpanda.betterdualscreenassistant.ui.theme.tccDisplayTextStyle
import com.stormpanda.betterdualscreenassistant.ui.theme.tccDrawable
import com.stormpanda.betterdualscreenassistant.ui.theme.tccTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Formats network receive throughput for the status bar, suppressing tiny idle background packet
 * trickle (`< 0.5 KB/s`) so quiescent Wi-Fi keepalives do not continuously dirty and re-composite
 * the secondary 60 Hz display (which interferes with OLED static-screen detection and 120 Hz
 * top-screen game frame pacing).
 */
internal fun formatNetworkSpeedText(bytesDelta: Long, elapsedMs: Long): String {
    if (bytesDelta <= 0L || elapsedMs <= 0L) return "0.0KB/S"
    val dtSec = (elapsedMs / 1000f).coerceAtLeast(0.1f)
    val kbPerSec = (bytesDelta / 1024f) / dtSec
    return when {
        kbPerSec < 0.5f -> "0.0KB/S"
        kbPerSec >= 1000f -> String.format(Locale.US, "%.1fMB/S", kbPerSec / 1024f)
        else -> String.format(Locale.US, "%.1fKB/S", kbPerSec)
    }
}

/**
 * Replicates `StatusBar` (`status_bar.xml`) across AYN Smooth and Retroid Pixel UI looks.
 * Left: `TimeView` (tapping triggers memory cleanup just like the stock app) + optional recording badge.
 * Right: `BluetoothView`, `InternetSpeedView`, `WifiView`, and `BatteryView`.
 */
@Composable
fun StatusBarRow(
    onTimeClick: () -> Unit,
    modifier: Modifier = Modifier,
    isRecording: Boolean = false,
    recordingElapsedText: String = "",
    onStopRecordingClick: (() -> Unit)? = null,
    isMicMuted: Boolean = false
) {
    val context = LocalContext.current
    val colors = LocalTccColors.current
    val lookSpec = LocalTccLookSpec.current
    val isRetroid = lookSpec.isRetroid
    val spec = lookSpec.statusBar
    val displayStyle = tccDisplayTextStyle()
    val labelStyle = tccTextStyle()
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.getDefault()
    val statusFontSize = spec.fontSize
    val statusFontWeight = if (isRetroid) FontWeight.Normal else FontWeight.Bold

    var timeText by remember(context, activeLocale) { mutableStateOf(formatCurrentTime(context, activeLocale)) }
    val timeTextStyle = if (
        isRetroid &&
        !DateFormat.is24HourFormat(context) &&
        (!supportsRetroidPixelLabelFont(activeLocale) || timeText.any { it.code > 127 })
    ) {
        labelStyle
    } else {
        displayStyle
    }
    var batteryLevel by remember { mutableIntStateOf(100) }
    var isCharging by remember { mutableStateOf(false) }
    var wifiSignalLevel by remember { mutableIntStateOf(-1) }
    var isNetworkConnected by remember { mutableStateOf(false) }
    var netSpeedText by remember { mutableStateOf("0.0KB/S") }
    var isBluetoothConnected by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        isBluetoothConnected = withContext(Dispatchers.IO) {
            checkBluetoothConnected(context)
        }
    }

    DisposableEffect(context, activeLocale) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_TIME_TICK,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED -> {
                        timeText = formatCurrentTime(context, activeLocale)
                    }
                    Intent.ACTION_BATTERY_CHANGED -> {
                        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                        if (level >= 0 && scale > 0) {
                            batteryLevel = ((level * 100f) / scale).toInt().coerceIn(0, 100)
                        }
                        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                        isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL ||
                            plugged != 0
                    }
                    WifiManager.RSSI_CHANGED_ACTION,
                    WifiManager.NETWORK_STATE_CHANGED_ACTION,
                    WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                        wifiSignalLevel = readWifiSignalLevel(context)
                    }
                    BluetoothAdapter.ACTION_STATE_CHANGED,
                    BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED,
                    BluetoothDevice.ACTION_ACL_CONNECTED,
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        isBluetoothConnected = checkBluetoothConnected(context)
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(WifiManager.RSSI_CHANGED_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        val stickyBattery = context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        if (stickyBattery != null) {
            val level = stickyBattery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = stickyBattery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) {
                batteryLevel = ((level * 100f) / scale).toInt().coerceIn(0, 100)
            }
            val status = stickyBattery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = stickyBattery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL ||
                plugged != 0
        }
        wifiSignalLevel = readWifiSignalLevel(context)

        val cm = context.getSystemService(ConnectivityManager::class.java)
        val netCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                isNetworkConnected = true
                wifiSignalLevel = readWifiSignalLevel(context)
            }

            override fun onLost(network: Network) {
                isNetworkConnected = checkNetworkConnected(context)
                wifiSignalLevel = readWifiSignalLevel(context)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                isNetworkConnected = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                wifiSignalLevel = readWifiSignalLevel(context)
            }
        }
        isNetworkConnected = checkNetworkConnected(context)
        try {
            cm?.registerDefaultNetworkCallback(netCallback)
        } catch (_: Throwable) {
        }

        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Throwable) {
            }
            try {
                cm?.unregisterNetworkCallback(netCallback)
            } catch (_: Throwable) {
            }
        }
    }

    LaunchedEffect(isNetworkConnected) {
        if (!isNetworkConnected) return@LaunchedEffect
        var lastRx = TrafficStats.getTotalRxBytes()
        var lastTime = System.currentTimeMillis()
        while (isActive) {
            delay(2000L)
            val nowRx = TrafficStats.getTotalRxBytes()
            val nowTime = System.currentTimeMillis()
            val elapsedMs = nowTime - lastTime
            val diffBytes = (nowRx - lastRx).coerceAtLeast(0L)
            lastRx = nowRx
            lastTime = nowTime
            netSpeedText = formatNetworkSpeedText(diffBytes, elapsedMs)
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = spec.topPadding,
                bottom = spec.bottomPadding,
                start = spec.horizontalPadding,
                end = spec.horizontalPadding
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spec.itemSpacing * 0.8f)
        ) {
            Text(
                text = timeText,
                color = colors.primary,
                fontSize = statusFontSize,
                style = timeTextStyle,
                fontWeight = statusFontWeight,
                modifier = Modifier
                    .padding(horizontal = spec.timeHorizontalPadding)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onTimeClick
                    )
            )

            if (isRecording) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(if (isRetroid) 4.dp else aynDp(10f)))
                        .background(Color(0xFFE53935))
                        .then(
                            if (onStopRecordingClick != null) {
                                Modifier.clickable { onStopRecordingClick() }
                            } else {
                                Modifier
                            }
                        )
                        .padding(
                            horizontal = if (isRetroid) 8.dp else aynDp(8f),
                            vertical = if (isRetroid) 3.dp else aynDp(3f)
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isRetroid) 5.dp else aynDp(5f))
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isRetroid) 7.dp else aynDp(7f))
                            .clip(if (isRetroid) RectangleShape else CircleShape)
                            .background(Color.White)
                    )
                    Text(
                        text = recordingElapsedText.ifEmpty { "00:00" },
                        color = Color.White,
                        fontSize = spec.recordingFontSize,
                        style = displayStyle,
                        fontWeight = statusFontWeight
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spec.itemSpacing)
        ) {
            if (isMicMuted) {
                Image(
                    painter = painterResource(id = tccDrawable(R.drawable.ic_qs_mic_off)),
                    contentDescription = stringResource(R.string.status_cd_mic_muted),
                    colorFilter = ColorFilter.tint(colors.primary),
                    modifier = Modifier.size(spec.bluetoothIconSize)
                )
            }

            if (isBluetoothConnected) {
                Image(
                    painter = painterResource(id = tccDrawable(R.drawable.ic_bluetooth)),
                    contentDescription = stringResource(R.string.status_cd_bluetooth),
                    colorFilter = ColorFilter.tint(colors.primary),
                    modifier = Modifier.size(spec.bluetoothIconSize)
                )
            }

            if (isNetworkConnected) {
                Text(
                    text = netSpeedText,
                    color = colors.primary,
                    fontSize = statusFontSize,
                    style = displayStyle,
                    fontWeight = statusFontWeight
                )
            }

            if (wifiSignalLevel in 0..3) {
                val wifiRes = when (wifiSignalLevel) {
                    0 -> R.drawable.ic_status_wifi_0
                    1 -> R.drawable.ic_status_wifi_1
                    2 -> R.drawable.ic_status_wifi_2
                    else -> R.drawable.ic_status_wifi_3
                }
                Image(
                    painter = painterResource(id = tccDrawable(wifiRes)),
                    contentDescription = stringResource(R.string.status_cd_wifi),
                    colorFilter = if (isRetroid) {
                        ColorFilter.tint(colors.primary)
                    } else {
                        ColorFilter.tint(
                            color = colors.primary,
                            blendMode = if (colors.isDark) BlendMode.Modulate else BlendMode.SrcIn
                        )
                    },
                    modifier = Modifier.size(
                        width = spec.wifiWidth,
                        height = spec.wifiHeight
                    )
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                BatteryIconCanvas(
                    level = batteryLevel,
                    isCharging = isCharging,
                    useSegmentedPixelBattery = isRetroid,
                    modifier = Modifier.size(
                        width = spec.batteryWidth,
                        height = spec.batteryHeight
                    )
                )
                Spacer(modifier = Modifier.width(spec.batteryPercentGap))
                Text(
                    text = "$batteryLevel%",
                    color = colors.primary,
                    fontSize = statusFontSize,
                    style = displayStyle,
                    fontWeight = statusFontWeight
                )
            }
        }
    }
}

@Composable
private fun BatteryIconCanvas(
    level: Int,
    isCharging: Boolean,
    useSegmentedPixelBattery: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalTccColors.current
    Canvas(modifier = modifier) {
        if (useSegmentedPixelBattery) {
            val wall = (3.dp.toPx()).roundToInt().coerceAtLeast(1).toFloat()
            val nubW = (2.25.dp.toPx()).roundToInt().coerceAtLeast(1).toFloat()
            val nubH = (9.8.dp.toPx()).roundToInt().coerceAtLeast(2).toFloat()
            val bodyW = (size.width - nubW).coerceAtLeast(wall * 4f)
            val bodyH = size.height

            // Top & bottom horizontal walls (inset by `wall` on left & right for 1-step pixel corner cut)
            drawRect(
                color = colors.primary,
                topLeft = Offset(wall, 0f),
                size = Size((bodyW - wall * 2f).coerceAtLeast(0f), wall)
            )
            drawRect(
                color = colors.primary,
                topLeft = Offset(wall, bodyH - wall),
                size = Size((bodyW - wall * 2f).coerceAtLeast(0f), wall)
            )
            // Left & right vertical walls
            drawRect(
                color = colors.primary,
                topLeft = Offset(0f, wall),
                size = Size(wall, (bodyH - wall * 2f).coerceAtLeast(0f))
            )
            drawRect(
                color = colors.primary,
                topLeft = Offset(bodyW - wall, wall),
                size = Size(wall, (bodyH - wall * 2f).coerceAtLeast(0f))
            )
            // Right-side positive terminal nub
            drawRect(
                color = colors.primary,
                topLeft = Offset(bodyW, ((bodyH - nubH) * 0.5f).roundToInt().toFloat()),
                size = Size(nubW, nubH)
            )

            // 4 vertical pixel bars filling left-to-right
            val clamped = level.coerceIn(0, 100)
            val activeBars = when {
                clamped <= 0 -> 0
                clamped < 30 -> 1
                clamped < 55 -> 2
                clamped < 80 -> 3
                else -> 4
            }
            val barColor = when {
                isCharging && clamped < 100 -> colors.lightning
                clamped <= 20 -> colors.error
                else -> colors.primary
            }
            val innerPadX = (4.5.dp.toPx()).roundToInt().toFloat()
            val innerPadY = (3.dp.toPx()).roundToInt().toFloat()
            val availW = (bodyW - wall * 2f - innerPadX * 2f).coerceAtLeast(0f)
            val barGap = (3.dp.toPx()).roundToInt().toFloat()
            val barW = ((availW - barGap * 3f) / 4f).coerceAtLeast(1f)
            val barH = (bodyH - wall * 2f - innerPadY * 2f).coerceAtLeast(1f)
            val barTop = wall + innerPadY
            val startX = wall + innerPadX
            for (i in 0 until activeBars) {
                drawRect(
                    color = barColor,
                    topLeft = Offset(startX + i * (barW + barGap), barTop),
                    size = Size(barW, barH)
                )
            }
            return@Canvas
        }

        val strokeW = size.height * 0.10f
        val nubWidth = size.width * 0.07f
        val nubHeight = size.height * 0.45f
        val bodyLeft = nubWidth + strokeW * 0.5f
        val bodyWidth = size.width - bodyLeft - strokeW * 0.5f
        val bodyHeight = size.height * 0.86f
        val top = (size.height - bodyHeight) / 2f
        val corner = CornerRadius(2f, 2f)

        // Left nub
        drawRoundRect(
            color = colors.primary,
            topLeft = Offset(0f, (size.height - nubHeight) / 2f),
            size = Size(nubWidth, nubHeight),
            cornerRadius = corner
        )

        // Body outline
        drawRoundRect(
            color = colors.primary,
            topLeft = Offset(bodyLeft, top),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = corner,
            style = Stroke(width = strokeW)
        )

        // Fill (anchored to the right of the body, matching 90° clockwise rotation of bottom-up fill)
        val pad = strokeW * 1.4f
        val maxFillW = (bodyWidth - pad * 2f).coerceAtLeast(0f)
        val fillW = maxFillW * (level.coerceIn(0, 100) / 100f)
        val fillColor = if (level > 50) {
            colors.secondary
        } else {
            lerp(colors.secondary, colors.error, ((50 - level) / 50f).coerceIn(0f, 1f))
        }
        if (fillW > 0f) {
            drawRect(
                color = fillColor,
                topLeft = Offset(bodyLeft + bodyWidth - pad - fillW, top + pad),
                size = Size(fillW, (bodyHeight - pad * 2f).coerceAtLeast(0f))
            )
        }

        // Lightning bolt in colors.lightning (accent in Megingiard themes, green in Stock)
        if (isCharging) {
            val cx = bodyLeft + bodyWidth / 2f
            val cy = size.height / 2f
            val boltW = bodyWidth * 0.70f
            val boltH = bodyHeight * 0.65f
            val boltPath = Path().apply {
                moveTo(cx + boltW * 0.35f, cy - boltH * 0.25f)
                lineTo(cx, cy - boltH * 0.05f)
                lineTo(cx, cy - boltH * 0.35f)
                lineTo(cx - boltW * 0.35f, cy + boltH * 0.25f)
                lineTo(cx, cy + boltH * 0.05f)
                lineTo(cx, cy + boltH * 0.35f)
                close()
            }
            drawPath(path = boltPath, color = colors.lightning)
        }
    }
}

private fun formatCurrentTime(context: Context, locale: Locale): String {
    val is24 = DateFormat.is24HourFormat(context)
    val pattern = if (is24) "HH:mm" else "h:mm a"
    return SimpleDateFormat(pattern, locale).format(Date())
}

private fun readWifiSignalLevel(context: Context): Int {
    return try {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
        if (wm == null || !wm.isWifiEnabled) return -1
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val active = cm?.activeNetwork ?: return -1
        val caps = cm.getNetworkCapabilities(active) ?: return -1
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return -1
        val wifiInfo = (caps.transportInfo as? WifiInfo) ?: @Suppress("DEPRECATION") wm.connectionInfo
        val rssi = wifiInfo?.rssi ?: return -1
        if (rssi <= -127) return -1
        wm.calculateSignalLevel(rssi).coerceIn(0, 3)
    } catch (_: Throwable) {
        -1
    }
}

private fun checkNetworkConnected(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Throwable) {
        false
    }
}

@SuppressLint("MissingPermission")
private fun checkBluetoothConnected(context: Context): Boolean {
    return try {
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val bm = context.getSystemService(BluetoothManager::class.java) ?: return false
        val adapter = bm.adapter ?: return false
        if (adapter.state != BluetoothAdapter.STATE_ON) return false
        val profiles = intArrayOf(
            BluetoothProfile.HEADSET,
            BluetoothProfile.A2DP,
            BluetoothProfile.GATT,
            4 // HID_DEVICE / INPUT_DEVICE
        )
        profiles.any { profile ->
            try {
                adapter.getProfileConnectionState(profile) == BluetoothAdapter.STATE_CONNECTED
            } catch (_: Throwable) {
                false
            }
        }
    } catch (_: Throwable) {
        false
    }
}
