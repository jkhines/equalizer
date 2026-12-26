package com.jkhines.equalizer

import android.appwidget.AppWidgetManager
import android.os.Parcel
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SoundAliveDeviceIntegrationTest {

    @Test
    fun cyclesAllSixEqualizerModesTogglesOffAndRestoresOriginalPreset() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val gateway = ContentResolverSoundAliveGateway(context.contentResolver)
        val controller = EqualizerController(gateway)

        val originalIndex = gateway.readPresetIndex()
        assertNotNull("Expected SoundAlive SAContentProvider to return an integer preset", originalIndex)

        try {
            for (mode in EqualizerMode.entries) {
                // Force an initial write to Balanced before enabling non-Balanced modes.
                assertTrue(gateway.writePresetIndex(EqualizerMode.BALANCED.presetIndex))
                val enabled = controller.onModeTapped(mode)
                assertTrue("Expected write to succeed for ${mode.label}", enabled.applied)
                assertEquals(mode, controller.getActiveMode())

                if (mode != EqualizerMode.BALANCED) {
                    val disabled = controller.onModeTapped(mode)
                    assertTrue("Expected disable toggle to succeed for ${mode.label}", disabled.applied)
                    assertEquals(EqualizerMode.BALANCED, controller.getActiveMode())
                }

                val remoteViews = EqualizerWidgetProvider.buildRemoteViews(context, mode)
                val parcel = Parcel.obtain()
                try {
                    remoteViews.writeToParcel(parcel, 0)
                    parcel.setDataPosition(0)
                    val restored = RemoteViews.CREATOR.createFromParcel(parcel)
                    val inflated = restored.apply(context, FrameLayout(context))
                    assertNotNull(inflated)
                } finally {
                    parcel.recycle()
                }
            }
        } finally {
            if (originalIndex != null) {
                assertTrue(gateway.writePresetIndex(originalIndex))
            }
        }
    }

    @Test
    fun widgetProviderRegistersWithPreviewImage() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val manager = AppWidgetManager.getInstance(context)
        val providers = manager.getInstalledProvidersForPackage(context.packageName, null)
        val provider = providers.firstOrNull {
            it.provider.className == EqualizerWidgetProvider::class.java.name
        }
        assertNotNull("Expected EqualizerWidgetProvider to be registered", provider)
        assertNotNull("Expected static previewImage drawable to load", provider!!.loadPreviewImage(context, 0))
    }
}
