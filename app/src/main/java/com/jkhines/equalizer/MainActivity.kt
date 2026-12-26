package com.jkhines.equalizer

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast

/** Companion screen to test equalizer modes, pin the 6x1 widget, or open Samsung Equalizer. */
class MainActivity : Activity() {

    private lateinit var controller: EqualizerController
    private lateinit var statusText: TextView
    private lateinit var previewContainer: FrameLayout

    private val soundAliveObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            refreshUiAndWidgets()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        controller = EqualizerController(ContentResolverSoundAliveGateway(contentResolver))
        statusText = findViewById(R.id.status_text)
        previewContainer = findViewById(R.id.widget_preview_container)

        findViewById<Button>(R.id.btn_add_widget).setOnClickListener {
            requestPinWidget()
        }
        findViewById<Button>(R.id.btn_open_samsung_eq).setOnClickListener {
            openSamsungEqualizer()
        }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(
            ContentResolverSoundAliveGateway.PROVIDER_URI,
            true,
            soundAliveObserver,
        )
    }

    override fun onResume() {
        super.onResume()
        refreshUiAndWidgets()
    }

    override fun onStop() {
        super.onStop()
        contentResolver.unregisterContentObserver(soundAliveObserver)
    }

    private fun refreshUiAndWidgets() {
        val activeMode = controller.getActiveMode()
        statusText.text = if (activeMode != null) {
            getString(R.string.status_active_format, activeMode.label)
        } else {
            getString(R.string.status_treble_or_other)
        }

        val remoteViews = EqualizerWidgetProvider.buildRemoteViews(this, activeMode)
        previewContainer.removeAllViews()
        previewContainer.addView(remoteViews.apply(this, previewContainer))

        EqualizerWidgetProvider.refreshAllWidgets(this, activeMode)
    }

    private fun requestPinWidget() {
        val manager = AppWidgetManager.getInstance(this)
        val provider = ComponentName(this, EqualizerWidgetProvider::class.java)
        if (manager != null && manager.isRequestPinAppWidgetSupported) {
            val preview = EqualizerWidgetProvider.buildRemoteViews(this, controller.getActiveMode())
            val extras = Bundle().apply {
                putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, preview)
            }
            val accepted = manager.requestPinAppWidget(provider, extras, null)
            if (!accepted) {
                Toast.makeText(this, R.string.pin_widget_unsupported, Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, R.string.pin_widget_unsupported, Toast.LENGTH_LONG).show()
        }
    }

    private fun openSamsungEqualizer() {
        val intent = Intent().apply {
            component = ComponentName(
                "com.sec.android.app.soundalive",
                "com.sec.android.app.soundalive.activity.EqualizerActivity",
            )
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.open_samsung_eq_failed, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.open_samsung_eq_failed, Toast.LENGTH_SHORT).show()
        }
    }
}
