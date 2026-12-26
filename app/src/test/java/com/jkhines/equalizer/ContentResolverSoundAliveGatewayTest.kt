package com.jkhines.equalizer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContentResolverSoundAliveGatewayTest {

    @Test
    fun readPresetIndex_queriesSoundAliveAndParsesNumericResult() {
        val provider = FakeSoundAliveProvider.register()
        val gateway = ContentResolverSoundAliveGateway(
            ApplicationProvider.getApplicationContext<Application>().contentResolver,
        )

        for (index in 0..6) {
            provider.nextQueryResult = index.toString()
            assertEquals(index, gateway.readPresetIndex())
            assertEquals(listOf("EQUALIZER_PRESET_INDEX"), provider.lastProjection?.toList())
        }
    }

    @Test
    fun readPresetIndex_returnsNullWhenMissingEmptyOrNonNumeric() {
        val contentResolver =
            ApplicationProvider.getApplicationContext<Application>().contentResolver
        val gateway = ContentResolverSoundAliveGateway(contentResolver)

        // No provider registered yet
        assertNull(gateway.readPresetIndex())

        val provider = FakeSoundAliveProvider.register()
        provider.returnNullCursor = true
        assertNull(gateway.readPresetIndex())

        provider.returnNullCursor = false
        provider.returnEmptyCursor = true
        assertNull(gateway.readPresetIndex())

        provider.returnEmptyCursor = false
        provider.nextQueryResult = "not-a-number"
        assertNull(gateway.readPresetIndex())
    }

    @Test
    fun writePresetIndex_insertsEqualizerPresetAndHandlesFailures() {
        val contentResolver =
            ApplicationProvider.getApplicationContext<Application>().contentResolver
        val gateway = ContentResolverSoundAliveGateway(contentResolver)

        // No provider registered
        assertFalse(gateway.writePresetIndex(1))

        val provider = FakeSoundAliveProvider.register()
        assertTrue(gateway.writePresetIndex(5))
        assertEquals(5, provider.lastInsertedValues?.getAsInteger("EQUALIZER_PRESET_INDEX"))
        assertEquals(5, gateway.readPresetIndex())

        provider.returnNullOnInsert = true
        assertFalse(gateway.writePresetIndex(2))

        provider.returnNullOnInsert = false
        provider.throwOnInsert = SecurityException("denied")
        assertFalse(gateway.writePresetIndex(3))

        provider.throwOnInsert = IllegalArgumentException("bad uri")
        assertFalse(gateway.writePresetIndex(4))
    }
}
