package com.jkhines.equalizer

/** Boundary interface for reading and writing the active SoundAlive equalizer preset index. */
interface SoundAliveGateway {
    fun readPresetIndex(): Int?

    fun writePresetIndex(index: Int): Boolean
}
