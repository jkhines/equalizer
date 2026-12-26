package com.jkhines.equalizer

/** SoundAlive equalizer presets exposed by the widget, omitting Treble boost (index 6). */
enum class EqualizerMode(
    val presetIndex: Int,
    val label: String,
) {
    BALANCED(presetIndex = 0, label = "Balanced"),
    BASS_BOOST(presetIndex = 1, label = "Bass boost"),
    SMOOTH(presetIndex = 2, label = "Smooth"),
    DYNAMIC(presetIndex = 3, label = "Dynamic"),
    CLEAR(presetIndex = 4, label = "Clear"),
    CUSTOM(presetIndex = 5, label = "Custom"),
    ;

    companion object {
        fun fromPresetIndex(index: Int): EqualizerMode? =
            entries.firstOrNull { it.presetIndex == index }
    }
}
