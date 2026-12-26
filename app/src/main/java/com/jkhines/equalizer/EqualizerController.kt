package com.jkhines.equalizer

/** Result of attempting to toggle or select an equalizer mode. */
data class EqualizerResult(
    val activeMode: EqualizerMode?,
    val applied: Boolean,
)

/** Coordinates equalizer preset reads and enable/disable toggles against SoundAlive. */
class EqualizerController(
    private val gateway: SoundAliveGateway,
) {
    fun getActiveMode(): EqualizerMode? =
        gateway.readPresetIndex()?.let(EqualizerMode::fromPresetIndex)

    fun onModeTapped(mode: EqualizerMode): EqualizerResult {
        val currentMode = getActiveMode()
        val targetMode = if (mode != EqualizerMode.BALANCED && currentMode == mode) {
            EqualizerMode.BALANCED
        } else {
            mode
        }
        val applied = gateway.writePresetIndex(targetMode.presetIndex)
        return EqualizerResult(
            activeMode = if (applied) targetMode else currentMode,
            applied = applied,
        )
    }
}
