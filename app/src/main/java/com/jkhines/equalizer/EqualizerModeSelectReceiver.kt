package com.jkhines.equalizer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** Internal receiver handling widget mode-selection PendingIntents without exporting ACTION_SELECT_MODE. */
class EqualizerModeSelectReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != EqualizerWidgetProvider.ACTION_SELECT_MODE) return
        val presetIndex = intent.getIntExtra(EqualizerWidgetProvider.EXTRA_PRESET_INDEX, -1)
        val tappedMode = EqualizerMode.fromPresetIndex(presetIndex) ?: return
        val controller = EqualizerController(ContentResolverSoundAliveGateway(context.contentResolver))
        val result = controller.onModeTapped(tappedMode)
        if (!result.applied) {
            Toast.makeText(
                context,
                R.string.error_update_failed,
                Toast.LENGTH_SHORT,
            ).show()
        }
        EqualizerWidgetProvider.refreshAllWidgets(context, result.activeMode)
    }
}
