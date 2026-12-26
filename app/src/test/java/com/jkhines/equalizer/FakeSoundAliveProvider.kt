package com.jkhines.equalizer

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.robolectric.shadows.ShadowContentResolver

/** Shared in-memory Robolectric ContentProvider double for SoundAlive SAContentProvider tests. */
internal class FakeSoundAliveProvider : ContentProvider() {
    var nextQueryResult: String? = "0"
    var returnEmptyCursor = false
    var returnNullCursor = false
    var returnNullOnInsert = false
    var throwOnInsert: RuntimeException? = null
    var lastProjection: Array<out String>? = null
    var lastInsertedValues: ContentValues? = null

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        lastProjection = projection
        if (returnNullCursor) return null
        val cursor = MatrixCursor(arrayOf("Result"))
        if (!returnEmptyCursor) {
            cursor.addRow(arrayOf(nextQueryResult))
        }
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        throwOnInsert?.let { throw it }
        lastInsertedValues = values?.let { ContentValues(it) }
        if (returnNullOnInsert) return null
        val raw = values?.get(ContentResolverSoundAliveGateway.KEY_EQUALIZER_PRESET_INDEX)?.toString()
        if (raw != null) {
            nextQueryResult = raw
        }
        return uri
    }

    override fun getType(uri: Uri): String? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        fun register(initialIndex: Int = 0): FakeSoundAliveProvider {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val provider = FakeSoundAliveProvider().apply {
                nextQueryResult = initialIndex.toString()
            }
            val info = ProviderInfo().apply {
                authority = ContentResolverSoundAliveGateway.AUTHORITY
                name = FakeSoundAliveProvider::class.java.name
            }
            provider.attachInfo(context, info)
            ShadowContentResolver.registerProviderInternal(
                ContentResolverSoundAliveGateway.AUTHORITY,
                provider,
            )
            return provider
        }
    }
}
