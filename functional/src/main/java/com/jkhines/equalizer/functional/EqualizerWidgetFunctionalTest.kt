package com.jkhines.equalizer.functional

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ContentValues
import android.content.Context
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.io.File
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** End-to-end physical-device functional test suite for Equalizer Widget (J1-J9 + NFRs). */
@RunWith(AndroidJUnit4::class)
class EqualizerWidgetFunctionalTest {

    private enum class ModeSpec(
        val presetIndex: Int,
        val label: String,
        val idSuffix: String,
    ) {
        BALANCED(0, "Balanced", "balanced"),
        BASS_BOOST(1, "Bass boost", "bass_boost"),
        SMOOTH(2, "Smooth", "smooth"),
        DYNAMIC(3, "Dynamic", "dynamic"),
        CLEAR(4, "Clear", "clear"),
        CUSTOM(5, "Custom", "custom");

        val buttonId: String get() = "$APP_PACKAGE:id/btn_$idSuffix"
        val labelId: String get() = "$APP_PACKAGE:id/label_$idSuffix"
        val indicatorId: String get() = "$APP_PACKAGE:id/indicator_$idSuffix"

        fun expectedContentDesc(isActive: Boolean): String = when {
            isActive && this == BALANCED -> "Balanced, active"
            isActive -> "$label, active. Tap to disable and return to Balanced"
            else -> "$label, inactive. Tap to enable"
        }

        companion object {
            fun fromPresetIndex(index: Int): ModeSpec? = entries.firstOrNull { it.presetIndex == index }
        }
    }

    private data class ModeMetrics(
        val providerLatencyMs: Long,
        val uiLatencyMs: Long,
    )

    private lateinit var device: UiDevice
    private lateinit var testContext: Context
    private lateinit var themeArg: String
    private lateinit var launcherPackage: String
    private var launcherComponent: String = ""
    private var skipUninstallArg: Boolean = false
    private var initialFontScale: String = "1.0"
    private val journeyFailures = mutableListOf<String>()
    private var markerSeq = 0

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        device = UiDevice.getInstance(instrumentation)
        testContext = instrumentation.context
        val args: Bundle = InstrumentationRegistry.getArguments()
        themeArg = args.getString("theme", "light").lowercase(Locale.US)
        skipUninstallArg = args.getString("skipUninstall", "false").toBooleanStrictOrNull() ?: false

        val resolvedHome = resolveDefaultHomeComponent()
        val argPkg = args.getString("launcherPackage")?.trim().orEmpty()
        launcherPackage = when {
            argPkg.isNotEmpty() -> argPkg
            resolvedHome.isNotEmpty() -> resolvedHome.substringBefore('/')
            else -> DEFAULT_LAUNCHER_PACKAGE
        }
        val argComponent = normalizeComponent(args.getString("launcherComponent")?.trim().orEmpty())
        launcherComponent = when {
            argComponent.startsWith("$launcherPackage/") -> argComponent
            resolvedHome.startsWith("$launcherPackage/") -> resolvedHome
            else -> ""
        }

