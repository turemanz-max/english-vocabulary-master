package com.master.vocab

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var webView: WebView
    private var quickTts: TextToSpeech? = null
    private var isQuickTtsReady = false
    private var isPageLoaded = false
    private var latestStatePayload: String? = null
    private var currentVoiceStyle: String = "default"

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != VocabTtsService.BROADCAST_STATE) return
            val cachePrefs = context?.getSharedPreferences("VocabServiceCache", Context.MODE_PRIVATE)
            val savedLevel = intent.getStringExtra("level") ?: (cachePrefs?.getString("last_level", "1") ?: "1")
            val savedSeqDay = intent.getIntExtra("seqDay", cachePrefs?.getInt("last_seq_day", 1) ?: 1)
            val savedSeqRangeMode = intent.getStringExtra("seqRangeMode") ?: (cachePrefs?.getString("last_seq_range_mode", "day") ?: "day")
            val json = JSONObject().apply {
                put("wordId", intent.getStringExtra("wordId") ?: "")
                put("word", intent.getStringExtra("word") ?: "")
                put("meaning", intent.getStringExtra("meaning") ?: "")
                put("wordIndex", intent.getIntExtra("wordIndex", 0))
                put("totalWords", intent.getIntExtra("totalWords", 0))
                put("currentRepeat", intent.getIntExtra("currentRepeat", 1))
                put("repeatCount", intent.getIntExtra("repeatCount", 5))
                put("isPlaying", intent.getBooleanExtra("isPlaying", false))
                put("isPaused", intent.getBooleanExtra("isPaused", false))
                put("stopped", intent.getBooleanExtra("stopped", false))
                put("level", savedLevel)
                put("seqDay", savedSeqDay)
                put("seqRangeMode", savedSeqRangeMode)
            }
            val payload = json.toString()
            latestStatePayload = payload
            pushStateToWebView(payload)
        }
    }

    private fun pushStateToWebView(payload: String?) {
        if (payload == null || !isPageLoaded) return
        runOnUiThread {
            webView.evaluateJavascript(
                "if(typeof window.onServiceStateUpdate === 'function'){ window.onServiceStateUpdate($payload); }",
                null
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            volumeControlStream = AudioManager.STREAM_MUSIC
            try {
                quickTts = TextToSpeech(this, this)
            } catch (_: Exception) {}
            requestNotificationPermissionIfNeeded()

            webView = WebView(this)
            setContentView(webView)

        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true
        settings.mediaPlaybackRequiresUserGesture = false

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                isPageLoaded = true
                pushStateToWebView(latestStatePayload)
                requestServiceState()
            }
        }
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(VocabBridge(this), "AndroidBridge")

        webView.loadUrl("file:///android_asset/vocab_master.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (::webView.isInitialized && webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })
        } catch (_: Exception) {
            try {
                val fallbackWv = WebView(this)
                fallbackWv.settings.javaScriptEnabled = true
                fallbackWv.settings.domStorageEnabled = true
                setContentView(fallbackWv)
                fallbackWv.loadUrl("file:///android_asset/vocab_master.html")
            } catch (_: Exception) {}
        }
    }

    private fun requestServiceState() {
        try {
            val intent = Intent(this, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_REQUEST_STATE
            }
            startService(intent)
        } catch (_: Exception) {}
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    1001
                )
            }
        }
    }

    private fun requestBluetoothPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
                    1002
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(VocabTtsService.BROADCAST_STATE)
        ContextCompat.registerReceiver(this, stateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        if (isPageLoaded) {
            requestServiceState()
        }
    }

    override fun onStop() {
        super.onStop()
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {}
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isQuickTtsReady = true
            quickTts?.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            quickTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    notifyQuickTtsDone(utteranceId ?: "")
                }
                override fun onError(utteranceId: String?) {
                    notifyQuickTtsDone(utteranceId ?: "")
                }
            })
        }
    }

    private fun notifyQuickTtsDone(uttId: String) {
        if (!isPageLoaded || uttId.isEmpty()) return
        val safeId = JSONObject.quote(uttId)
        runOnUiThread {
            webView.evaluateJavascript(
                "if(typeof window.onQuickTtsDone === 'function'){ window.onQuickTtsDone($safeId); }",
                null
            )
        }
    }

    override fun onDestroy() {
        quickTts?.stop()
        quickTts?.shutdown()
        super.onDestroy()
    }

    inner class VocabBridge(private val context: Context) {
        private val prefs = context.getSharedPreferences("VocabMasterStorage", Context.MODE_PRIVATE)

        @JavascriptInterface
        fun saveBackup(key: String, jsonValue: String) {
            prefs.edit().putString(key, jsonValue).apply()
        }

        @JavascriptInterface
        fun loadBackup(key: String): String {
            return prefs.getString(key, "") ?: ""
        }

        @JavascriptInterface
        fun setBtAutoPlay(enabled: Boolean) {
            prefs.edit().putBoolean("bt_auto_play", enabled).apply()
            if (enabled) {
                runOnUiThread { requestBluetoothPermissionIfNeeded() }
            }
        }

        @JavascriptInterface
        fun getBtAutoPlay(): Boolean {
            return prefs.getBoolean("bt_auto_play", false)
        }

        @JavascriptInterface
        fun requestPlaybackState() {
            runOnUiThread {
                pushStateToWebView(latestStatePayload)
                requestServiceState()
            }
        }

        private fun applyQuickVoiceStyle(locale: Locale) {
            val engine = quickTts ?: return
            engine.setPitch(1.0f)
            engine.language = locale
        }

        @JavascriptInterface
        fun openTtsSettings() {
            runOnUiThread {
                try {
                    val intent = Intent("com.android.settings.TTS_SETTINGS")
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                } catch (_: Exception) {}
            }
        }

        @JavascriptInterface
        fun openExternalDictionary(rawWord: String) {
            runOnUiThread {
                DictionaryHelper.openExternalDictionary(context, rawWord)
            }
        }

        @JavascriptInterface
        fun setVoiceStyle(style: String) {
            currentVoiceStyle = style
        }

        @JavascriptInterface
        fun speakQuick(text: String, lang: String, speed: Float) {
            speakQuickWithId(text, lang, speed, "quick_${System.currentTimeMillis()}")
        }

        @JavascriptInterface
        fun speakQuickWithId(text: String, lang: String, speed: Float, uttId: String) {
            runOnUiThread {
                if (!isQuickTtsReady || quickTts == null) {
                    notifyQuickTtsDone(uttId)
                    return@runOnUiThread
                }
                val safeSpeed = speed.coerceIn(0.5f, 1.4f)
                applyQuickVoiceStyle(if (lang.startsWith("ko")) Locale.KOREAN else Locale.US)
                quickTts?.setSpeechRate(if (lang.startsWith("ko")) safeSpeed else (safeSpeed * 0.95f).coerceIn(0.5f, 1.45f))
                quickTts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)
            }
        }

        @JavascriptInterface
        fun stopQuickTts() {
            runOnUiThread {
                quickTts?.stop()
            }
        }

        @JavascriptInterface
        fun cachePlaylist(wordsJson: String, order: String, enCount: Int, spellCount: Int, koCount: Int, speechSpeed: Float, repeats: Int, loopMode: String, speakExEn: Boolean, speakExKo: Boolean, voiceStyle: String, level: String = "1", seqDay: Int = 1, seqRangeMode: String = "day") {
            val cachePrefs = context.getSharedPreferences("VocabServiceCache", Context.MODE_PRIVATE)
            cachePrefs.edit()
                .putString("last_words", wordsJson)
                .putString("last_order", order)
                .putInt("last_en_count", enCount)
                .putInt("last_spell_count", spellCount)
                .putInt("last_ko_count", koCount)
                .putFloat("last_speech_speed", speechSpeed)
                .putInt("last_repeats", repeats)
                .putString("last_loop", loopMode)
                .putBoolean("last_speak_ex_en", speakExEn)
                .putBoolean("last_speak_ex_ko", speakExKo)
                .putString("last_voice_style", voiceStyle)
                .putString("last_level", level)
                .putInt("last_seq_day", seqDay)
                .putString("last_seq_range_mode", seqRangeMode)
                .apply()
        }

        @JavascriptInterface
        fun startUnifiedPlaylist(wordsJson: String, order: String, enCount: Int, spellCount: Int, koCount: Int, speechSpeed: Float, repeats: Int, loopMode: String, speakExEn: Boolean, speakExKo: Boolean, voiceStyle: String, level: String = "1", seqDay: Int = 1, seqRangeMode: String = "day") {
            try {
                context.getSharedPreferences("VocabServiceCache", Context.MODE_PRIVATE)
                    .edit()
                    .putString("last_words", wordsJson)
                    .putString("last_order", order)
                    .putInt("last_en_count", enCount)
                    .putInt("last_spell_count", spellCount)
                    .putInt("last_ko_count", koCount)
                    .putFloat("last_speech_speed", speechSpeed)
                    .putInt("last_repeats", repeats)
                    .putString("last_loop", loopMode)
                    .putBoolean("last_speak_ex_en", speakExEn)
                    .putBoolean("last_speak_ex_ko", speakExKo)
                    .putString("last_voice_style", voiceStyle)
                    .putString("last_level", level)
                    .putInt("last_seq_day", seqDay)
                    .putString("last_seq_range_mode", seqRangeMode)
                    .apply()
            } catch (_: Exception) {}
            val intent = Intent(context, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_START_PLAYLIST
                putExtra(VocabTtsService.EXTRA_ORDER, order)
                putExtra(VocabTtsService.EXTRA_EN_COUNT, enCount)
                putExtra(VocabTtsService.EXTRA_SPELL_COUNT, spellCount)
                putExtra(VocabTtsService.EXTRA_KO_COUNT, koCount)
                putExtra(VocabTtsService.EXTRA_SPEECH_SPEED, speechSpeed)
                putExtra(VocabTtsService.EXTRA_REPEATS, repeats)
                putExtra(VocabTtsService.EXTRA_LOOP_MODE, loopMode)
                putExtra(VocabTtsService.EXTRA_SPEAK_EX_EN, speakExEn)
                putExtra(VocabTtsService.EXTRA_SPEAK_EX_KO, speakExKo)
                putExtra(VocabTtsService.EXTRA_VOICE_STYLE, voiceStyle)
                putExtra("level", level)
                putExtra("seqDay", seqDay)
                putExtra("seqRangeMode", seqRangeMode)
            }
            startSvc(intent)
        }

        @JavascriptInterface
        fun updateOptions(order: String, enCount: Int, spellCount: Int, koCount: Int, speechSpeed: Float, repeats: Int, loopMode: String, speakExEn: Boolean, speakExKo: Boolean, voiceStyle: String) {
            val intent = Intent(context, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_UPDATE_OPTIONS
                putExtra(VocabTtsService.EXTRA_ORDER, order)
                putExtra(VocabTtsService.EXTRA_EN_COUNT, enCount)
                putExtra(VocabTtsService.EXTRA_SPELL_COUNT, spellCount)
                putExtra(VocabTtsService.EXTRA_KO_COUNT, koCount)
                putExtra(VocabTtsService.EXTRA_SPEECH_SPEED, speechSpeed)
                putExtra(VocabTtsService.EXTRA_REPEATS, repeats)
                putExtra(VocabTtsService.EXTRA_LOOP_MODE, loopMode)
                putExtra(VocabTtsService.EXTRA_SPEAK_EX_EN, speakExEn)
                putExtra(VocabTtsService.EXTRA_SPEAK_EX_KO, speakExKo)
                putExtra(VocabTtsService.EXTRA_VOICE_STYLE, voiceStyle)
            }
            startSvcBackgroundSafe(intent)
        }

        @JavascriptInterface
        fun togglePlayPause() {
            startSvc(Intent(context, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_TOGGLE_PLAY_PAUSE
            })
        }

        @JavascriptInterface
        fun nextWord() {
            startSvcBackgroundSafe(Intent(context, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_NEXT_WORD
            })
        }

        @JavascriptInterface
        fun prevWord() {
            startSvcBackgroundSafe(Intent(context, VocabTtsService::class.java).apply {
                action = VocabTtsService.ACTION_PREV_WORD
            })
        }

        @JavascriptInterface
        fun stopAll() {
            try {
                context.stopService(Intent(context, VocabTtsService::class.java))
            } catch (_: Exception) {}
        }

        private fun startSvcBackgroundSafe(intent: Intent) {
            try {
                context.startService(intent)
            } catch (_: Exception) {}
        }

        private fun startSvc(intent: Intent) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {}
        }
    }
}
