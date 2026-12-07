package com.stormpanda.betterdualscreenassistant.ui.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.stormpanda.betterdualscreenassistant.R
import com.stormpanda.betterdualscreenassistant.system.DeviceProfile
import com.stormpanda.betterdualscreenassistant.system.QuickSettingTileId
import com.stormpanda.betterdualscreenassistant.ui.components.PixelCornerCutShape
import com.stormpanda.betterdualscreenassistant.ui.components.PixelNotchedShape
import com.stormpanda.betterdualscreenassistant.ui.overlay.formatCpuTemperature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TccThemeAndOverlayFormatTest {

    @Test
    fun `AppThemeOption fromId resolves all theme options including legacy ID 2`() {
        assertEquals(AppThemeOption.STOCK_SYSTEM, AppThemeOption.fromId(1))
        assertEquals(AppThemeOption.STOCK_DARK, AppThemeOption.fromId(2)) // legacy mapping
        assertEquals(AppThemeOption.STOCK_LIGHT, AppThemeOption.fromId(3))
        assertEquals(AppThemeOption.STOCK_DARK, AppThemeOption.fromId(4))
        assertEquals(AppThemeOption.SYNC_MEGINGIARD, AppThemeOption.fromId(100))
        assertEquals(AppThemeOption.MEGINGIARD_DARK, AppThemeOption.fromId(101))
        assertEquals(AppThemeOption.MEGINGIARD_DARK_OLED, AppThemeOption.fromId(102))
        assertEquals(AppThemeOption.MEGINGIARD, AppThemeOption.fromId(103))
        assertEquals(AppThemeOption.MJOLNIR, AppThemeOption.fromId(104))
        assertEquals(AppThemeOption.VALHALLA, AppThemeOption.fromId(105))
        assertEquals(AppThemeOption.AURORA, AppThemeOption.fromId(106))
        assertEquals(AppThemeOption.RETRO_PHOSPHOR, AppThemeOption.fromId(107))
        assertEquals(AppThemeOption.ROYAL_ASGARD, AppThemeOption.fromId(108))
        assertEquals(AppThemeOption.NIFLHEIM, AppThemeOption.fromId(109))
        assertEquals(AppThemeOption.STOCK_DARK, AppThemeOption.fromId(999))
    }

    @Test
    fun `AppThemeOption fromMegingiardIpcName resolves all IPC names and falls back to MEGINGIARD`() {
        assertEquals(AppThemeOption.MEGINGIARD_DARK, AppThemeOption.fromMegingiardIpcName("DARK"))
        assertEquals(AppThemeOption.MEGINGIARD_DARK_OLED, AppThemeOption.fromMegingiardIpcName("DARK_OLED"))
        assertEquals(AppThemeOption.MEGINGIARD, AppThemeOption.fromMegingiardIpcName("MEGINGIARD"))
        assertEquals(AppThemeOption.MJOLNIR, AppThemeOption.fromMegingiardIpcName("MJOLNIR"))
        assertEquals(AppThemeOption.VALHALLA, AppThemeOption.fromMegingiardIpcName("VALHALLA"))
        assertEquals(AppThemeOption.AURORA, AppThemeOption.fromMegingiardIpcName("AURORA"))
        assertEquals(AppThemeOption.RETRO_PHOSPHOR, AppThemeOption.fromMegingiardIpcName("RETRO_PHOSPHOR"))
        assertEquals(AppThemeOption.ROYAL_ASGARD, AppThemeOption.fromMegingiardIpcName("ROYAL_ASGARD"))
        assertEquals(AppThemeOption.NIFLHEIM, AppThemeOption.fromMegingiardIpcName("NIFLHEIM"))
        assertEquals(AppThemeOption.MEGINGIARD, AppThemeOption.fromMegingiardIpcName(null))
        assertEquals(AppThemeOption.MEGINGIARD, AppThemeOption.fromMegingiardIpcName("UNKNOWN"))
    }

    @Test
    fun `contrastingContentColor returns dark text for bright colors and white text for dark colors`() {
        assertEquals(Color(0xFF121212), Color.White.contrastingContentColor())
        assertEquals(Color(0xFF121212), Color(0xFFFFFF00).contrastingContentColor())
        assertEquals(Color.White, Color.Black.contrastingContentColor())
        assertEquals(Color.White, Color(0xFF102040).contrastingContentColor())
    }

    @Test
    fun `resolveTccPalette resolves Stock System Light Dark Sync and all Megingiard themes`() {
        // Stock System follows systemDark
        val sysLight = resolveTccPalette(AppThemeOption.STOCK_SYSTEM, systemDark = false)
        assertFalse(sysLight.isDark)
        assertEquals(LightTccPalette.panelBackground, sysLight.panelBackground)

        val sysDark = resolveTccPalette(AppThemeOption.STOCK_SYSTEM, systemDark = true)
        assertTrue(sysDark.isDark)
        assertEquals(PureBlackTccPalette.panelBackground, sysDark.panelBackground)

        // Megingiard Dark with custom accent override
        val customAccent = 0xFFFF5500.toInt()
        val megingiardDarkCustom = resolveTccPalette(
            option = AppThemeOption.MEGINGIARD_DARK,
            systemDark = true,
            customAccentArgb = customAccent
        )
        assertTrue(megingiardDarkCustom.isDark)
        assertTrue(megingiardDarkCustom.isMegingiardStyle)
        assertEquals(Color(customAccent), megingiardDarkCustom.accent)

        // Sync Megingiard delegates to syncedOption & syncedAccentArgb
        val syncedAccent = 0xFF00E5FF.toInt()
        val syncedPalette = resolveTccPalette(
            option = AppThemeOption.SYNC_MEGINGIARD,
            systemDark = false,
            customAccentArgb = DEFAULT_MEGINGIARD_ACCENT_ARGB,
            syncedOption = AppThemeOption.MEGINGIARD_DARK_OLED,
            syncedAccentArgb = syncedAccent
        )
        assertTrue(syncedPalette.isDark)
        assertEquals(Color(syncedAccent), syncedPalette.accent)

        // Verify all remaining options resolve cleanly with opaque surface and content colors
        for (opt in AppThemeOption.entries) {
            val resolved = resolveTccPalette(opt, systemDark = true)
            assertEquals("primaryBackground alpha for $opt", 1f, resolved.primaryBackground.alpha, 0.001f)
            assertEquals("panelBackground alpha for $opt", 1f, resolved.panelBackground.alpha, 0.001f)
            assertEquals("panelBackgroundSelected alpha for $opt", 1f, resolved.panelBackgroundSelected.alpha, 0.001f)
            assertEquals("primary alpha for $opt", 1f, resolved.primary.alpha, 0.001f)
            assertEquals("secondary alpha for $opt", 1f, resolved.secondary.alpha, 0.001f)
            assertEquals("tertiary alpha for $opt", 1f, resolved.tertiary.alpha, 0.001f)
            assertEquals("fourth alpha for $opt", 1f, resolved.fourth.alpha, 0.001f)
            assertEquals("fifth alpha for $opt", 1f, resolved.fifth.alpha, 0.001f)
            assertEquals("dialogBackground alpha for $opt", 1f, resolved.dialogBackground.alpha, 0.001f)
        }
    }

    @Test
    fun `buildOsDynamicColorOverlayEntries generates all 65 tonal and 156 Android 14 to 16 semantic color keys with opaque ARGB`() {
        val palette = resolveTccPalette(AppThemeOption.MEGINGIARD_DARK, systemDark = true)
        val (keys, colors) = buildOsDynamicColorOverlayEntries(palette)

        // 5 tonal palettes * 13 steps (65) + 156 Android 14-16 semantic dynamic tokens = 221 entries
        assertEquals(221, keys.size)
        assertEquals(221, colors.size)
        assertEquals(221, keys.toSet().size)

        // Tonal keys (Android 12-13+)
        assertTrue(keys.contains("android:color/system_accent1_0"))
        assertTrue(keys.contains("android:color/system_accent1_500"))
        assertTrue(keys.contains("android:color/system_accent2_500"))
        assertTrue(keys.contains("android:color/system_accent3_500"))
        assertTrue(keys.contains("android:color/system_neutral1_900"))
        assertTrue(keys.contains("android:color/system_neutral2_800"))

        // Semantic keys (Android 14-16 com.android.systemui:dynamic)
        assertTrue(keys.contains("android:color/system_primary_dark"))
        assertTrue(keys.contains("android:color/system_primary_container_dark"))
        assertTrue(keys.contains("android:color/system_surface_dark"))
        assertTrue(keys.contains("android:color/system_surface_container_dark"))
        assertTrue(keys.contains("android:color/system_surface_container_high_dark"))
        assertTrue(keys.contains("android:color/system_shade_active_dark"))
        assertTrue(keys.contains("android:color/system_on_shade_active_dark"))
        assertTrue(keys.contains("android:color/system_shade_inactive_dark"))
        assertTrue(keys.contains("android:color/system_under_surface_dark"))
        assertTrue(keys.contains("android:color/system_inverse_surface_dark"))
        assertTrue(keys.contains("android:color/system_surface_tint_dark"))

        for (color in colors) {
            assertEquals(0xFF, (color ushr 24) and 0xFF)
        }
    }

    @Test
    fun `formatRingValue formats telemetry numbers within 5 characters according to magnitude`() {
        val clazz = Class.forName("com.stormpanda.betterdualscreenassistant.ui.overlay.AssistantOverlayScreenKt")
        val method = clazz.getDeclaredMethod("formatRingValue", Float::class.javaPrimitiveType).apply {
            isAccessible = true
        }

        assertEquals("0", method.invoke(null, 0.0f))
        assertEquals("0", method.invoke(null, 0.005f))
        assertEquals("3.45", method.invoke(null, 3.45f))
        assertEquals("45.6", method.invoke(null, 45.6f))
        assertEquals("100", method.invoke(null, 100.0f))
        assertEquals("768", method.invoke(null, 768.4f))
    }

    @Test
    fun `formatCpuTemperature formats Celsius by default and converts accurately to Fahrenheit`() {
        assertEquals("0℃", formatCpuTemperature(0f, useFahrenheit = false))
        assertEquals("32℉", formatCpuTemperature(0f, useFahrenheit = true))

        assertEquals("56℃", formatCpuTemperature(56f, useFahrenheit = false))
        assertEquals("133℉", formatCpuTemperature(56f, useFahrenheit = true))

        assertEquals("44℃", formatCpuTemperature(44.4f, useFahrenheit = false))
        assertEquals("112℉", formatCpuTemperature(44.4f, useFahrenheit = true))

        assertEquals("100℃", formatCpuTemperature(100f, useFahrenheit = false))
        assertEquals("212℉", formatCpuTemperature(100f, useFahrenheit = true))
    }

    @Test
    fun `TccUiLookPreference resolves Auto per DeviceProfile and works orthogonally with all themes`() {
        assertEquals(TccUiLookPreference.AUTO, TccUiLookPreference.fromId(0))
        assertEquals(TccUiLookPreference.AYN, TccUiLookPreference.fromId(1))
        assertEquals(TccUiLookPreference.RETROID, TccUiLookPreference.fromId(2))
        assertEquals(TccUiLookPreference.AUTO, TccUiLookPreference.fromId(999))

        assertEquals(TccUiLook.AYN, TccUiLookPreference.AUTO.resolve(DeviceProfile.AYN_THOR))
        assertEquals(TccUiLook.RETROID, TccUiLookPreference.AUTO.resolve(DeviceProfile.RETROID_POCKET_DUO))
        assertEquals(TccUiLook.AYN, TccUiLookPreference.AYN.resolve(DeviceProfile.RETROID_POCKET_DUO))
        assertEquals(TccUiLook.RETROID, TccUiLookPreference.RETROID.resolve(DeviceProfile.AYN_THOR))

        assertEquals("Auto (AYN Smooth)", TccUiLookPreference.AUTO.displayNameFor(DeviceProfile.AYN_THOR))
        assertEquals("Auto (Retroid Pixel)", TccUiLookPreference.AUTO.displayNameFor(DeviceProfile.RETROID_POCKET_DUO))

        assertTrue(RetroidPixelTealSwatch in MegingiardAccentPresets)
        assertTrue(RetroidPixelOrangeSwatch in MegingiardAccentPresets)

        // Stock Dark & Light switch between AYN and Retroid Pixel palettes based on uiLook
        val aynStockDark = resolveTccPalette(
            option = AppThemeOption.STOCK_DARK,
            systemDark = true,
            uiLook = TccUiLook.AYN
        )
        val retroidStockDark = resolveTccPalette(
            option = AppThemeOption.STOCK_DARK,
            systemDark = true,
            uiLook = TccUiLook.RETROID
        )
        assertEquals(PureBlackTccPalette, aynStockDark)
        assertEquals(RpPixelPureBlackTccPalette, retroidStockDark)
        assertEquals(Color(0xFF141414), retroidStockDark.primaryBackground)
        assertEquals(Color.Black, retroidStockDark.panelBackground)
        assertEquals(Color(0xFFFF760A), retroidStockDark.accent)
        assertEquals(Color.Black, retroidStockDark.retroidContentOnAccent())

        val retroidStockLight = resolveTccPalette(
            option = AppThemeOption.STOCK_LIGHT,
            systemDark = false,
            uiLook = TccUiLook.RETROID
        )
        assertEquals(RpPixelLightTccPalette, retroidStockLight)
        assertEquals(Color(0xFFFF760A), retroidStockLight.accent)
        assertEquals(Color.Black, retroidStockLight.retroidContentOnAccent())

        // retroidContentOnAccent adapts contrast for dark vs bright Megingiard accents
        val darkCrimsonMegingiard = resolveTccPalette(
            option = AppThemeOption.MEGINGIARD_DARK,
            systemDark = true,
            customAccentArgb = 0xFFD50000.toInt(),
            uiLook = TccUiLook.RETROID
        )
        assertEquals(Color.White, darkCrimsonMegingiard.retroidContentOnAccent())

        val orangeMegingiard = resolveTccPalette(
            option = AppThemeOption.MEGINGIARD_DARK,
            systemDark = true,
            customAccentArgb = 0xFFFF760A.toInt(),
            uiLook = TccUiLook.RETROID
        )
        assertEquals(Color.Black, orangeMegingiard.retroidContentOnAccent())

        // Every AppThemeOption palette resolves cleanly regardless of UI Look (AYN or RETROID)
        for (look in TccUiLook.entries) {
            for (option in AppThemeOption.entries) {
                val palette = resolveTccPalette(
                    option = option,
                    systemDark = true,
                    customAccentArgb = RetroidPixelTealSwatch.toArgb(),
                    uiLook = look
                )
                assertNotNull("$look x $option must produce valid palette", palette)
                assertTrue(palette.panelBackground.alpha > 0f)
            }
        }
    }

    @Test
    fun `retroidPixelDrawableOrNull maps all quick setting navigation and status icons to rp_ic resources`() {
        for (tile in QuickSettingTileId.entries) {
            val mapped = retroidPixelDrawableOrNull(tile.iconRes)
            assertNotNull("Missing rp_ic_* mapping for ${tile.name}", mapped)
            assertNotEquals(tile.iconRes, mapped)
        }

        val additionalIcons = listOf(
            R.drawable.ic_screen_control,
            R.drawable.ic_task_manage,
            R.drawable.ic_system_set,
            R.drawable.ic_nav_edit,
            R.drawable.ic_qs_swap_screens,
            R.drawable.ic_dual_screen_display,
            R.drawable.ic_just_screen_above,
            R.drawable.ic_just_screen_below,
            R.drawable.ic_fan_quiet_mode,
            R.drawable.ic_fan_smart_mode,
            R.drawable.ic_fan_sport_mode,
            R.drawable.ic_fan_custom_mode,
            R.drawable.ic_fan_custom_progress,
            R.drawable.ic_qs_system_theme,
            R.drawable.ic_qs_light_theme,
            R.drawable.ic_qs_dark_theme,
            R.drawable.ic_ban_on_use,
            R.drawable.ic_brightness_0,
            R.drawable.ic_brightness_1,
            R.drawable.ic_brightness_2,
            R.drawable.ic_volume_0,
            R.drawable.ic_volume_1,
            R.drawable.ic_volume_2,
            R.drawable.ic_volume_3,
            R.drawable.ic_status_wifi_0,
            R.drawable.ic_status_wifi_1,
            R.drawable.ic_status_wifi_2,
            R.drawable.ic_status_wifi_3,
            R.drawable.ic_temp,
            R.drawable.ic_fan_normal,
            R.drawable.ic_tip
        )
        for (resId in additionalIcons) {
            val mapped = retroidPixelDrawableOrNull(resId)
            assertNotNull("Expected rp_ic_* mapping for resId=$resId", mapped)
            assertNotEquals(resId, mapped)
        }
    }

    @Test
    fun `PixelNotchedShape and PixelCornerCutShape build pixel outlines and fall back to rectangle when zero`() {
        val density = Density(1.33125f)
        val notchedOutline = PixelNotchedShape(9.dp).createOutline(
            size = Size(120f, 80f),
            layoutDirection = LayoutDirection.Ltr,
            density = density
        )
        assertTrue(notchedOutline is Outline.Generic)

        val zeroOutline = PixelNotchedShape(0.dp).createOutline(
            size = Size(120f, 80f),
            layoutDirection = LayoutDirection.Ltr,
            density = density
        )
        assertTrue(zeroOutline is Outline.Rectangle)

        val cutOutline = PixelCornerCutShape(9.dp).createOutline(
            size = Size(70f, 70f),
            layoutDirection = LayoutDirection.Ltr,
            density = density
        )
        assertTrue(cutOutline is Outline.Generic)

        val zeroCutOutline = PixelCornerCutShape(0.dp).createOutline(
            size = Size(70f, 70f),
            layoutDirection = LayoutDirection.Ltr,
            density = density
        )
        assertTrue(zeroCutOutline is Outline.Rectangle)
    }

    @Test
    fun `computeOverlayNormalizedDensity and LookSpecs preserve exact native pixels and scale cross-device proportionally`() {
        val thorDensity = computeOverlayNormalizedDensity(widthPx = 1240, heightPx = 1080)
        val duoDensity = computeOverlayNormalizedDensity(widthPx = 1280, heightPx = 960)
        val future720pDensity = computeOverlayNormalizedDensity(widthPx = 1280, heightPx = 720)

        assertEquals(1.5f, thorDensity, 0.0001f)
        assertEquals(4f / 3f, duoDensity, 0.0001f)
        assertEquals(1.0f, future720pDensity, 0.0001f)
        assertEquals(1.5f, computeOverlayNormalizedDensity(widthPx = 0, heightPx = 0, fallbackDensity = 1.5f), 0.0001f)

        // 1. Thor + AYN Look: exact bit-for-bit pixel match with stock 369 dpi (2.30625x)
        val rawThorStockDensity = 369f / 160f
        assertEquals(
            50.5f * rawThorStockDensity,
            AynLookSpec.tile.modeTileSize.value * thorDensity,
            0.001f
        )
        assertEquals(
            15f * rawThorStockDensity,
            AynLookSpec.statusBar.fontSize.value * thorDensity,
            0.001f
        )
        assertEquals(
            46f * rawThorStockDensity,
            AynLookSpec.dialog.rowHeight.value * thorDensity,
            0.001f
        )

        // 2. Duo + Retroid Look: exact pixel match with calibrated 1280x960 stock assistant
        assertEquals(90f, RetroidLookSpec.tile.modeTileSize.value * duoDensity, 0.01f)
        assertEquals(70f, RetroidLookSpec.tile.qsTileSize.value * duoDensity, 0.01f)
        assertEquals(101.333f, RetroidLookSpec.dialog.rowHeight.value * duoDensity, 0.01f)

        // 3. Cross-device height proportionality (960 / 1080 on Duo+AYN, 1080 / 960 on Thor+Retroid)
        assertEquals(
            (AynLookSpec.tile.modeTileSize.value * thorDensity) * (960f / 1080f),
            AynLookSpec.tile.modeTileSize.value * duoDensity,
            0.01f
        )
        assertEquals(
            (RetroidLookSpec.tile.modeTileSize.value * duoDensity) * (1080f / 960f),
            RetroidLookSpec.tile.modeTileSize.value * thorDensity,
            0.01f
        )

        // 4. Aspect-ratio interpolation and responsive dialog width clamping across display shapes
        val thorMetrics = OverlayViewportMetrics(
            widthPx = 1240,
            heightPx = 1080,
            normalizedDensity = thorDensity,
            widthDp = (1240f / thorDensity).dp,
            heightDp = 720.dp,
            aspectRatio = 1240f / 1080f
        )
        val duoMetrics = OverlayViewportMetrics(
            widthPx = 1280,
            heightPx = 960,
            normalizedDensity = duoDensity,
            widthDp = 960.dp,
            heightDp = 720.dp,
            aspectRatio = 1280f / 960f
        )
        val squareMetrics = OverlayViewportMetrics(
            widthPx = 1080,
            heightPx = 1080,
            normalizedDensity = 1.5f,
            widthDp = 720.dp,
            heightDp = 720.dp,
            aspectRatio = 1.0f
        )

        assertEquals(0f, thorMetrics.aspectFraction(), 0.001f)
        assertEquals(1f, duoMetrics.aspectFraction(), 0.001f)
        assertEquals(0f, squareMetrics.aspectFraction(), 0.001f)

        // Retroid dialog keeps full 528dp width on both Duo (960dp) and Thor (826.7dp), clamping on 1:1 (720dp)
        assertEquals(
            528f,
            resolveResponsiveDialogWidthDp(528.dp, duoMetrics.widthDp, 0.72f).value,
            0.01f
        )
        assertEquals(
            528f,
            resolveResponsiveDialogWidthDp(528.dp, thorMetrics.widthDp, 0.72f).value,
            0.01f
        )
        assertEquals(
            720f * 0.72f,
            resolveResponsiveDialogWidthDp(528.dp, squareMetrics.widthDp, 0.72f).value,
            0.01f
        )

        assertEquals(AynLookSpec, lookSpecFor(TccUiLook.AYN))
        assertEquals(AynLookSpec, lookSpecFor(TccUiLook.AYN, retroidReadabilityBoost = true))
        assertEquals(RetroidLookSpec, lookSpecFor(TccUiLook.RETROID))
        assertEquals(RetroidLookSpec, lookSpecFor(TccUiLook.RETROID, retroidReadabilityBoost = false))
        assertEquals(RetroidReadableLookSpec, lookSpecFor(TccUiLook.RETROID, retroidReadabilityBoost = true))

        // 5. RetroidReadableLookSpec boosts font sizes and widens tight containers over stock RetroidLookSpec
        assertTrue(RetroidReadableLookSpec.retroidReadabilityBoost)
        assertFalse(RetroidLookSpec.retroidReadabilityBoost)
        assertTrue(RetroidReadableLookSpec.statusBar.fontSize.value > RetroidLookSpec.statusBar.fontSize.value)
        assertTrue(RetroidReadableLookSpec.tile.modeLabelFontSize.value > RetroidLookSpec.tile.modeLabelFontSize.value)
        assertTrue(RetroidReadableLookSpec.tile.qsLabelFontSize.value > RetroidLookSpec.tile.qsLabelFontSize.value)
        assertTrue(RetroidReadableLookSpec.slider.labelFontSize.value > RetroidLookSpec.slider.labelFontSize.value)
        assertTrue(RetroidReadableLookSpec.slider.labelWidth.value > RetroidLookSpec.slider.labelWidth.value)
        assertTrue(RetroidReadableLookSpec.settingsTab.fpsBadgeFontSize.value > RetroidLookSpec.settingsTab.fpsBadgeFontSize.value)
        assertTrue(RetroidReadableLookSpec.settingsTab.tempFanValueScale > RetroidLookSpec.settingsTab.tempFanValueScale)
        assertTrue(RetroidReadableLookSpec.settingsTab.ringValueScale > RetroidLookSpec.settingsTab.ringValueScale)
        assertTrue(RetroidReadableLookSpec.dialog.optionFontSize.value > RetroidLookSpec.dialog.optionFontSize.value)
        assertTrue(RetroidReadableLookSpec.dialog.toggleFontSize.value > RetroidLookSpec.dialog.toggleFontSize.value)

        // 6. Mode card margins and vertical mode tile centering
        assertEquals(
            RetroidLookSpec.modeTab.cardHalfGap.value * 2f,
            RetroidLookSpec.modeTab.middleGap.value,
            0.01f
        )
        assertEquals(0f, RetroidLookSpec.modeTab.lowerRowBottomPadding.value, 0.01f)
        assertEquals(0f, RetroidLookSpec.tile.modeLabelTopGap.value, 0.01f)
        assertEquals(0f, RetroidReadableLookSpec.tile.modeLabelTopGap.value, 0.01f)

        // 7. Viewport resolution keeps Retroid Pocket Duo (4:3) 100% unchanged while adapting narrow AYN Thor (~8:7)
        val duoResolved = RetroidReadableLookSpec.resolveForViewport(duoMetrics)
        assertEquals(RetroidReadableLookSpec, duoResolved)

        val thorResolved = RetroidReadableLookSpec.resolveForViewport(thorMetrics)
        assertTrue(thorResolved.tile.qsLabelFontSize.value < RetroidReadableLookSpec.tile.qsLabelFontSize.value)
        assertTrue(thorResolved.tile.qsLabelFontSize.value > RetroidLookSpec.tile.qsLabelFontSize.value)
        assertTrue(thorResolved.tile.modeLabelFontSize.value < RetroidReadableLookSpec.tile.modeLabelFontSize.value)
        assertTrue(thorResolved.tile.modeLabelFontSize.value > RetroidLookSpec.tile.modeLabelFontSize.value)
        assertTrue(thorResolved.slider.labelFontSize.value < RetroidReadableLookSpec.slider.labelFontSize.value)
        assertTrue(thorResolved.slider.labelFontSize.value > RetroidLookSpec.slider.labelFontSize.value)
    }

    @Test
    fun `buildOsDynamicColorOverlayEntries preserves full accent saturation without whitening and computes contrasting onShadeActive`() {
        val darkAndMediumAccents = listOf(
            0xFFCC0000.toInt(), // Megingiard Crimson
            0xFF3F51B5.toInt(), // Deep Indigo (< 0.12 luminance)
            0xFFFF760A.toInt(), // Retroid Pixel Orange (~0.249 luminance)
            0xFF26A69A.toInt()  // Teal (~0.304 luminance)
        )
        val saturatedKeys = listOf(
            "android:color/system_shade_active_dark",
            "android:color/system_shade_active_light",
            "android:color/system_primary_fixed",
            "android:color/system_primary_dark",
            "android:color/system_control_activated_dark",
            "android:color/system_accent1_100",
            "android:color/system_accent1_200"
        )

        for (accentArgb in darkAndMediumAccents) {
            val palette = resolveTccPalette(
                option = AppThemeOption.MEGINGIARD_DARK,
                systemDark = true,
                customAccentArgb = accentArgb
            )
            val (keys, values) = buildOsDynamicColorOverlayEntries(palette)
            val map = keys.indices.associate { keys[it] to values[it] }
            for (key in saturatedKeys) {
                assertEquals(
                    "Expected un-whitened saturated accent for $key (${Integer.toHexString(accentArgb)})",
                    accentArgb,
                    map[key]
                )
            }
            assertEquals(Color.White.toArgb(), map["android:color/system_on_shade_active_dark"])
        }

        // Bright high-luminance accent still preserves 100% saturation while flipping onShadeActive to dark text
        val brightCyanArgb = 0xFF00E5FF.toInt()
        val cyanPalette = resolveTccPalette(
            option = AppThemeOption.MEGINGIARD_DARK_OLED,
            systemDark = true,
            customAccentArgb = brightCyanArgb
        )
        val (cyanKeys, cyanValues) = buildOsDynamicColorOverlayEntries(cyanPalette)
        val cyanMap = cyanKeys.indices.associate { cyanKeys[it] to cyanValues[it] }
        for (key in saturatedKeys) {
            assertEquals(brightCyanArgb, cyanMap[key])
        }
        assertEquals(Color.Black.toArgb(), cyanMap["android:color/system_on_shade_active_dark"])
    }

    @Test
    fun `Niflheim Dusk palette uses dark contrasting content colors on overlay and OS dynamic tokens`() {
        val palette = resolveTccPalette(AppThemeOption.NIFLHEIM, systemDark = true)
        assertEquals(Color(0xFFC6A0F6), palette.accent)
        assertEquals(Color(0xFF181926), palette.onAccent)
        assertEquals(Color(0xFF181926), palette.onError)
        assertEquals(Color.Black, palette.retroidContentOnAccent())

        val (keys, values) = buildOsDynamicColorOverlayEntries(palette)
        val map = keys.indices.associate { keys[it] to values[it] }
        val onShadeActive = Color(map.getValue("android:color/system_on_shade_active_dark"))
        val onPrimaryDark = Color(map.getValue("android:color/system_on_primary_dark"))
        val onSecondaryDark = Color(map.getValue("android:color/system_on_secondary_dark"))
        val onTertiaryDark = Color(map.getValue("android:color/system_on_tertiary_dark"))
        val onErrorDark = Color(map.getValue("android:color/system_on_error_dark"))

        assertNotEquals(Color.White, onShadeActive)
        assertNotEquals(Color.White, onPrimaryDark)
        assertNotEquals(Color.White, onSecondaryDark)
        assertNotEquals(Color.White, onTertiaryDark)
        assertEquals(Color(0xFF181926), onErrorDark)
        assertTrue(onShadeActive.luminance() < 0.2f)
        assertTrue(onPrimaryDark.luminance() < 0.2f)
        assertTrue(onSecondaryDark.luminance() < 0.2f)
        assertTrue(onTertiaryDark.luminance() < 0.2f)
        assertTrue(onErrorDark.luminance() < 0.2f)
    }

    @Test
    fun `Retro Phosphor palette aligns dark onAccent on overlay and OS dynamic tokens`() {
        val palette = resolveTccPalette(AppThemeOption.RETRO_PHOSPHOR, systemDark = true)
        assertEquals(Color(0xFF8BAC0F), palette.accent)
        assertEquals(Color(0xFF141712), palette.onAccent)
        assertEquals(Color.Black, palette.retroidContentOnAccent())

        val (keys, values) = buildOsDynamicColorOverlayEntries(palette)
        val map = keys.indices.associate { keys[it] to values[it] }
        val onShadeActive = Color(map.getValue("android:color/system_on_shade_active_dark"))
        val onPrimaryDark = Color(map.getValue("android:color/system_on_primary_dark"))

        assertNotEquals(Color.White, onShadeActive)
        assertNotEquals(Color.White, onPrimaryDark)
        assertTrue(onShadeActive.luminance() < 0.2f)
        assertTrue(onPrimaryDark.luminance() < 0.2f)
    }

    @Test
    fun `formatScreenCastTileLabel and rp_ic_qs_cast mapping handle idle connecting and active cast states`() {
        assertEquals(
            com.stormpanda.betterdualscreenassistant.R.drawable.rp_ic_qs_cast,
            retroidPixelDrawableOrNull(com.stormpanda.betterdualscreenassistant.R.drawable.ic_qs_cast)
        )

        val idle = com.stormpanda.betterdualscreenassistant.system.ScreenCastState()
        assertFalse(idle.isActiveOrConnecting)
        assertEquals(
            "Screen Cast",
            com.stormpanda.betterdualscreenassistant.ui.overlay.formatScreenCastTileLabel(idle)
        )

        val connecting = com.stormpanda.betterdualscreenassistant.system.ScreenCastState(
            isCasting = false,
            isConnecting = true,
            deviceName = "Living Room TV"
        )
        assertTrue(connecting.isActiveOrConnecting)
        assertEquals(
            "Connecting…",
            com.stormpanda.betterdualscreenassistant.ui.overlay.formatScreenCastTileLabel(connecting)
        )

        val unnamedCast = com.stormpanda.betterdualscreenassistant.system.ScreenCastState(
            isCasting = true,
            isConnecting = false,
            deviceName = ""
        )
        assertTrue(unnamedCast.isActiveOrConnecting)
        assertEquals(
            "Casting",
            com.stormpanda.betterdualscreenassistant.ui.overlay.formatScreenCastTileLabel(unnamedCast)
        )

        val namedCast = com.stormpanda.betterdualscreenassistant.system.ScreenCastState(
            isCasting = true,
            isConnecting = false,
            deviceName = "Living Room TV"
        )
        assertTrue(namedCast.isActiveOrConnecting)
        assertEquals(
            "Living Room TV",
            com.stormpanda.betterdualscreenassistant.ui.overlay.formatScreenCastTileLabel(namedCast)
        )
    }

    @Test
    fun `formatNetworkSpeedText suppresses idle keepalive trickle and formats active throughput`() {
        assertEquals(
            "0.0KB/S",
            com.stormpanda.betterdualscreenassistant.ui.statusbar.formatNetworkSpeedText(0L, 2000L)
        )
        // 500 bytes over 2s = 0.24 KB/s (< 0.5 KB/s threshold) -> stays quiet at 0.0KB/S
        assertEquals(
            "0.0KB/S",
            com.stormpanda.betterdualscreenassistant.ui.statusbar.formatNetworkSpeedText(500L, 2000L)
        )
        // 10240 bytes over 2s = 5.0 KB/s
        assertEquals(
            "5.0KB/S",
            com.stormpanda.betterdualscreenassistant.ui.statusbar.formatNetworkSpeedText(10_240L, 2000L)
        )
        // 4 MiB over 2s = 2.0 MB/S
        assertEquals(
            "2.0MB/S",
            com.stormpanda.betterdualscreenassistant.ui.statusbar.formatNetworkSpeedText(4L * 1024L * 1024L, 2000L)
        )
    }

    @Test
    fun `resolveRingUpdateAction skips micro-jitter, snaps small fluctuations, and animates large transitions`() {
        assertEquals(
            com.stormpanda.betterdualscreenassistant.ui.components.RingUpdateAction.SKIP,
            com.stormpanda.betterdualscreenassistant.ui.components.resolveRingUpdateAction(0.50f, 0.502f)
        )
        assertEquals(
            com.stormpanda.betterdualscreenassistant.ui.components.RingUpdateAction.SNAP,
            com.stormpanda.betterdualscreenassistant.ui.components.resolveRingUpdateAction(0.50f, 0.52f)
        )
        assertEquals(
            com.stormpanda.betterdualscreenassistant.ui.components.RingUpdateAction.ANIMATE,
            com.stormpanda.betterdualscreenassistant.ui.components.resolveRingUpdateAction(0f, 0.35f)
        )
        assertEquals(
            com.stormpanda.betterdualscreenassistant.ui.components.RingUpdateAction.ANIMATE,
            com.stormpanda.betterdualscreenassistant.ui.components.resolveRingUpdateAction(0.30f, 0.45f)
        )
        assertEquals(
            com.stormpanda.betterdualscreenassistant.ui.components.RingUpdateAction.SNAP,
            com.stormpanda.betterdualscreenassistant.ui.components.resolveRingUpdateAction(0.003f, 0f)
        )
    }

    @Test
    fun `formatScreenshotTileLabel formats Ask Every Time and direct target display modes`() {
        assertEquals(
            "Screenshot",
            com.stormpanda.betterdualscreenassistant.ui.overlay.formatScreenshotTileLabel(
                com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository.SCREENSHOT_TARGET_ASK
            )
        )
        assertEquals(
            "Screenshot: Top",
            com.stormpanda.betterdualscreenassistant.ui.overlay.formatScreenshotTileLabel(
                com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository.SCREENSHOT_TARGET_TOP
            )
        )
        assertEquals(
            "Screenshot: Bottom",
            com.stormpanda.betterdualscreenassistant.ui.overlay.formatScreenshotTileLabel(
                com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository.SCREENSHOT_TARGET_BOTTOM
            )
        )
        assertEquals(
            "Screenshot: Both",
            com.stormpanda.betterdualscreenassistant.ui.overlay.formatScreenshotTileLabel(
                com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository.SCREENSHOT_TARGET_BOTH
            )
        )
    }

    @Test
    fun `supportsRetroidPixelLabelFont enables pixel font for covered Latin and Cyrillic scripts and falls back for unsupported locales`() {
        val coveredLocales = listOf(
            "en", "en-US", "de-DE", "fr-FR", "es-ES", "pt-BR", "it-IT", "hu-HU", "sr-Latn",
            // Cyrillic locales covered by the bundled label font's Cyrillic glyphs
            "ru", "ru-RU", "ru-Cyrl", "ru-Cyrl-RU",
            "uk-UA", "uk-Cyrl-UA",
            "be-BY", "be-Cyrl-BY",
            "bg-BG", "bg-Cyrl-BG"
        )
        for (tag in coveredLocales) {
            assertTrue(
                "Expected pixel label font for covered locale $tag",
                supportsRetroidPixelLabelFont(java.util.Locale.forLanguageTag(tag))
            )
        }

        val fallbackLocales = listOf(
            // CJK scripts have no bundled glyph coverage
            "zh-TW", "zh-HK", "zh-Hant", "zh-CN", "zh-Hans", "ja-JP", "ko-KR",
            // Cyrillic with characters beyond the bundled subset (Macedonian Љ/Њ, Kazakh Ө/Ү/Ң, Mongolian Ө/Ү)
            "mk", "mk-MK", "mk-Cyrl-MK", "kk-KZ", "kk-Cyrl-KZ", "mn-MN",
            // Serbian: Latin diacritics (č/ć/ž/đ) are missing from the subset
            "sr", "sr-Cyrl",
            "ar-SA", "he-IL", "th-TH", "hi-IN", "el-GR",
            // Latin locales whose core diacritics are missing from the bundled pixel subset
            "pl-PL", "tr-TR", "vi-VN", "vi-Latn-VN", "cs-CZ", "sk-SK", "ro-RO"
        )
        for (tag in fallbackLocales) {
            assertFalse(
                "Expected system font fallback for locale $tag",
                supportsRetroidPixelLabelFont(java.util.Locale.forLanguageTag(tag))
            )
        }
    }

    @Test
    fun `all AppThemeOption and TccUiLookPreference entries expose valid string resources`() {
        for (option in AppThemeOption.entries) {
            assertTrue("Missing displayNameRes for $option", option.displayNameRes != 0)
            assertTrue("Missing shortTileLabelRes for $option", option.shortTileLabelRes != 0)
        }
        for (pref in TccUiLookPreference.entries) {
            assertTrue("Missing displayNameRes for $pref", pref.displayNameRes != 0)
            assertTrue("Missing shortLabelRes for $pref", pref.shortLabelRes != 0)
        }
    }

    @Test
    fun `OverlayBackdropSpec computes independent background and card opacity and maps blur percent`() {
        val opaque = OverlayBackdropSpec.fromSettings(
            transparencyPercent = 0,
            cardTransparencyPercent = 0,
            blurPercent = 0
        )
        assertEquals(0, opaque.transparencyPercent)
        assertEquals(0, opaque.cardTransparencyPercent)
        assertEquals(0, opaque.blurPercent)
        assertEquals(1f, opaque.backgroundAlpha, 0.0001f)
        assertEquals(1f, opaque.cardAlpha, 0.0001f)
        assertEquals(10f, opaque.backgroundBlurRadius, 0.0001f)
        assertEquals(10f, opaque.cardBlurRadius, 0.0001f)

        val independent = OverlayBackdropSpec.fromSettings(
            transparencyPercent = 60,
            cardTransparencyPercent = 20,
            blurPercent = 25
        )
        assertEquals(60, independent.transparencyPercent)
        assertEquals(20, independent.cardTransparencyPercent)
        assertEquals(0.40f, independent.backgroundAlpha, 0.0001f)
        assertEquals(0.80f, independent.cardAlpha, 0.0001f)
        assertEquals(32.5f, independent.backgroundBlurRadius, 0.0001f)
        assertEquals(32.5f, independent.cardBlurRadius, 0.0001f)

        val half = OverlayBackdropSpec.fromSettings(
            transparencyPercent = 50,
            cardTransparencyPercent = 50,
            blurPercent = 50
        )
        assertEquals(50, half.transparencyPercent)
        assertEquals(50, half.cardTransparencyPercent)
        assertEquals(50, half.blurPercent)
        assertEquals(0.5f, half.backgroundAlpha, 0.0001f)
        assertEquals(0.5f, half.cardAlpha, 0.0001f)
        assertEquals(55f, half.backgroundBlurRadius, 0.0001f)
        assertEquals(55f, half.cardBlurRadius, 0.0001f)

        val clear = OverlayBackdropSpec.fromSettings(
            transparencyPercent = 100,
            cardTransparencyPercent = 100,
            blurPercent = 100
        )
        assertEquals(0f, clear.backgroundAlpha, 0.0001f)
        assertEquals(0f, clear.cardAlpha, 0.0001f)
        assertEquals(100f, clear.backgroundBlurRadius, 0.0001f)
        assertEquals(100f, clear.cardBlurRadius, 0.0001f)

        // Out-of-range values clamp cleanly
        val clampedLow = OverlayBackdropSpec.fromSettings(
            transparencyPercent = -20,
            cardTransparencyPercent = -15,
            blurPercent = -10
        )
        assertEquals(0, clampedLow.transparencyPercent)
        assertEquals(0, clampedLow.cardTransparencyPercent)
        assertEquals(0, clampedLow.blurPercent)
        assertEquals(1f, clampedLow.backgroundAlpha, 0.0001f)
        assertEquals(1f, clampedLow.cardAlpha, 0.0001f)
        assertEquals(10f, clampedLow.backgroundBlurRadius, 0.0001f)

        val clampedHigh = OverlayBackdropSpec.fromSettings(
            transparencyPercent = 250,
            cardTransparencyPercent = 175,
            blurPercent = 999
        )
        assertEquals(
            com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository.OVERLAY_TRANSPARENCY_MAX_PERCENT,
            clampedHigh.transparencyPercent
        )
        assertEquals(
            com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository.OVERLAY_CARD_TRANSPARENCY_MAX_PERCENT,
            clampedHigh.cardTransparencyPercent
        )
        assertEquals(
            com.stormpanda.betterdualscreenassistant.system.SystemSettingsRepository.OVERLAY_BLUR_MAX_PERCENT,
            clampedHigh.blurPercent
        )
        assertEquals(0f, clampedHigh.backgroundAlpha, 0.0001f)
        assertEquals(0f, clampedHigh.cardAlpha, 0.0001f)
        assertEquals(100f, clampedHigh.backgroundBlurRadius, 0.0001f)
    }
}
