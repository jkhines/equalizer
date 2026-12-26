package com.jkhines.equalizer

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import android.os.Parcel
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EqualizerWidgetProviderTest {

    private fun collectLabels(root: View): List<String> {
        val labels = mutableListOf<String>()
        if (root is TextView) {
            labels.add(root.text.toString())
        } else if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                labels.addAll(collectLabels(root.getChildAt(i)))
            }
        }
        return labels
    }

    private fun createThemeContext(base: Context, nightModeMask: Int): Context {
        val config = Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightModeMask
        }
        return base.createConfigurationContext(config)
    }

    @Test
    fun buildRemoteViews_rendersAllSixModesAndHighlightsActiveMode() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val remoteViews = EqualizerWidgetProvider.buildRemoteViews(context, EqualizerMode.BASS_BOOST)
        val root = remoteViews.apply(context, FrameLayout(context))

        val labels = collectLabels(root)
        assertEquals(
            listOf("Balanced", "Bass boost", "Smooth", "Dynamic", "Clear", "Custom"),
            labels,
        )
        assertFalse(labels.contains("Treble boost"))

        assertEquals(View.INVISIBLE, root.findViewById<View>(R.id.indicator_balanced).visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.indicator_bass_boost).visibility)
        assertEquals(View.INVISIBLE, root.findViewById<View>(R.id.indicator_smooth).visibility)
        assertEquals(View.INVISIBLE, root.findViewById<View>(R.id.indicator_dynamic).visibility)
        assertEquals(View.INVISIBLE, root.findViewById<View>(R.id.indicator_clear).visibility)
        assertEquals(View.INVISIBLE, root.findViewById<View>(R.id.indicator_custom).visibility)

        val bassDescription = root.findViewById<View>(R.id.btn_bass_boost).contentDescription?.toString()
        val smoothDescription = root.findViewById<View>(R.id.btn_smooth).contentDescription?.toString()
        assertNotNull(bassDescription)
        assertNotNull(smoothDescription)
        assertTrue(bassDescription!!.contains("active", ignoreCase = true))
        assertTrue(bassDescription.contains("disable", ignoreCase = true))
        assertTrue(smoothDescription!!.contains("inactive", ignoreCase = true))
        assertTrue(smoothDescription.contains("enable", ignoreCase = true))
    }

    @Test
    fun buildRemoteViews_hidesAllIndicatorsWhenActiveModeIsNull() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val remoteViews = EqualizerWidgetProvider.buildRemoteViews(context, null)
        val root = remoteViews.apply(context, FrameLayout(context))

        val indicatorIds = listOf(
            R.id.indicator_balanced,
            R.id.indicator_bass_boost,
            R.id.indicator_smooth,
            R.id.indicator_dynamic,
            R.id.indicator_clear,
            R.id.indicator_custom,
        )
        for (id in indicatorIds) {
            assertEquals(View.INVISIBLE, root.findViewById<View>(id).visibility)
        }
        val balancedDesc = root.findViewById<View>(R.id.btn_balanced).contentDescription?.toString().orEmpty()
        assertTrue(balancedDesc.contains("inactive", ignoreCase = true))
    }

    @Test
    fun buildRemoteViews_resolvesNightModeTextColorsWhenReapplied() {
        val baseContext = ApplicationProvider.getApplicationContext<Application>()
        val lightContext = createThemeContext(baseContext, Configuration.UI_MODE_NIGHT_NO)
        val nightContext = createThemeContext(baseContext, Configuration.UI_MODE_NIGHT_YES)

        val original = EqualizerWidgetProvider.buildRemoteViews(lightContext, EqualizerMode.BALANCED)
        val parcel = Parcel.obtain()
        val restored = try {
            original.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            RemoteViews.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }

        val lightRoot = restored.apply(lightContext, FrameLayout(lightContext))
        val nightRoot = restored.apply(nightContext, FrameLayout(nightContext))

        val lightActiveText = lightRoot.findViewById<TextView>(R.id.label_balanced).currentTextColor
        val nightActiveText = nightRoot.findViewById<TextView>(R.id.label_balanced).currentTextColor
        val lightInactiveText = lightRoot.findViewById<TextView>(R.id.label_smooth).currentTextColor
        val nightInactiveText = nightRoot.findViewById<TextView>(R.id.label_smooth).currentTextColor

        assertEquals(lightContext.getColor(R.color.widget_active_fg), lightActiveText)
        assertEquals(nightContext.getColor(R.color.widget_active_fg), nightActiveText)
        assertNotEquals(lightActiveText, nightActiveText)
        assertEquals(lightContext.getColor(R.color.widget_inactive_fg), lightInactiveText)
        assertEquals(nightContext.getColor(R.color.widget_inactive_fg), nightInactiveText)
        assertNotEquals(lightInactiveText, nightInactiveText)
        assertNotNull(nightRoot.findViewById<ImageView>(R.id.icon_balanced).colorFilter)
    }

    @Test
    fun modeSelectReceiver_togglesEqualizerPresetBetweenEnabledAndBalanced() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val provider = FakeSoundAliveProvider.register(initialIndex = 0)
        val receiver = EqualizerModeSelectReceiver()

        val enableIntent = Intent(context, EqualizerModeSelectReceiver::class.java).apply {
            action = EqualizerWidgetProvider.ACTION_SELECT_MODE
            putExtra(EqualizerWidgetProvider.EXTRA_PRESET_INDEX, EqualizerMode.BASS_BOOST.presetIndex)
        }
        receiver.onReceive(context, enableIntent)
        assertEquals("1", provider.nextQueryResult)

        val disableIntent = Intent(context, EqualizerModeSelectReceiver::class.java).apply {
            action = EqualizerWidgetProvider.ACTION_SELECT_MODE
            putExtra(EqualizerWidgetProvider.EXTRA_PRESET_INDEX, EqualizerMode.BASS_BOOST.presetIndex)
        }
        receiver.onReceive(context, disableIntent)
        assertEquals("0", provider.nextQueryResult)
    }

    @Test
    fun modeSelectReceiver_writeFailureShowsToastAndPreservesNullOrActiveModeInWidget() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val provider = FakeSoundAliveProvider.register(initialIndex = 6).apply {
            returnNullOnInsert = true
        }
        val shadowWidgetManager = shadowOf(AppWidgetManager.getInstance(context))
        val component = ComponentName(context, EqualizerWidgetProvider::class.java)
        shadowWidgetManager.createWidgets(EqualizerWidgetProvider::class.java, R.layout.widget_equalizer, 1)
        val widgetIds = AppWidgetManager.getInstance(context).getAppWidgetIds(component)
        assertEquals(1, widgetIds.size)

        val receiver = EqualizerModeSelectReceiver()
        val intent = Intent(context, EqualizerModeSelectReceiver::class.java).apply {
            action = EqualizerWidgetProvider.ACTION_SELECT_MODE
            putExtra(EqualizerWidgetProvider.EXTRA_PRESET_INDEX, EqualizerMode.DYNAMIC.presetIndex)
        }
        receiver.onReceive(context, intent)

        assertEquals("6", provider.nextQueryResult)
        assertEquals(
            context.getString(R.string.error_update_failed),
            ShadowToast.getTextOfLatestToast(),
        )

        val widgetView = shadowWidgetManager.getViewFor(widgetIds[0])
        assertEquals(View.INVISIBLE, widgetView.findViewById<View>(R.id.indicator_dynamic).visibility)
        assertEquals(View.INVISIBLE, widgetView.findViewById<View>(R.id.indicator_balanced).visibility)
    }

    @Test
    fun modeSelectReceiver_ignoresInvalidOrMissingPresetExtra() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val provider = FakeSoundAliveProvider.register(initialIndex = 2)
        val receiver = EqualizerModeSelectReceiver()

        val badIndices = listOf(-1, 6, 99, null)
        for (badIndex in badIndices) {
            val intent = Intent(context, EqualizerModeSelectReceiver::class.java).apply {
                action = EqualizerWidgetProvider.ACTION_SELECT_MODE
                if (badIndex != null) {
                    putExtra(EqualizerWidgetProvider.EXTRA_PRESET_INDEX, badIndex)
                }
            }
            receiver.onReceive(context, intent)
            assertEquals("2", provider.nextQueryResult)
            assertNull(ShadowToast.getLatestToast())
        }
    }

    @Test
    fun widgetProvider_updatesBoundWidgetsOnUpdateOptionsChangedAndPackageReplaced() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val provider = FakeSoundAliveProvider.register(initialIndex = EqualizerMode.CLEAR.presetIndex)
        val appWidgetManager = AppWidgetManager.getInstance(context)
        val shadowWidgetManager = shadowOf(appWidgetManager)
        val component = ComponentName(context, EqualizerWidgetProvider::class.java)
        shadowWidgetManager.createWidgets(EqualizerWidgetProvider::class.java, R.layout.widget_equalizer, 2)
        val widgetIds = appWidgetManager.getAppWidgetIds(component)
        assertEquals(2, widgetIds.size)

        val widgetProvider = EqualizerWidgetProvider()
        widgetProvider.onUpdate(context, appWidgetManager, widgetIds)
        for (widgetId in widgetIds) {
            assertEquals(
                View.VISIBLE,
                shadowWidgetManager.getViewFor(widgetId).findViewById<View>(R.id.indicator_clear).visibility,
            )
        }

        provider.nextQueryResult = EqualizerMode.SMOOTH.presetIndex.toString()
        widgetProvider.onAppWidgetOptionsChanged(context, appWidgetManager, widgetIds[0], Bundle())
        assertEquals(
            View.VISIBLE,
            shadowWidgetManager.getViewFor(widgetIds[0]).findViewById<View>(R.id.indicator_smooth).visibility,
        )

        provider.nextQueryResult = EqualizerMode.CUSTOM.presetIndex.toString()
        widgetProvider.onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        for (widgetId in widgetIds) {
            assertEquals(
                View.VISIBLE,
                shadowWidgetManager.getViewFor(widgetId).findViewById<View>(R.id.indicator_custom).visibility,
            )
        }
    }

    @Test
    fun manifest_keepsModeSelectReceiverUnexportedAndWidgetProviderWithoutSelectAction() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val pm = context.packageManager

        val modeReceiverInfo = pm.getReceiverInfo(
            ComponentName(context, EqualizerModeSelectReceiver::class.java),
            PackageManager.GET_META_DATA,
        )
        assertFalse(modeReceiverInfo.exported)

        val widgetReceiverInfo = pm.getReceiverInfo(
            ComponentName(context, EqualizerWidgetProvider::class.java),
            PackageManager.GET_META_DATA,
        )
        assertTrue(widgetReceiverInfo.exported)

        val actionMatches = pm.queryBroadcastReceivers(
            Intent(EqualizerWidgetProvider.ACTION_SELECT_MODE),
            0,
        )
        assertTrue(actionMatches.none { it.activityInfo.name == EqualizerWidgetProvider::class.java.name })
    }

    @Test
    fun buildRemoteViews_wiresDistinctImmutableBroadcastPendingIntentsToModeSelectReceiver() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val remoteViews = EqualizerWidgetProvider.buildRemoteViews(context, EqualizerMode.BALANCED)
        val root = remoteViews.apply(context, FrameLayout(context))
        val expectedComponent = ComponentName(context, EqualizerModeSelectReceiver::class.java)

        val modeButtons = listOf(
            EqualizerMode.BALANCED to R.id.btn_balanced,
            EqualizerMode.BASS_BOOST to R.id.btn_bass_boost,
            EqualizerMode.SMOOTH to R.id.btn_smooth,
            EqualizerMode.DYNAMIC to R.id.btn_dynamic,
            EqualizerMode.CLEAR to R.id.btn_clear,
            EqualizerMode.CUSTOM to R.id.btn_custom,
        )

        val seenPendingIntents = mutableSetOf<PendingIntent>()
        for ((mode, buttonId) in modeButtons) {
            val button = root.findViewById<View>(buttonId)
            assertTrue("Expected click listener on $mode button", button.hasOnClickListeners())

            val pendingIntent = PendingIntent.getBroadcast(
                context,
                mode.presetIndex,
                Intent(context, EqualizerModeSelectReceiver::class.java).apply {
                    action = EqualizerWidgetProvider.ACTION_SELECT_MODE
                },
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            assertNotNull("Expected broadcast PendingIntent for $mode", pendingIntent)
            assertTrue("Expected distinct PendingIntent per mode", seenPendingIntents.add(pendingIntent!!))

            val shadowPi = shadowOf(pendingIntent)
            assertTrue((shadowPi.flags and PendingIntent.FLAG_IMMUTABLE) != 0)
            assertEquals(expectedComponent, shadowPi.savedIntent.component)
            assertEquals(EqualizerWidgetProvider.ACTION_SELECT_MODE, shadowPi.savedIntent.action)
            assertEquals(
                mode.presetIndex,
                shadowPi.savedIntent.getIntExtra(EqualizerWidgetProvider.EXTRA_PRESET_INDEX, -1),
            )
        }
    }

    @Test
    fun buildRemoteViews_survivesParcelRoundTripAndAppliesCleanly() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val original = EqualizerWidgetProvider.buildRemoteViews(context, EqualizerMode.CUSTOM)

        val parcel = Parcel.obtain()
        try {
            original.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            val restored = RemoteViews.CREATOR.createFromParcel(parcel)
            val root = restored.apply(context, FrameLayout(context))
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.indicator_custom).visibility)
            assertEquals(View.INVISIBLE, root.findViewById<View>(R.id.indicator_balanced).visibility)
        } finally {
            parcel.recycle()
        }
    }
}