        device.wakeUp()
        device.setOrientationNatural()
        Configurator.getInstance().waitForIdleTimeout = 0L
        initialFontScale = shell("settings get system font_scale")
            .trim()
            .takeIf { it.isNotEmpty() && it != "null" }
            ?: "1.0"
        Log.i(
            TAG,
            "suite.start theme=$themeArg launcher=$launcherPackage skipUninstall=$skipUninstallArg initialFontScale=$initialFontScale",
        )
    }

    @After
    fun tearDown() {
        runCatching { Configurator.getInstance().waitForIdleTimeout = 10_000L }
        runCatching { shell("settings put system font_scale $initialFontScale") }
        runCatching { writePresetIndex(ModeSpec.BALANCED.presetIndex) }
        runCatching { device.setOrientationNatural() }
        runCatching { device.unfreezeRotation() }
    }

    @Test
    fun cleanupAllWidgets() {
        cleanupDesktopEqualizerWidgets(keepFirstLiveEqualizer = false)
        val remainingIds = findBoundWidgetIds()
        assertTrue(
            "Expected zero bound Equalizer widgets after pre-uninstall cleanup, found $remainingIds",
            remainingIds.isEmpty(),
        )
    }

    @Test
    fun allJourneys() {
        try {
            journey("j1_clean_install_and_metadata") { runJ1CleanInstallAndMetadata() }
            journey("j2_main_activity_and_soundalive_link") { runJ2MainActivityAndSoundAliveLink() }
            journey("j3_launcher_widget_placement") { runJ3LauncherWidgetPlacement() }
            journey("j4_enable_all_six_modes") { runJ4EnableAllSixModes() }
            journey("j5_disable_active_modes_and_balanced_idempotency") {
                runJ5DisableActiveModesAndBalancedIdempotency()
            }
            journey("j6_all_30_directed_transitions") { runJ6All30DirectedTransitions() }
            journey("j7_external_sync_and_treble_boost_omission") {
                runJ7ExternalSyncAndTrebleBoostOmission()
            }
            journey("j8_cold_start_upgrade_and_rotation") {
                runJ8ColdStartUpgradeAndRotation()
            }
            journey("j9_rapid_tapping_malformed_extras_and_nfr") {
                runJ9RapidTappingMalformedExtrasAndNfr()
            }
        } finally {
            cleanupDesktopEqualizerWidgets(keepFirstLiveEqualizer = true)
        }

        assertTrue(
            "${journeyFailures.size} journey(s) failed:\n${journeyFailures.joinToString("\n")}",
            journeyFailures.isEmpty(),
        )

        val remainingIds = findBoundWidgetIds()
        assertEquals(
            "Expected exactly 1 bound Equalizer widget on $launcherPackage after cleanup, found $remainingIds",
            1,
            remainingIds.size,
        )
    }

    private fun journey(name: String, block: () -> Unit) {
        Log.i(TAG, "journey.start name=$name theme=$themeArg")
        val started = SystemClock.elapsedRealtime()
        try {
            block()
            val elapsed = SystemClock.elapsedRealtime() - started
            Log.i(TAG, "journey.pass name=$name theme=$themeArg elapsedMs=$elapsed")
        } catch (t: Throwable) {
            val message = (t.message ?: t.javaClass.simpleName)
                .lineSequence()
                .filter { it.isNotBlank() }
                .take(3)
                .joinToString(" | ")
            journeyFailures += "$name ($themeArg): $message"
            Log.e(TAG, "journey.failed name=$name theme=$themeArg error=$message", t)
            captureFailureArtifacts(name)
        }
    }

    private fun runJ1CleanInstallAndMetadata() {
        val apkPath = shell("pm path $APP_PACKAGE").trim()
        assertTrue("Expected $APP_PACKAGE to be installed, got '$apkPath'", apkPath.startsWith("package:"))

        val appWidgetDump = shell("dumpsys appwidget")
        assertTrue(
            "Expected EqualizerWidgetProvider in dumpsys appwidget",
            appWidgetDump.contains("$APP_PACKAGE/$APP_PACKAGE.EqualizerWidgetProvider"),
        )

        val manager = AppWidgetManager.getInstance(testContext)
        val provider = manager.getInstalledProvidersForPackage(APP_PACKAGE, null)
            .firstOrNull { it.provider.className == "$APP_PACKAGE.EqualizerWidgetProvider" }
        assertNotNull("Expected AppWidgetProviderInfo for EqualizerWidgetProvider", provider)
        val info = provider!!
        assertEquals(1800000, info.updatePeriodMillis)
        assertEquals(AppWidgetProviderInfo.RESIZE_BOTH, info.resizeMode)
        assertEquals(AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, info.widgetCategory)
        assertEquals("Equalizer (6x1)", info.loadLabel(testContext.packageManager))
        assertEquals(6, info.targetCellWidth)
        assertEquals(1, info.targetCellHeight)
        val targetAppContext = testContext.createPackageContext(APP_PACKAGE, 0)
        assertNotNull("Expected static previewImage to load", info.loadPreviewImage(targetAppContext, 0))

        val pkgDump = shell("dumpsys package $APP_PACKAGE")
        val runtimePermsSection = pkgDump.substringAfter("runtime permissions:", "")
            .substringBefore("\n\n")
        val grantedDangerous = runtimePermsSection.lines().filter { "granted=true" in it }
        assertTrue(
            "Expected zero dangerous/runtime permissions, found: $grantedDangerous",
            grantedDangerous.isEmpty(),
        )
        assertTrue("Expected SAContentProvider reset to Balanced (0)", writePresetIndex(0))
    }

    private fun runJ2MainActivityAndSoundAliveLink() {
        assertTrue("Expected Balanced (0) before J2", writePresetIndex(0))
        val launchOut = shell("am start -W -S -n $APP_PACKAGE/$APP_PACKAGE.MainActivity")
        val totalTimeMs = Regex("""TotalTime:\s*(\d+)""").find(launchOut)?.groupValues?.get(1)?.toLongOrNull()
        assertNotNull("Expected TotalTime from am start -W, got:\n$launchOut", totalTimeMs)
        Log.i(TAG, "metric.main_launch_ms=$totalTimeMs theme=$themeArg")
        assertTrue("MainActivity launch TotalTime=${totalTimeMs}ms exceeded 750ms", totalTimeMs!! <= 750L)

        assertNotNull(waitForId("$APP_PACKAGE:id/title_text", UI_TIMEOUT_MS))
        assertNotNull(waitForId("$APP_PACKAGE:id/subtitle_text", UI_TIMEOUT_MS))
        val statusObj = waitForId("$APP_PACKAGE:id/status_text", UI_TIMEOUT_MS)
        assertNotNull("Expected status_text", statusObj)
        assertEquals("Active mode: Balanced", statusObj!!.text)

        val preview = waitForId("$APP_PACKAGE:id/widget_preview_container", UI_TIMEOUT_MS)
        assertNotNull("Expected widget_preview_container", preview)
        for (mode in ModeSpec.entries) {
            assertTrue(
                "Expected preview to display ${mode.label}",
                device.hasObject(By.res(mode.labelId)),
            )
        }
        assertFalse(
            "Treble boost must be omitted from widget preview",
            device.hasObject(By.textContains("Treble boost")),
        )

        val btnAdd = waitForId("$APP_PACKAGE:id/btn_add_widget", UI_TIMEOUT_MS)
        val btnOpenEq = waitForId("$APP_PACKAGE:id/btn_open_samsung_eq", UI_TIMEOUT_MS)
        assertNotNull("Expected btn_add_widget", btnAdd)
        assertNotNull("Expected btn_open_samsung_eq", btnOpenEq)

        saveArtifactScreenshot("main_${themeArg}_scale10.png")

        btnOpenEq!!.click()
        assertTrue(
            "Expected Samsung Equalizer package $SOUNDALIVE_PACKAGE in foreground",
            device.wait(Until.hasObject(By.pkg(SOUNDALIVE_PACKAGE)), LAUNCH_TIMEOUT_MS),
        )
        device.pressBack()
        assertNotNull(
            "Expected return to MainActivity",
            waitForId("$APP_PACKAGE:id/btn_add_widget", LAUNCH_TIMEOUT_MS),
        )
    }

    private fun runJ3LauncherWidgetPlacement() {
        val existingIds = findBoundWidgetIds()
        val boundIds = if (skipUninstallArg && existingIds.isNotEmpty()) {
            Log.i(TAG, "j3.skip_pin reason=skipUninstall_and_widget_already_bound")
            if (existingIds.size > 1) {
                cleanupDesktopEqualizerWidgets(keepFirstLiveEqualizer = true)
                findBoundWidgetIds()
            } else {
                existingIds
            }
        } else {
            if (existingIds.isNotEmpty()) {
                Log.i(TAG, "j3.cleanup_restored_widgets ids=$existingIds")
                cleanupDesktopEqualizerWidgets(keepFirstLiveEqualizer = false)
            }
            pinWidgetAutomaticallyFromMainActivity()
            findBoundWidgetIds()
        }
        assertEquals(
            "Expected exactly 1 bound appWidgetId for $launcherPackage host, found $boundIds",
            1,
            boundIds.size,
        )

        val buttons = findWidgetOnHomeScreen()
        assertEquals(6, buttons.size)

        val density = testContext.resources.displayMetrics.density
        var prevLeft = -1
        for ((index, mode) in ModeSpec.entries.withIndex()) {
            val btn = buttons[index]
            val rect = btn.visibleBounds
            val heightDp = rect.height() / density
            val widthDp = rect.width() / density
            assertTrue(
                "Expected ${mode.label} left (${rect.left}) > previous ($prevLeft)",
                rect.left > prevLeft,
            )
            assertTrue(
                "Expected ${mode.label} heightDp=${heightDp}dp >= 40dp (bounds=$rect)",
                heightDp >= 40f,
            )
            assertTrue(
                "Expected ${mode.label} widthDp=${widthDp}dp >= 48dp (bounds=$rect)",
                widthDp >= 48f,
            )
            prevLeft = rect.left
        }

        verifyModeState(ModeSpec.BALANCED, markerPrefix = "j3_initial", expectWriteLogs = false)
        saveArtifactScreenshot("widget_${themeArg}_scale10.png")
    }

    private fun runJ4EnableAllSixModes() {
        ensureWidgetAtBalanced("j4_prep_balanced")
        val sequence = listOf(
            ModeSpec.BASS_BOOST,
            ModeSpec.SMOOTH,
            ModeSpec.DYNAMIC,
            ModeSpec.CLEAR,
            ModeSpec.CUSTOM,
            ModeSpec.BALANCED,
        )
        for (mode in sequence) {
            tapWidgetModeAndVerify(mode, "j4_${mode.idSuffix}")
        }

        // Spot-check MainActivity reflects CUSTOM state as well.
        tapWidgetModeAndVerify(ModeSpec.CUSTOM, "j4_spot_custom")
        shell("am start -n $APP_PACKAGE/$APP_PACKAGE.MainActivity")
        val statusObj = waitForId("$APP_PACKAGE:id/status_text", LAUNCH_TIMEOUT_MS)
        assertEquals("Active mode: Custom", statusObj?.text)
        findWidgetOnHomeScreen()
        tapWidgetModeAndVerify(ModeSpec.BALANCED, "j4_reset_balanced")
    }

    private fun runJ5DisableActiveModesAndBalancedIdempotency() {
        ensureWidgetAtBalanced("j5_prep_balanced")
        for (mode in ModeSpec.entries.filter { it != ModeSpec.BALANCED }) {
            tapWidgetModeAndVerify(mode, "j5_enable_${mode.idSuffix}")
            tapWidgetButtonAndVerifyTarget(
                tappedButton = mode,
                expectedTarget = ModeSpec.BALANCED,
                markerPrefix = "j5_disable_${mode.idSuffix}",
            )
        }
        // Balanced tapped while Balanced is active stays Balanced and emits writePresetIndex(0).
        tapWidgetModeAndVerify(ModeSpec.BALANCED, "j5_idempotent_balanced")
    }

    private fun runJ6All30DirectedTransitions() {
        ensureWidgetAtBalanced("j6_prep_balanced")

        val trail = buildEulerianTrailForK6()
        assertEquals("Expected 31 vertices (30 directed edges) in Eulerian trail", 31, trail.size)
        val seenEdges = mutableSetOf<Pair<Int, Int>>()
        val providerLatencies = mutableListOf<Long>()
        val uiLatencies = mutableListOf<Long>()

        for (i in 0 until trail.size - 1) {
            val from = ModeSpec.fromPresetIndex(trail[i])!!
            val to = ModeSpec.fromPresetIndex(trail[i + 1])!!
            assertTrue("Expected distinct edge, got $from -> $to", from != to)
            seenEdges += from.presetIndex to to.presetIndex

            assertEquals(
                "Pre-condition mismatch before edge #${i + 1} (${from.label} -> ${to.label})",
                from.presetIndex,
                readPresetIndex(),
            )
            val metrics = tapWidgetModeAndVerify(to, "j6_e${i + 1}_${from.idSuffix}_to_${to.idSuffix}")
            providerLatencies += metrics.providerLatencyMs
            uiLatencies += metrics.uiLatencyMs
        }

        assertEquals("Expected all 30 directed transitions", 30, seenEdges.size)
        val sortedProvider = providerLatencies.sorted()
        val sortedUi = uiLatencies.sorted()
        val p95Provider = sortedProvider[((sortedProvider.size - 1) * 0.95).toInt()]
        val p95Ui = sortedUi[((sortedUi.size - 1) * 0.95).toInt()]
        val p50Provider = sortedProvider[sortedProvider.size / 2]
        Log.i(
            TAG,
            "metric.j6_latencies theme=$themeArg providerMin=${sortedProvider.first()}ms " +
                "providerP50=${p50Provider}ms providerP95=${p95Provider}ms providerMax=${sortedProvider.last()}ms " +
                "uiP95=${p95Ui}ms uiMax=${sortedUi.last()}ms",
        )
        assertTrue(
            "Expected warm tap provider p95 <= 250ms, was ${p95Provider}ms",
            p95Provider <= 250L,
        )
        assertTrue(
            "Expected warm tap UI p95 <= 500ms, was ${p95Ui}ms",
            p95Ui <= 500L,
        )
    }

    private fun runJ7ExternalSyncAndTrebleBoostOmission() {
        ensureWidgetAtBalanced("j7_prep_balanced")
        tapWidgetModeAndVerify(ModeSpec.SMOOTH, "j7_set_smooth")

        shell("am start -n $APP_PACKAGE/$APP_PACKAGE.MainActivity")
        assertEquals(
            "Active mode: Smooth",
            waitForId("$APP_PACKAGE:id/status_text", LAUNCH_TIMEOUT_MS)?.text,
        )

        // Write omitted preset 6 (Treble boost) directly to SAContentProvider while MainActivity is active.
        assertTrue("Expected writePresetIndex(6) to succeed", writePresetIndex(6))
        val observerUpdated = device.wait(
            Until.hasObject(
                By.res("$APP_PACKAGE:id/status_text")
                    .text("Active mode: Other (Treble boost or unavailable)"),
            ),
            1500L,
        )
        Log.i(TAG, "j7.observer_live_update=$observerUpdated")
        if (!observerUpdated) {
            // Trigger onResume() via Samsung Equalizer round-trip if SAContentProvider did not notify ContentObserver.
            waitForId("$APP_PACKAGE:id/btn_open_samsung_eq", UI_TIMEOUT_MS)?.click()
            device.wait(Until.hasObject(By.pkg(SOUNDALIVE_PACKAGE)), LAUNCH_TIMEOUT_MS)
            device.pressBack()
        }
        assertEquals(
            "Active mode: Other (Treble boost or unavailable)",
            waitForId("$APP_PACKAGE:id/status_text", LAUNCH_TIMEOUT_MS)?.text,
        )

        // Return home: all 6 widget buttons must be inactive and Treble boost must be absent.
        findWidgetOnHomeScreen()
        assertFalse("Treble boost must not exist on widget", device.hasObject(By.textContains("Treble boost")))
        for (mode in ModeSpec.entries) {
            val btn = waitForId(mode.buttonId, UI_TIMEOUT_MS)
            assertNotNull("Expected ${mode.buttonId}", btn)
            assertEquals(mode.expectedContentDesc(isActive = false), btn!!.contentDescription)
            assertNull(
                "Expected ${mode.indicatorId} absent when preset=6",
                device.findObject(By.res(mode.indicatorId)),
            )
        }

        // Recover via widget tap: 6 -> Dynamic (3).
        tapWidgetModeAndVerify(ModeSpec.DYNAMIC, "j7_recover_dynamic")

        // External switch 3 -> Bass boost (1), verify MainActivity + widget sync.
        assertTrue("Expected writePresetIndex(1) to succeed", writePresetIndex(1))
        shell("am start -n $APP_PACKAGE/$APP_PACKAGE.MainActivity")
        assertEquals(
            "Active mode: Bass boost",
            waitForId("$APP_PACKAGE:id/status_text", LAUNCH_TIMEOUT_MS)?.text,
        )
        findWidgetOnHomeScreen()
        verifyModeState(
            expectedMode = ModeSpec.BASS_BOOST,
            markerPrefix = "j7_sync_bass",
            expectWriteLogs = false,
        )
        tapWidgetModeAndVerify(ModeSpec.BALANCED, "j7_reset_balanced")
    }

    private fun runJ8ColdStartUpgradeAndRotation() {
        ensureWidgetAtBalanced("j8_prep_balanced")
        tapWidgetModeAndVerify(ModeSpec.CLEAR, "j8_set_clear")
        val widgetIdBefore = findBoundWidgetIds().firstOrNull()
        assertNotNull("Expected bound widget ID before cold start/upgrade", widgetIdBefore)

        // 1. Cold start after am kill (am force-stop on Android 15+/17 sets FLAG_STOPPED and masks widgets as package android).
        val killDeadline = SystemClock.elapsedRealtime() + 2000L
        while (SystemClock.elapsedRealtime() < killDeadline) {
            shell("am kill --user 0 $APP_PACKAGE")
            SystemClock.sleep(250L)
            if (shell("pidof $APP_PACKAGE").trim().isEmpty()) break
        }
        assertEquals(
            "Expected $APP_PACKAGE process terminated by am kill --user 0",
            "",
            shell("pidof $APP_PACKAGE").trim(),
        )

        val coldMetrics = tapWidgetModeAndVerify(ModeSpec.CUSTOM, "j8_cold_custom")
        Log.i(
            TAG,
            "metric.j8_cold_start_ms theme=$themeArg provider=${coldMetrics.providerLatencyMs} ui=${coldMetrics.uiLatencyMs}",
        )
        assertTrue(
            "Cold start provider latency ${coldMetrics.providerLatencyMs}ms exceeded 1000ms",
            coldMetrics.providerLatencyMs <= 1000L,
        )
        assertTrue(
            "Expected $APP_PACKAGE process running after cold widget tap",
            shell("pidof $APP_PACKAGE").trim().isNotEmpty(),
        )

        // 2. In-place upgrade (pm install -r).
        val upgradeMarker = nextMarker("j8_upgrade_start")
        Log.i(TAG, "marker=$upgradeMarker")
        val installOut = shell("pm install -r $DEVICE_APK_PATH")
        assertTrue("Expected pm install -r Success, got:\n$installOut", "Success" in installOut)
        val upgradeDeadline = SystemClock.elapsedRealtime() + 3000L
        while (SystemClock.elapsedRealtime() < upgradeDeadline) {
            if (widgetIdBefore in findBoundWidgetIds() && hasFullWidgetOnCurrentPage()) break
            SystemClock.sleep(150L)
        }
        val postUpgradeIds = findBoundWidgetIds()
        assertTrue(
            "Expected widgetId=$widgetIdBefore preserved after install -r",
            widgetIdBefore in postUpgradeIds,
        )
        findWidgetOnHomeScreen()
        if (!waitForWidgetUiState(ModeSpec.CUSTOM, UI_POLL_TIMEOUT_MS) &&
            isUpgradeBroadcastRaceDetected(upgradeMarker)
        ) {
            Log.w(TAG, "fault.f5.detected marker=$upgradeMarker recovering dropped pm install -r widget update")
            shell(
                "am broadcast -a android.appwidget.action.APPWIDGET_UPDATE " +
                    "-n $APP_PACKAGE/$APP_PACKAGE.EqualizerWidgetProvider " +
                    "--eia appWidgetIds ${postUpgradeIds.joinToString(",")}",
            )
            SystemClock.sleep(500L)
            findWidgetOnHomeScreen()
        }
        verifyModeState(
            expectedMode = ModeSpec.CUSTOM,
            markerPrefix = "j8_post_upgrade",
            expectWriteLogs = false,
        )
        tapWidgetModeAndVerify(ModeSpec.BALANCED, "j8_post_upgrade_balanced")

        // 3. MainActivity orientation rotation check (clean uninstall/reinstall runs host-side before each pass).
        shell("am start -n $APP_PACKAGE/$APP_PACKAGE.MainActivity")
        assertNotNull(waitForId("$APP_PACKAGE:id/btn_add_widget", LAUNCH_TIMEOUT_MS))
        device.setOrientationLeft()
        SystemClock.sleep(800L)
        assertNotNull("Expected widget_preview_container visible in landscape", waitForId("$APP_PACKAGE:id/widget_preview_container", UI_TIMEOUT_MS))
        assertNotNull("Expected btn_add_widget visible in landscape", waitForId("$APP_PACKAGE:id/btn_add_widget", UI_TIMEOUT_MS))
        if (!device.hasObject(By.res("$APP_PACKAGE:id/btn_open_samsung_eq"))) {
            device.swipe(
                device.displayWidth / 2,
                (device.displayHeight * 0.8).toInt(),
                device.displayWidth / 2,
                (device.displayHeight * 0.2).toInt(),
                12,
            )
        }
        assertNotNull("Expected btn_open_samsung_eq visible in landscape", waitForId("$APP_PACKAGE:id/btn_open_samsung_eq", UI_TIMEOUT_MS))
        device.setOrientationNatural()
        device.unfreezeRotation()
        SystemClock.sleep(500L)
    }

    private fun runJ9RapidTappingMalformedExtrasAndNfr() {
        findWidgetOnHomeScreen()
        SystemClock.sleep(400L)
        val nonBalancedModes = ModeSpec.entries.filter { it != ModeSpec.BALANCED }
        val burstModes = nonBalancedModes + nonBalancedModes
        val tapCoords = nonBalancedModes.associateWith { mode ->
            val bounds = findWidgetButton(mode).visibleBounds
            bounds.centerX() to bounds.centerY()
        }
        for (mode in burstModes) {
            val (cx, cy) = tapCoords.getValue(mode)
            device.click(cx, cy)
            SystemClock.sleep(180L)
        }
        SystemClock.sleep(1500L)
        findWidgetOnHomeScreen()

        val settledIndex = readPresetIndex()
        assertNotNull("Expected valid SAContentProvider index after rapid tap burst", settledIndex)
        val settledMode = ModeSpec.fromPresetIndex(settledIndex!!)
        assertNotNull("Expected settled index $settledIndex in 0..5", settledMode)
        verifyModeState(
            expectedMode = settledMode!!,
            markerPrefix = "j9_settled",
            expectWriteLogs = false,
        )

        // Malformed extras and external broadcasts to both receivers must not alter SoundAlive preset or crash.
        val probeValidIndex = if (settledIndex == 1) 2 else 1
        val rejectedBroadcasts = listOf(
            Triple("EqualizerModeSelectReceiver", -1, "Malformed EXTRA_PRESET_INDEX=-1 must not alter preset"),
            Triple("EqualizerModeSelectReceiver", 6, "Malformed EXTRA_PRESET_INDEX=6 must not alter preset"),
            Triple("EqualizerModeSelectReceiver", 99, "Malformed EXTRA_PRESET_INDEX=99 must not alter preset"),
            Triple(
                "EqualizerModeSelectReceiver",
                probeValidIndex,
                "Unexported EqualizerModeSelectReceiver must reject external valid broadcast",
            ),
            Triple(
                "EqualizerWidgetProvider",
                probeValidIndex,
                "Exported EqualizerWidgetProvider must ignore ACTION_SELECT_MODE",
            ),
        )
        for ((receiver, index, failureMessage) in rejectedBroadcasts) {
            shell(
                "am broadcast -a $ACTION_SELECT_MODE " +
                    "-n $APP_PACKAGE/$APP_PACKAGE.$receiver " +
                    "--ei $EXTRA_PRESET_INDEX $index",
            )
            SystemClock.sleep(200L)
            assertEquals(failureMessage, settledIndex, readPresetIndex())
        }

        // Font scale 1.0 & 1.3 visual and non-truncation NFR pass.
        if (settledMode != ModeSpec.BASS_BOOST) {
            tapWidgetModeAndVerify(ModeSpec.BASS_BOOST, "j9_scale_prep")
        }
        shell("settings put system font_scale 1.3")
        SystemClock.sleep(1000L)
        findWidgetOnHomeScreen()
        for (mode in ModeSpec.entries) {
            val labelObj = waitForId(mode.labelId, UI_TIMEOUT_MS)
            assertNotNull("Expected ${mode.labelId} visible at font_scale=1.3", labelObj)
            assertFalse("Label ${mode.label} clipped completely empty", labelObj!!.text.isNullOrBlank())
        }
        saveArtifactScreenshot("widget_${themeArg}_scale13.png")

        shell("am start -n $APP_PACKAGE/$APP_PACKAGE.MainActivity")
        assertNotNull(waitForId("$APP_PACKAGE:id/btn_add_widget", LAUNCH_TIMEOUT_MS))
        assertNotNull(waitForId("$APP_PACKAGE:id/btn_open_samsung_eq", UI_TIMEOUT_MS))
        saveArtifactScreenshot("main_${themeArg}_scale13.png")

        shell("settings put system font_scale $initialFontScale")
        SystemClock.sleep(500L)

        // Reset to Balanced (0) and inspect logs/wakelocks for crashes, ANRs, leaks.
        findWidgetOnHomeScreen()
        tapWidgetModeAndVerify(ModeSpec.BALANCED, "j9_final_balanced")

        val rawCrashLogs = shell("logcat -d -s AndroidRuntime:E ActivityManager:E ActivityThread:E EqualizerFunctional:I")
        val suiteStartIdx = rawCrashLogs.lastIndexOf("suite.start")
        val crashLogs = if (suiteStartIdx >= 0) rawCrashLogs.substring(suiteStartIdx) else rawCrashLogs
        val appPkgPattern = """com\.jkhines\.equalizer(?:\.(?!functional\b)|(?![.\w]))"""
        for ((label, prefix) in listOf(
            "FATAL EXCEPTION" to """FATAL EXCEPTION[\s\S]{0,400}""",
            "ANR" to """ANR in """,
            "IntentReceiverLeaked" to """IntentReceiverLeaked[\s\S]{0,400}""",
        )) {
            assertFalse(
                "Unexpected $label for $APP_PACKAGE",
                Regex("""$prefix$appPkgPattern""").containsMatchIn(crashLogs),
            )
        }

        val powerDump = shell("dumpsys power")
        assertFalse("Expected zero WakeLocks held by $APP_PACKAGE", hasHeldWakeLock(powerDump))
    }

    private fun pinWidgetAutomaticallyFromMainActivity() {
        val beforeIds = findBoundWidgetIds().toSet()
        shell("am start -W -n $APP_PACKAGE/$APP_PACKAGE.MainActivity")
        val btnAdd = waitForId("$APP_PACKAGE:id/btn_add_widget", LAUNCH_TIMEOUT_MS)
        assertNotNull("Expected btn_add_widget in MainActivity", btnAdd)
        btnAdd!!.click()

        val confirmSelectors = listOf(
            By.text(Pattern.compile("(?i)add automatically")),
            By.text(Pattern.compile("(?i)^(add|add widget|ok|place|confirm)$")),
            By.res("android:id/button1"),
        )
        var confirmButton: UiObject2? = null
        var boundDirectly = false
        val deadline = SystemClock.elapsedRealtime() + LAUNCH_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            confirmButton = confirmSelectors.firstNotNullOfOrNull { selector -> device.findObject(selector) }
            if (confirmButton != null) break
            if (findBoundWidgetIds().any { it !in beforeIds }) {
                boundDirectly = true
                break
            }
            SystemClock.sleep(150L)
        }
        if (confirmButton != null) {
            confirmButton.click()
        } else if (!boundDirectly) {
            fail(
                "Expected $launcherPackage requestPinAppWidget confirmation button or direct widget bind within ${LAUNCH_TIMEOUT_MS}ms",
            )
        }
        SystemClock.sleep(1200L)
        device.pressHome()
        SystemClock.sleep(800L)
    }

    private fun normalizeComponent(raw: String): String {
        if ('/' !in raw) return ""
        val pkg = raw.substringBefore('/')
        val cls = raw.substringAfter('/')
        val expandedCls = if (cls.startsWith(".")) "$pkg$cls" else cls
        return "$pkg/$expandedCls"
    }

    private fun resolveDefaultHomeComponent(): String {
        val output = shell("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME")
        val candidate = output.lineSequence().map { it.trim() }.lastOrNull { '/' in it } ?: return ""
        val normalized = normalizeComponent(candidate)
        return if (normalized.startsWith("android/")) "" else normalized
    }

    private fun isLauncherDesktopFocused(): Boolean {
        val focusLines = shell("dumpsys window displays").lineSequence().filter { "mCurrentFocus" in it }
        return if (launcherComponent.isNotEmpty()) {
            focusLines.any { launcherComponent in it }
        } else {
            val ignoredFragments = listOf("Settings", "Preferences", "Pin", "AddItem")
            focusLines.any { line ->
                "$launcherPackage/" in line && ignoredFragments.none { it in line }
            }
        }
    }

    private fun isLauncherOverlayOpen(): Boolean =
        device.hasObject(By.clazz("android.widget.EditText").pkg(launcherPackage)) ||
            device.hasObject(By.text("Preferences")) ||
            device.hasObject(By.text("Page manager")) ||
            device.hasObject(By.text("Smart Search"))

    private inline fun swipeLauncherPages(
        startXRatio: Double,
        endXRatio: Double,
        y: Int,
        onPage: () -> Boolean,
    ): Boolean {
        val width = device.displayWidth
        for (attempt in 0 until 3) {
            device.swipe((width * startXRatio).toInt(), y, (width * endXRatio).toInt(), y, 14)
            SystemClock.sleep(500L)
            if (device.currentPackageName != launcherPackage || isLauncherOverlayOpen()) return false
            if (onPage()) return true
        }
        return false
    }

    private fun ensureLauncherHomeFocused() {
        if (!isLauncherDesktopFocused()) {
            device.pressHome()
            device.wait(Until.hasObject(By.pkg(launcherPackage)), LAUNCH_TIMEOUT_MS)
            SystemClock.sleep(750L)
        }
        for (attempt in 0 until 3) {
            if (!isLauncherOverlayOpen()) break
            device.pressBack()
            SystemClock.sleep(250L)
        }
    }

    private fun removeDesktopItemAt(bounds: Rect, verifyEqualizerMenuTitle: Boolean): Boolean {
        shell("input swipe ${bounds.centerX()} ${bounds.centerY()} ${bounds.centerX()} ${bounds.centerY()} 800")
        val removeSelector = By.text(Pattern.compile("(?i)^(remove widget|remove|delete)$"))
        val removeBtn = device.wait(Until.findObject(removeSelector), UI_TIMEOUT_MS)
        if (removeBtn == null) {
            if (isLauncherOverlayOpen()) {
                device.pressBack()
                SystemClock.sleep(250L)
            }
            return false
        }
        if (verifyEqualizerMenuTitle && !device.hasObject(By.text("Equalizer Widget"))) {
            device.pressBack()
            SystemClock.sleep(300L)
            return false
        }
        removeBtn.click()
        val confirmBtn = device.wait(
            Until.findObject(By.res("$launcherPackage:id/positiveButton")),
            2000L,
        ) ?: device.wait(
            Until.findObject(By.text(Pattern.compile("(?i)^(ok|remove|yes|confirm)$"))),
            1000L,
        )
        confirmBtn?.click()
        SystemClock.sleep(600L)
        if (isLauncherOverlayOpen()) {
            device.pressBack()
            SystemClock.sleep(300L)
        }
        return true
    }

    private fun cleanupCurrentPageDesktopWidgets(
        keepFirstLiveEqualizer: Boolean,
        alreadyKeptOne: Boolean,
    ): Boolean {
        var keptOne = alreadyKeptOne
        var keptBoundsOnCurrentPage: Rect? = null
        for (attempt in 0 until 10) {
            val liveWidgets = device.findObjects(
                By.clazz("android.appwidget.AppWidgetHostView").desc("Equalizer (6x1)"),
            ).ifEmpty {
                device.findObjects(By.desc("Equalizer (6x1)"))
            }
            val targetToRemove = when {
                !keepFirstLiveEqualizer -> liveWidgets.firstOrNull()
                keptOne -> liveWidgets.firstOrNull { obj ->
                    val b = obj.visibleBounds
                    keptBoundsOnCurrentPage?.let { kept ->
                        abs(b.centerX() - kept.centerX()) > 20 || abs(b.centerY() - kept.centerY()) > 20
                    } ?: true
                }
                liveWidgets.isNotEmpty() -> {
                    keptOne = true
                    keptBoundsOnCurrentPage = liveWidgets.first().visibleBounds
                    if (liveWidgets.size > 1) liveWidgets[1] else null
                }
                else -> null
            } ?: break
            if (!removeDesktopItemAt(targetToRemove.visibleBounds, verifyEqualizerMenuTitle = false)) {
                break
            }
        }
        val skippedBounds = mutableSetOf<String>()
        for (attempt in 0 until 10) {
            val placeholder = device.findObjects(By.res("$launcherPackage:id/fixButtonCompact"))
                .firstOrNull { obj -> obj.visibleBounds.flattenToString() !in skippedBounds }
                ?: break
            val bounds = placeholder.visibleBounds
            if (!removeDesktopItemAt(bounds, verifyEqualizerMenuTitle = true)) {
                skippedBounds += bounds.flattenToString()
            }
        }
        return keptOne
    }

    private fun cleanupDesktopEqualizerWidgets(keepFirstLiveEqualizer: Boolean) {
        ensureLauncherHomeFocused()
        var keptOne = cleanupCurrentPageDesktopWidgets(
            keepFirstLiveEqualizer = keepFirstLiveEqualizer,
            alreadyKeptOne = false,
        )

        val y = (device.displayHeight * 0.22).toInt()
        swipeLauncherPages(0.72, 0.28, y) {
            keptOne = cleanupCurrentPageDesktopWidgets(
                keepFirstLiveEqualizer = keepFirstLiveEqualizer,
                alreadyKeptOne = keptOne,
            )
            false
        }

        device.pressHome()
        SystemClock.sleep(500L)
        keptOne = cleanupCurrentPageDesktopWidgets(
            keepFirstLiveEqualizer = keepFirstLiveEqualizer,
            alreadyKeptOne = keptOne,
        )

        swipeLauncherPages(0.28, 0.72, y) {
            keptOne = cleanupCurrentPageDesktopWidgets(
                keepFirstLiveEqualizer = keepFirstLiveEqualizer,
                alreadyKeptOne = keptOne,
            )
            false
        }

        device.pressHome()
        SystemClock.sleep(500L)
    }

    private fun findWidgetOnHomeScreen(): List<UiObject2> {
        ensureLauncherHomeFocused()
        if (hasFullWidgetOnCurrentPage()) {
            return readWidgetButtons()
        }

        // Smart Launcher 6 uses a hub-and-spoke Page Manager around the center Home page.
        val y = (device.displayHeight * 0.22).toInt()
        if (swipeLauncherPages(0.72, 0.28, y) { hasFullWidgetOnCurrentPage() }) {
            return readWidgetButtons()
        }

        device.pressHome()
        SystemClock.sleep(500L)
        if (hasFullWidgetOnCurrentPage()) return readWidgetButtons()

        if (swipeLauncherPages(0.28, 0.72, y) { hasFullWidgetOnCurrentPage() }) {
            return readWidgetButtons()
        }

        device.pressHome()
        SystemClock.sleep(500L)
        if (hasFullWidgetOnCurrentPage()) return readWidgetButtons()
        fail("Could not find Equalizer (6x1) widget on $launcherPackage home screen pages")
        return emptyList()
    }

    private fun hasFullWidgetOnCurrentPage(): Boolean =
        device.hasObject(By.res(ModeSpec.BALANCED.buttonId)) &&
            device.hasObject(By.res(ModeSpec.CUSTOM.buttonId))

    private fun readWidgetButtons(): List<UiObject2> =
        ModeSpec.entries.map { mode ->
            val obj = waitForId(mode.buttonId, UI_TIMEOUT_MS)
            assertNotNull("Expected ${mode.buttonId} on home screen", obj)
            obj!!
        }

    private fun findWidgetButton(mode: ModeSpec): UiObject2 {
        val obj = waitForId(mode.buttonId, UI_TIMEOUT_MS)
        if (obj != null) return obj
        findWidgetOnHomeScreen()
        val retry = waitForId(mode.buttonId, UI_TIMEOUT_MS)
        assertNotNull("Expected ${mode.buttonId} on home screen", retry)
        return retry!!
    }

    private fun ensureWidgetAtBalanced(markerPrefix: String) {
        findWidgetOnHomeScreen()
        if (readPresetIndex() != 0) {
            tapWidgetModeAndVerify(ModeSpec.BALANCED, markerPrefix)
        }
    }

    private fun tapWidgetModeAndVerify(mode: ModeSpec, label: String): ModeMetrics =
        tapWidgetButtonAndVerifyTarget(mode, mode, label)

    private fun tapWidgetButtonAndVerifyTarget(
        tappedButton: ModeSpec,
        expectedTarget: ModeSpec,
        markerPrefix: String,
    ): ModeMetrics {
        val markerId = nextMarker(markerPrefix)
        Log.i(TAG, "marker=$markerId")
        val btn = findWidgetButton(tappedButton)
        val startMs = SystemClock.elapsedRealtime()
        btn.click()
        return verifyModeState(
            expectedMode = expectedTarget,
            markerPrefix = markerId,
            actionStartMs = startMs,
        )
    }

    private fun verifyModeState(
        expectedMode: ModeSpec,
        markerPrefix: String,
        actionStartMs: Long = SystemClock.elapsedRealtime(),
        expectWriteLogs: Boolean = true,
    ): ModeMetrics {
        // Layer 1: SAContentProvider truth.
        var providerMatched = false
        val providerDeadline = SystemClock.elapsedRealtime() + VERIFY_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < providerDeadline) {
            if (readPresetIndex() == expectedMode.presetIndex) {
                providerMatched = true
                break
            }
            SystemClock.sleep(25L)
        }
        val providerLatencyMs = SystemClock.elapsedRealtime() - actionStartMs
        assertTrue(
            "[$markerPrefix] Expected SAContentProvider=${expectedMode.presetIndex}, got ${readPresetIndex()}",
            providerMatched,
        )

        // Layer 2 (measured before full 6-button IPC and shell logcat): Widget UI & TalkBack accessibility truth (with Fault F1 recovery).
        val activeBtnSelector = By.res(expectedMode.buttonId).desc(expectedMode.expectedContentDesc(true))
        var activeBtnMatched = false
        val activeUiDeadline = SystemClock.elapsedRealtime() + UI_POLL_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < activeUiDeadline) {
            if (device.hasObject(activeBtnSelector)) {
                activeBtnMatched = true
                break
            }
            SystemClock.sleep(25L)
        }
        var uiLatencyMs = SystemClock.elapsedRealtime() - actionStartMs
        var uiMatched = activeBtnMatched && waitForWidgetUiState(expectedMode, UI_POLL_TIMEOUT_MS)
        if (!uiMatched) {
            val appWidgetDump = shell("dumpsys appwidget")
            if (isLauncherCallbacksNull(appWidgetDump)) {
                Log.w(TAG, "fault.f1.detected marker=$markerPrefix recovering $launcherPackage host callbacks")
                shell("am force-stop $launcherPackage")
                SystemClock.sleep(2500L)
                findWidgetOnHomeScreen()
                uiMatched = waitForWidgetUiState(expectedMode, UI_POLL_TIMEOUT_MS)
                uiLatencyMs = SystemClock.elapsedRealtime() - actionStartMs
            }
        }
        assertTrue(
            "[$markerPrefix] Widget UI did not reflect ${expectedMode.label} active state within ${UI_POLL_TIMEOUT_MS}ms",
            uiMatched,
        )
        assertFalse(
            "[$markerPrefix] Unexpected SoundAlive error toast displayed",
            device.hasObject(By.textContains("Could not update Samsung Equalizer")),
        )

        // Layer 3: SoundAlive system log truth (inspected after UI settles so shell logcat does not inflate UI latency).
        if (expectWriteLogs) {
            var logsMatched = false
            var lastSlice = ""
            val logDeadline = SystemClock.elapsedRealtime() + LOG_VERIFY_TIMEOUT_MS
            while (SystemClock.elapsedRealtime() < logDeadline) {
                lastSlice = logcatAfterMarker(markerPrefix)
                val hasInsert = "content value is EQUALIZER_PRESET_INDEX=${expectedMode.presetIndex}" in lastSlice
                val hasInserted = "inserted preset is ${expectedMode.presetIndex}" in lastSlice
                val hasDsp = "SoundAliveWrapper: setEqualizer()" in lastSlice ||
                    "SoundAlive_Interface_a64: Set_USER_EQ()" in lastSlice ||
                    "EffectManager: setEffectEqualizerPreset() : earbuds are connected, so bypass processing" in lastSlice
                if (hasInsert && hasInserted && hasDsp) {
                    if ("bypass processing" in lastSlice) {
                        Log.w(TAG, "fault.f3.earbuds_bypass marker=$markerPrefix mode=${expectedMode.label}")
                    }
                    logsMatched = true
                    break
                }
                SystemClock.sleep(50L)
            }
            assertTrue(
                "[$markerPrefix] Missing expected SoundAlive log signatures for preset=${expectedMode.presetIndex}. Log slice:\n$lastSlice",
                logsMatched,
            )
        }

        return ModeMetrics(providerLatencyMs = providerLatencyMs, uiLatencyMs = uiLatencyMs)
    }

    private fun waitForWidgetUiState(expectedMode: ModeSpec, timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isWidgetUiMatching(expectedMode)) return true
            SystemClock.sleep(50L)
        }
        return false
    }

    private fun isWidgetUiMatching(expectedMode: ModeSpec): Boolean {
        return try {
            for (mode in ModeSpec.entries) {
                val isActive = mode == expectedMode
                val btn = device.findObject(By.res(mode.buttonId)) ?: return false
                if (btn.contentDescription != mode.expectedContentDesc(isActive)) return false
                val indicatorPresent = device.hasObject(By.res(mode.indicatorId))
                if (isActive && !indicatorPresent) return false
                if (!isActive && indicatorPresent) return false
            }
            true
        } catch (_: StaleObjectException) {
            false
        }
    }

    private fun hasHeldWakeLock(powerDump: String): Boolean {
        var inWakeLocks = false
        for (line in powerDump.lineSequence()) {
            val trimmed = line.trim()
            if (!inWakeLocks) {
                if (trimmed.startsWith("Wake Locks:")) {
                    inWakeLocks = true
                }
                continue
            }
            if (trimmed.isEmpty() || !line.startsWith(" ")) break
            if (APP_PACKAGE in line) return true
        }
        return false
    }

    private fun isUpgradeBroadcastRaceDetected(upgradeMarker: String): Boolean {
        val recent = shell(
            "logcat -d -v threadtime -s EqualizerFunctional:I AppWidgetServiceImpl:D ActivityManager:I AppWidgetManager:I",
        )
        val idx = recent.lastIndexOf("marker=$upgradeMarker")
        if (idx < 0) return false
        val slice = recent.substring(idx)
        val packageAddedIdx = slice.indexOf("Updates all providers with $APP_PACKAGE")
        if (packageAddedIdx < 0) return false
        val afterAdded = slice.substring(packageAddedIdx)
        val forceStopIdx = afterAdded.indexOf("Force stopping $APP_PACKAGE")
        if (forceStopIdx < 0 || "pkg removed" !in afterAdded.substring(forceStopIdx)) return false
        val afterForceStop = afterAdded.substring(forceStopIdx)
        return "updateAppWidget()" !in afterForceStop
    }

    private fun isLauncherCallbacksNull(appWidgetDump: String): Boolean {
        val hostsSection = appWidgetDump.substringAfter("Hosts:", "")
        var inLauncherHost = false
        for (line in hostsSection.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (!line.startsWith(" ")) break
            if (trimmed.contains("hostId=")) {
                inLauncherHost = trimmed.contains(launcherPackage)
            } else if (inLauncherHost && trimmed == "callbacks=null") {
                return true
            }
        }
        return false
    }

    private fun findBoundWidgetIds(): List<Int> {
        val dump = shell("dumpsys appwidget")
        val widgetsSection = dump.substringAfter("Widgets:", "").substringBefore("Hosts:")
        val escapedLauncher = Regex.escape(launcherPackage)
        val escapedApp = Regex.escape(APP_PACKAGE)
        val regex = Regex("""\[(\d+)]\s+id=(\d+)\s+host=HostId\{[^}]*pkg:$escapedLauncher\}\s+provider=ProviderId\{[^}]*$escapedApp/$escapedApp\.EqualizerWidgetProvider\}""")
        return regex.findAll(widgetsSection).mapNotNull { it.groupValues[2].toIntOrNull() }.toList()
    }

    private fun readPresetIndex(): Int? {
        return try {
            testContext.contentResolver.query(
                PROVIDER_URI,
                arrayOf(KEY_EQUALIZER_PRESET_INDEX),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                cursor.getString(0)?.trim()?.toIntOrNull()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "readPresetIndex failed", t)
            null
        }
    }

    private fun writePresetIndex(index: Int): Boolean {
        val values = ContentValues().apply {
            put(KEY_EQUALIZER_PRESET_INDEX, index)
        }
        return try {
            testContext.contentResolver.acquireUnstableContentProviderClient(PROVIDER_URI)?.use { client ->
                client.insert(PROVIDER_URI, values) != null
            } ?: false
        } catch (t: Throwable) {
            Log.e(TAG, "writePresetIndex($index) failed", t)
            false
        }
    }

    private fun logcatAfterMarker(markerId: String): String {
        val recent = shell(
            "logcat -d -v threadtime -s EqualizerFunctional:I SAContentProvider:V " +
                "SoundAliveWrapper:V SoundAlive_Interface_a64:V EffectManager:V",
        )
        val needle = "marker=$markerId"
        val idx = recent.lastIndexOf(needle)
        return if (idx >= 0) recent.substring(idx) else ""
    }

    private fun waitForId(resId: String, timeoutMs: Long): UiObject2? =
        device.wait(Until.findObject(By.res(resId)), timeoutMs)

    private fun nextMarker(prefix: String): String {
        markerSeq += 1
        return "${prefix}_$markerSeq"
    }

    private fun saveArtifactScreenshot(filename: String) {
        val dir = testContext.getExternalFilesDir("functional-artifacts") ?: return
        dir.mkdirs()
        device.takeScreenshot(File(dir, filename))
    }

    private fun captureFailureArtifacts(name: String) {
        val dir = testContext.getExternalFilesDir("functional-failures") ?: return
        dir.mkdirs()
        runCatching { device.takeScreenshot(File(dir, "${themeArg}_${name}.png")) }
        runCatching { device.dumpWindowHierarchy(File(dir, "${themeArg}_${name}.xml")) }
    }

    private fun shell(cmd: String): String = device.executeShellCommand(cmd)

    /** Hierholzer's algorithm on complete directed graph K6 (0..5) producing all 30 directed edges. */
    private fun buildEulerianTrailForK6(): List<Int> {
        val adj = Array(6) { ArrayDeque<Int>() }
        for (u in 0..5) {
            for (offset in 1..5) {
                adj[u].addLast((u + offset) % 6)
            }
        }
        val stack = ArrayDeque<Int>()
        val circuit = mutableListOf<Int>()
        stack.addLast(0)
        while (stack.isNotEmpty()) {
            val v = stack.last()
            if (adj[v].isNotEmpty()) {
                stack.addLast(adj[v].removeFirst())
            } else {
                circuit += stack.removeLast()
            }
        }
        return circuit.reversed()
    }

    companion object {
        private const val TAG = "EqualizerFunctional"
        private const val APP_PACKAGE = "com.jkhines.equalizer"
        private const val DEFAULT_LAUNCHER_PACKAGE = "ginlemon.flowerfree"
        private const val SOUNDALIVE_PACKAGE = "com.sec.android.app.soundalive"
        private val PROVIDER_URI: Uri =
            Uri.parse("content://com.sec.android.app.soundalive.compatibility.SAContentProvider")
        private const val KEY_EQUALIZER_PRESET_INDEX = "EQUALIZER_PRESET_INDEX"
        private const val ACTION_SELECT_MODE = "com.jkhines.equalizer.ACTION_SELECT_MODE"
        private const val EXTRA_PRESET_INDEX = "com.jkhines.equalizer.EXTRA_PRESET_INDEX"
        private const val DEVICE_APK_PATH = "/data/local/tmp/equalizer-debug.apk"

        private const val UI_TIMEOUT_MS = 4000L
        private const val LAUNCH_TIMEOUT_MS = 8000L
        private const val VERIFY_TIMEOUT_MS = 2500L
        private const val LOG_VERIFY_TIMEOUT_MS = 1500L
        private const val UI_POLL_TIMEOUT_MS = 2500L
    }
}
