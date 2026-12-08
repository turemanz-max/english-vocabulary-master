package com.master.vocab

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews

class VocabWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_WIDGET_PLAY_PAUSE = "com.master.vocab.WIDGET_PLAY_PAUSE"
        const val ACTION_WIDGET_NEXT = "com.master.vocab.WIDGET_NEXT"
        const val ACTION_WIDGET_PREV = "com.master.vocab.WIDGET_PREV"
        const val ACTION_WIDGET_STOP = "com.master.vocab.WIDGET_STOP"

        fun updateAllWidgets(context: Context, word: String, meaning: String, isPlaying: Boolean) {
            val prefs = context.getSharedPreferences("VocabWidgetState", Context.MODE_PRIVATE)
            prefs.edit()
                .putString("word", word)
                .putString("meaning", meaning)
                .putBoolean("isPlaying", isPlaying)
                .apply()

            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, VocabWidgetProvider::class.java))
            for (id in ids) {
                updateSingleWidget(context, manager, id, word, meaning, isPlaying)
            }
        }

        private fun updateSingleWidget(
            context: Context,
            manager: AppWidgetManager,
            appWidgetId: Int,
            word: String,
            meaning: String,
            isPlaying: Boolean
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_vocab_player)
            views.setTextViewText(R.id.widget_word, word)
            views.setTextViewText(R.id.widget_meaning, meaning)
            views.setTextViewText(R.id.widget_btn_play, if (isPlaying) "⏸" else "▶")

            val openIntent = Intent(context, MainActivity::class.java)
            val openPending = PendingIntent.getActivity(
                context, 10, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_text_area, openPending)

            views.setOnClickPendingIntent(
                R.id.widget_btn_prev,
                buildBroadcastPending(context, ACTION_WIDGET_PREV, 11)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_play,
                buildBroadcastPending(context, ACTION_WIDGET_PLAY_PAUSE, 12)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_next,
                buildBroadcastPending(context, ACTION_WIDGET_NEXT, 13)
            )

            manager.updateAppWidget(appWidgetId, views)
        }

        private fun buildBroadcastPending(context: Context, actionStr: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, VocabWidgetProvider::class.java).apply {
                action = actionStr
            }
            return PendingIntent.getBroadcast(
                context, reqCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val prefs = context.getSharedPreferences("VocabWidgetState", Context.MODE_PRIVATE)
        val word = prefs.getString("word", "영단어 마스터") ?: "영단어 마스터"
        val meaning = prefs.getString("meaning", "재생 버튼을 눌러 단어 듣기 시작") ?: "재생 버튼을 눌러 단어 듣기 시작"
        val isPlaying = prefs.getBoolean("isPlaying", false)
        for (id in appWidgetIds) {
            updateSingleWidget(context, appWidgetManager, id, word, meaning, isPlaying)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        val serviceAction = when (action) {
            ACTION_WIDGET_PLAY_PAUSE -> VocabTtsService.ACTION_TOGGLE_PLAY_PAUSE
            ACTION_WIDGET_NEXT -> VocabTtsService.ACTION_NEXT_WORD
            ACTION_WIDGET_PREV -> VocabTtsService.ACTION_PREV_WORD
            ACTION_WIDGET_STOP -> VocabTtsService.ACTION_STOP
            else -> null
        } ?: return

        val svcIntent = Intent(context, VocabTtsService::class.java).apply {
            this.action = serviceAction
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(svcIntent)
        } else {
            context.startService(svcIntent)
        }
    }
}
