package com.jkhines.equalizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EqualizerControllerTest {

    private class FakeSoundAliveGateway(
        var currentIndex: Int? = 0,
        var writeResult: Boolean = true,
    ) : SoundAliveGateway {
        val writtenIndices = mutableListOf<Int>()

        override fun readPresetIndex(): Int? = currentIndex

        override fun writePresetIndex(index: Int): Boolean {
            writtenIndices.add(index)
            if (writeResult) {
                currentIndex = index
            }
            return writeResult
        }
    }

    @Test
    fun entries_containsSixModesInOrderAndExcludesTrebleBoost() {
        val expected = listOf(
            0 to "Balanced",
            1 to "Bass boost",
            2 to "Smooth",
            3 to "Dynamic",
            4 to "Clear",
            5 to "Custom",
        )
        val actual = EqualizerMode.entries.map { it.presetIndex to it.label }
        assertEquals(expected, actual)
        assertNull(EqualizerMode.fromPresetIndex(6))
    }

    @Test
    fun getActiveMode_mapsIndicesZeroThroughFiveAndReturnsNullForTrebleBoostOrMissing() {
        val gateway = FakeSoundAliveGateway()
        val controller = EqualizerController(gateway)

        val expectedByIndex = mapOf(
            0 to EqualizerMode.BALANCED,
            1 to EqualizerMode.BASS_BOOST,
            2 to EqualizerMode.SMOOTH,
            3 to EqualizerMode.DYNAMIC,
            4 to EqualizerMode.CLEAR,
            5 to EqualizerMode.CUSTOM,
        )
        for ((index, expectedMode) in expectedByIndex) {
            gateway.currentIndex = index
            assertEquals(expectedMode, controller.getActiveMode())
        }

        gateway.currentIndex = 6
        assertNull(controller.getActiveMode())

        gateway.currentIndex = null
        assertNull(controller.getActiveMode())
    }

    @Test
    fun onModeTapped_enablesInactiveMode() {
        val gateway = FakeSoundAliveGateway(currentIndex = 0)
        val controller = EqualizerController(gateway)

        val result = controller.onModeTapped(EqualizerMode.BASS_BOOST)

        assertTrue(result.applied)
        assertEquals(EqualizerMode.BASS_BOOST, result.activeMode)
        assertEquals(listOf(1), gateway.writtenIndices)
    }

    @Test
    fun onModeTapped_disablesActiveNonBalancedModeBackToBalanced() {
        val gateway = FakeSoundAliveGateway(currentIndex = 1)
        val controller = EqualizerController(gateway)

        val result = controller.onModeTapped(EqualizerMode.BASS_BOOST)

        assertTrue(result.applied)
        assertEquals(EqualizerMode.BALANCED, result.activeMode)
        assertEquals(listOf(0), gateway.writtenIndices)
    }

    @Test
    fun onModeTapped_keepsBalancedWhenBalancedIsAlreadyActive() {
        val gateway = FakeSoundAliveGateway(currentIndex = 0)
        val controller = EqualizerController(gateway)

        val result = controller.onModeTapped(EqualizerMode.BALANCED)

        assertTrue(result.applied)
        assertEquals(EqualizerMode.BALANCED, result.activeMode)
        assertEquals(listOf(0), gateway.writtenIndices)
    }

    @Test
    fun onModeTapped_switchesToCustomAndTogglesCustomOff() {
        val gateway = FakeSoundAliveGateway(currentIndex = 4)
        val controller = EqualizerController(gateway)

        val first = controller.onModeTapped(EqualizerMode.CUSTOM)
        assertTrue(first.applied)
        assertEquals(EqualizerMode.CUSTOM, first.activeMode)

        val second = controller.onModeTapped(EqualizerMode.CUSTOM)
        assertTrue(second.applied)
        assertEquals(EqualizerMode.BALANCED, second.activeMode)
        assertEquals(listOf(5, 0), gateway.writtenIndices)
    }

    @Test
    fun onModeTapped_enablesDynamicWhenTrebleBoostIsActive() {
        val gateway = FakeSoundAliveGateway(currentIndex = 6)
        val controller = EqualizerController(gateway)

        val result = controller.onModeTapped(EqualizerMode.DYNAMIC)

        assertTrue(result.applied)
        assertEquals(EqualizerMode.DYNAMIC, result.activeMode)
        assertEquals(listOf(3), gateway.writtenIndices)
    }

    @Test
    fun onModeTapped_preservesCurrentModeWhenGatewayWriteFails() {
        val gateway = FakeSoundAliveGateway(currentIndex = 2, writeResult = false)
        val controller = EqualizerController(gateway)

        val result = controller.onModeTapped(EqualizerMode.CLEAR)

        assertFalse(result.applied)
        assertEquals(EqualizerMode.SMOOTH, result.activeMode)
        assertEquals(listOf(4), gateway.writtenIndices)
    }
}
