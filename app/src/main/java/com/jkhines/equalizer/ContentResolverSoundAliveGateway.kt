package com.jkhines.equalizer

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.RemoteException

/** Reads and writes active SoundAlive equalizer presets through SAContentProvider. */
class ContentResolverSoundAliveGateway(
    private val contentResolver: ContentResolver,
) : SoundAliveGateway {

    override fun readPresetIndex(): Int? {
        return try {
            contentResolver.query(
                PROVIDER_URI,
                arrayOf(KEY_EQUALIZER_PRESET_INDEX),
                null,
                null,
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return null
                cursor.getString(0)?.trim()?.toIntOrNull()
            }
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override fun writePresetIndex(index: Int): Boolean {
        val values = ContentValues().apply {
            put(KEY_EQUALIZER_PRESET_INDEX, index)
        }
        return try {
            contentResolver.acquireUnstableContentProviderClient(PROVIDER_URI)?.use { client ->
                client.insert(PROVIDER_URI, values) != null
            } ?: false
        } catch (_: RemoteException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    companion object {
        const val AUTHORITY = "com.sec.android.app.soundalive.compatibility.SAContentProvider"
        val PROVIDER_URI: Uri = Uri.parse("content://$AUTHORITY")
        const val KEY_EQUALIZER_PRESET_INDEX = "EQUALIZER_PRESET_INDEX"
    }
}
