package com.jkhines.equalizer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews

/** Home screen AppWidgetProvider rendering the 6x1 Samsung SoundAlive equalizer bar. */
class EqualizerWidgetProvider : AppWidgetProvider() {

    private fun controller(context: Context): EqualizerController =
        EqualizerController(ContentResolverSoundAliveGateway(context.contentResolver))

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val activeMode = controller(context).getActiveMode()
        appWidgetManager.updateAppWidget(appWidgetIds, buildRemoteViews(context, activeMode))
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val activeMode = controller(context).getActiveMode()
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, activeMode))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            refreshAllWidgets(context, controller(context).getActiveMode())
        }
    }

    companion object {
        const val ACTION_SELECT_MODE = "com.jkhines.equalizer.ACTION_SELECT_MODE"
        const val EXTRA_PRESET_INDEX = "com.jkhines.equalizer.EXTRA_PRESET_INDEX"

        private data class ModeViews(
            val mode: EqualizerMode,
            val buttonId: Int,
            val iconId: Int,
            val labelId: Int,
            val indicatorId: Int,
            val labelResId: Int,
        )

        private val MODE_VIEWS = listOf(
            ModeViews(
                mode = EqualizerMode.BALANCED,
                buttonId = R.id.btn_balanced,
                iconId = R.id.icon_balanced,
                labelId = R.id.label_balanced,
                indicatorId = R.id.indicator_balanced,
                labelResId = R.string.mode_balanced,
            ),
            ModeViews(
                mode = EqualizerMode.BASS_BOOST,
                buttonId = R.id.btn_bass_boost,
                iconId = R.id.icon_bass_boost,
                labelId = R.id.label_bass_boost,
                indicatorId = R.id.indicator_bass_boost,
                labelResId = R.string.mode_bass_boost,
            ),
            ModeViews(
                mode = EqualizerMode.SMOOTH,
                buttonId = R.id.btn_smooth,
                iconId = R.id.icon_smooth,
                labelId = R.id.label_smooth,
                indicatorId = R.id.indicator_smooth,
                labelResId = R.string.mode_smooth,
            ),
            ModeViews(
                mode = EqualizerMode.DYNAMIC,
                buttonId = R.id.btn_dynamic,
                iconId = R.id.icon_dynamic,
                labelId = R.id.label_dynamic,
                indicatorId = R.id.indicator_dynamic,
                labelResId = R.string.mode_dynamic,
            ),
            ModeViews(
                mode = EqualizerMode.CLEAR,
                buttonId = R.id.btn_clear,
                iconId = R.id.icon_clear,
                labelId = R.id.label_clear,
                indicatorId = R.id.indicator_clear,
                labelResId = R.string.mode_clear,
            ),
            ModeViews(
                mode = EqualizerMode.CUSTOM,
                buttonId = R.id.btn_custom,
                iconId = R.id.icon_custom,
                labelId = R.id.label_custom,
                indicatorId = R.id.indicator_custom,
                labelResId = R.string.mode_custom,
            ),
        )

        /** Builds RemoteViews for the 6x1 widget bar reflecting [activeMode]. */
        fun buildRemoteViews(context: Context, activeMode: EqualizerMode?): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_equalizer)

            for (entry in MODE_VIEWS) {
                val isActive = entry.mode == activeMode
                // Pass color resource IDs so launchers resolve Day/Night themes at apply time.
                val fgColorRes = if (isActive) R.color.widget_active_fg else R.color.widget_inactive_fg
                val labelText = context.getString(entry.labelResId)
                val styledLabel: CharSequence = if (isActive) {
                    SpannableString(labelText).apply {
                        setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                } else {
                    labelText
                }

                views.setInt(
                    entry.buttonId,
                    "setBackgroundResource",
                    if (isActive) R.drawable.widget_item_active_bg else R.drawable.widget_item_inactive_bg,
                )
                views.setColor(entry.iconId, "setColorFilter", fgColorRes)
                views.setColor(entry.labelId, "setTextColor", fgColorRes)
                views.setTextViewText(entry.labelId, styledLabel)
                views.setViewVisibility(
                    entry.indicatorId,
                    if (isActive) View.VISIBLE else View.INVISIBLE,
                )

                val contentDesc = when {
                    isActive && entry.mode == EqualizerMode.BALANCED ->
                        context.getString(R.string.a11y_balanced_active)
                    isActive ->
                        context.getString(R.string.a11y_mode_active, labelText)
                    else ->
                        context.getString(R.string.a11y_mode_inactive, labelText)
                }
                views.setContentDescription(entry.buttonId, contentDesc)
                views.setOnClickPendingIntent(entry.buttonId, createModePendingIntent(context, entry.mode))
            }

            return views
        }

        /** Updates every placed instance of this widget with [activeMode]. */
        fun refreshAllWidgets(context: Context, activeMode: EqualizerMode?) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val component = ComponentName(context, EqualizerWidgetProvider::class.java)
            val widgetIds = manager.getAppWidgetIds(component)
            if (widgetIds.isEmpty()) return

            manager.updateAppWidget(widgetIds, buildRemoteViews(context, activeMode))
        }

        private fun createModePendingIntent(context: Context, mode: EqualizerMode): PendingIntent {
            val intent = Intent(context, EqualizerModeSelectReceiver::class.java).apply {
                action = ACTION_SELECT_MODE
                putExtra(EXTRA_PRESET_INDEX, mode.presetIndex)
            }
            return PendingIntent.getBroadcast(
                context,
                mode.presetIndex,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
