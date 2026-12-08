package com.master.vocab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import java.util.Locale

class VocabTtsService : Service(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val queueList = mutableListOf<Pair<String, String>>()
    private var currentIndex = 0
    private var isPlaying = false
    private var isLoopAll = false

    companion object {
        const val CHANNEL_ID = "vocab_master_tts_channel"
        const val NOTIF_ID = 2001
        const val ACTION_PLAY = "ACTION_PLAY"
        const val ACTION_STOP = "ACTION_STOP"
        const val EXTRA_QUEUE = "EXTRA_QUEUE"
        const val EXTRA_LOOP_ALL = "EXTRA_LOOP_ALL"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VocabMaster::ScreenOffWakeLock")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            tts?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (isPlaying) {
                        currentIndex++
                        playNext()
                    }
                }
                override fun onError(utteranceId: String?) {
                    if (isPlaying) {
                        currentIndex++
                        playNext()
                    }
                }
            })
            if (isPlaying && queueList.isNotEmpty()) {
                playNext()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                val jsonStr = intent.getStringExtra(EXTRA_QUEUE) ?: "[]"
                isLoopAll = intent.getBooleanExtra(EXTRA_LOOP_ALL, false)
                parseQueue(jsonStr)
                startForeground(NOTIF_ID, buildNotification("화면 꺼짐 블루투스 영단어 듣기 중"))
                if (wakeLock?.isHeld == false) {
                    wakeLock?.acquire(180 * 60 * 1000L)
                }
                isPlaying = true
                currentIndex = 0
                if (isTtsReady) {
                    playNext()
                }
            }
            ACTION_STOP -> {
                stopAll()
            }
        }
        return START_NOT_STICKY
    }

    private fun parseQueue(jsonStr: String) {
        queueList.clear()
        try {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val text = obj.optString("text", "")
                val lang = obj.optString("lang", "en-US")
                if (text.isNotEmpty()) {
                    queueList.add(Pair(text, lang))
                }
            }
        } catch (_: Exception) {}
    }

    private fun playNext() {
        if (!isPlaying || queueList.isEmpty()) {
            stopAll()
            return
        }
        if (currentIndex >= queueList.size) {
            if (isLoopAll) {
                currentIndex = 0
            } else {
                stopAll()
                return
            }
        }
        val (text, lang) = queueList[currentIndex]
        val locale = if (lang.startsWith("ko")) Locale.KOREAN else Locale.US
        tts?.language = locale
        tts?.setSpeechRate(if (lang.startsWith("ko")) 1.0f else 0.92f)
        val params = Bundle()
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "vocab_bg_$currentIndex")
    }

    private fun stopAll() {
        isPlaying = false
        tts?.stop()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, VocabTtsService::class.java).apply {
            action = ACTION_STOP
        }
        val pendingStop = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("영단어 마스터")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingOpen)
            .addAction(android.R.drawable.ic_media_pause, "정지", pendingStop)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "영단어 음성 백그라운드 재생",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopAll()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
