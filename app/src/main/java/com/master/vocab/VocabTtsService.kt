package com.master.vocab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import org.json.JSONArray
import java.util.Locale

class VocabTtsService : Service(), TextToSpeech.OnInitListener {

    data class WordItem(
        val id: String,
        val word: String,
        val koDisplay: String,
        val koWidget: String,
        val koSpeak: String,
        val letters: String,
        val exEn: String = "",
        val exKo: String = ""
    )

    data class SpeakStep(
        val text: String,
        val lang: String,
        val rate: Float
    )

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaSession: MediaSessionCompat? = null

    private val words = mutableListOf<WordItem>()
    private var wordIndex = 0
    private var repeatCount = 5
    private var currentRepeat = 1
    private var stepInRepeat = 0

    private var playOrder = "en_ko"
    private var enCount = 1
    private var spellCount = 0
    private var koCount = 1
    private var speechSpeed = 0.7f
    private var speakExEn = false
    private var speakExKo = false
    private var loopMode = "all"
    private var voiceStyle = "default"

    private var isPlaying = false
    private var isPaused = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingStepRunnable: Runnable? = null

    private fun cancelPendingStep() {
        pendingStepRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingStepRunnable = null
    }

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (isPlaying && !isPaused) {
                    pausePlayback()
                }
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "vocab_master_media_channel"
        const val NOTIF_ID = 2001

        const val ACTION_START_PLAYLIST = "ACTION_START_PLAYLIST"
        const val ACTION_TOGGLE_PLAY_PAUSE = "ACTION_TOGGLE_PLAY_PAUSE"
        const val ACTION_AUTO_PLAY_BT = "ACTION_AUTO_PLAY_BT"
        const val ACTION_NEXT_WORD = "ACTION_NEXT_WORD"
        const val ACTION_PREV_WORD = "ACTION_PREV_WORD"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_UPDATE_OPTIONS = "ACTION_UPDATE_OPTIONS"
        const val ACTION_CACHE_PLAYLIST = "ACTION_CACHE_PLAYLIST"
        const val ACTION_REQUEST_STATE = "ACTION_REQUEST_STATE"

        const val EXTRA_WORDS_JSON = "EXTRA_WORDS_JSON"
        const val EXTRA_ORDER = "EXTRA_ORDER"
        const val EXTRA_EN_COUNT = "EXTRA_EN_COUNT"
        const val EXTRA_SPELL_COUNT = "EXTRA_SPELL_COUNT"
        const val EXTRA_KO_COUNT = "EXTRA_KO_COUNT"
        const val EXTRA_SPEECH_SPEED = "EXTRA_SPEECH_SPEED"
        const val EXTRA_REPEATS = "EXTRA_REPEATS"
        const val EXTRA_LOOP_MODE = "EXTRA_LOOP_MODE"
        const val EXTRA_SPEAK_EX_EN = "EXTRA_SPEAK_EX_EN"
        const val EXTRA_SPEAK_EX_KO = "EXTRA_SPEAK_EX_KO"
        const val EXTRA_VOICE_STYLE = "EXTRA_VOICE_STYLE"

        const val BROADCAST_STATE = "com.master.vocab.PLAYBACK_STATE"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        tts = TextToSpeech(this, this)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VocabMaster::ScreenOffWakeLock")

        val noisyFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        ContextCompat.registerReceiver(this, becomingNoisyReceiver, noisyFilter, ContextCompat.RECEIVER_NOT_EXPORTED)

        mediaSession = MediaSessionCompat(this, "VocabMasterSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { resumePlayback() }
                override fun onPause() { pausePlayback() }
                override fun onSkipToNext() { skipNext() }
                override fun onSkipToPrevious() { skipPrev() }
                override fun onStop() { stopAll() }
            })
            isActive = true
        }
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
                    if (isPlaying && !isPaused) {
                        advanceStep()
                    }
                }
                override fun onError(utteranceId: String?) {
                    if (isPlaying && !isPaused) {
                        advanceStep()
                    }
                }
            })
            if (isPlaying && !isPaused && words.isNotEmpty()) {
                speakCurrentStep()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_PLAYLIST -> {
                val jsonStr = intent.getStringExtra(EXTRA_WORDS_JSON) ?: "[]"
                playOrder = intent.getStringExtra(EXTRA_ORDER) ?: "en_ko"
                enCount = intent.getIntExtra(EXTRA_EN_COUNT, 1)
                spellCount = intent.getIntExtra(EXTRA_SPELL_COUNT, 0)
                koCount = intent.getIntExtra(EXTRA_KO_COUNT, 1)
                speechSpeed = intent.getFloatExtra(EXTRA_SPEECH_SPEED, 0.7f).coerceIn(0.5f, 1.4f)
                repeatCount = intent.getIntExtra(EXTRA_REPEATS, 5)
                loopMode = intent.getStringExtra(EXTRA_LOOP_MODE) ?: "all"
                speakExEn = intent.getBooleanExtra(EXTRA_SPEAK_EX_EN, false)
                speakExKo = intent.getBooleanExtra(EXTRA_SPEAK_EX_KO, false)
                voiceStyle = intent.getStringExtra(EXTRA_VOICE_STYLE) ?: "default"
                saveLastPlaylist(jsonStr)
                parseWords(jsonStr)

                if (words.isEmpty()) {
                    stopAll()
                    return START_NOT_STICKY
                }
                cancelPendingStep()
                tts?.stop()
                wordIndex = 0
                currentRepeat = 1
                stepInRepeat = 0
                isPlaying = true
                isPaused = false
                acquireWakeLockSafe()
                updateMediaAndUi()
                if (isTtsReady) {
                    speakCurrentStep()
                }
            }
            ACTION_CACHE_PLAYLIST -> {
                val jsonStr = intent.getStringExtra(EXTRA_WORDS_JSON) ?: ""
                if (jsonStr.isNotEmpty()) {
                    playOrder = intent.getStringExtra(EXTRA_ORDER) ?: playOrder
                    enCount = intent.getIntExtra(EXTRA_EN_COUNT, enCount)
                    spellCount = intent.getIntExtra(EXTRA_SPELL_COUNT, spellCount)
                    koCount = intent.getIntExtra(EXTRA_KO_COUNT, koCount)
                    if (intent.hasExtra(EXTRA_SPEECH_SPEED)) {
                        speechSpeed = intent.getFloatExtra(EXTRA_SPEECH_SPEED, speechSpeed).coerceIn(0.5f, 1.4f)
                    }
                    repeatCount = intent.getIntExtra(EXTRA_REPEATS, repeatCount)
                    loopMode = intent.getStringExtra(EXTRA_LOOP_MODE) ?: loopMode
                    if (intent.hasExtra(EXTRA_SPEAK_EX_EN)) speakExEn = intent.getBooleanExtra(EXTRA_SPEAK_EX_EN, speakExEn)
                    if (intent.hasExtra(EXTRA_SPEAK_EX_KO)) speakExKo = intent.getBooleanExtra(EXTRA_SPEAK_EX_KO, speakExKo)
                    intent.getStringExtra(EXTRA_VOICE_STYLE)?.let { voiceStyle = it }
                    saveLastPlaylist(jsonStr)
                }
                if (isPlaying) {
                    broadcastCurrentStateOnly()
                } else {
                    broadcastStoppedOnly()
                    stopSelf()
                }
            }
            ACTION_REQUEST_STATE -> {
                if (isPlaying && words.isNotEmpty()) {
                    broadcastCurrentStateOnly()
                } else {
                    broadcastStoppedOnly()
                }
            }
            ACTION_AUTO_PLAY_BT -> {
                if (isPlaying && !isPaused) {
                    broadcastCurrentStateOnly()
                    return START_NOT_STICKY
                }
                if (words.isEmpty()) loadSavedPlaylist()
                if (words.isEmpty()) parseWords(defaultFallbackJson())
                isPlaying = true
                isPaused = false
                acquireWakeLockSafe()
                updateMediaAndUi()
                if (isTtsReady) speakCurrentStep()
            }
            ACTION_TOGGLE_PLAY_PAUSE -> {
                if (words.isEmpty()) loadSavedPlaylist()
                if (words.isEmpty()) parseWords(defaultFallbackJson())
                if (!isPlaying) {
                    isPlaying = true
                    isPaused = false
                    acquireWakeLockSafe()
                    updateMediaAndUi()
                    if (isTtsReady) speakCurrentStep()
                } else if (!isPaused) {
                    pausePlayback()
                } else {
                    resumePlayback()
                }
            }
            ACTION_NEXT_WORD -> {
                if (words.isEmpty()) loadSavedPlaylist()
                if (words.isNotEmpty()) skipNext()
            }
            ACTION_PREV_WORD -> {
                if (words.isEmpty()) loadSavedPlaylist()
                if (words.isNotEmpty()) skipPrev()
            }
            ACTION_UPDATE_OPTIONS -> {
                intent.getStringExtra(EXTRA_ORDER)?.let { playOrder = it }
                if (intent.hasExtra(EXTRA_EN_COUNT)) enCount = intent.getIntExtra(EXTRA_EN_COUNT, enCount)
                if (intent.hasExtra(EXTRA_SPELL_COUNT)) spellCount = intent.getIntExtra(EXTRA_SPELL_COUNT, spellCount)
                if (intent.hasExtra(EXTRA_KO_COUNT)) koCount = intent.getIntExtra(EXTRA_KO_COUNT, koCount)
                if (intent.hasExtra(EXTRA_SPEECH_SPEED)) {
                    speechSpeed = intent.getFloatExtra(EXTRA_SPEECH_SPEED, speechSpeed).coerceIn(0.5f, 1.4f)
                }
                if (intent.hasExtra(EXTRA_REPEATS)) repeatCount = intent.getIntExtra(EXTRA_REPEATS, repeatCount)
                intent.getStringExtra(EXTRA_LOOP_MODE)?.let { loopMode = it }
                if (intent.hasExtra(EXTRA_SPEAK_EX_EN)) speakExEn = intent.getBooleanExtra(EXTRA_SPEAK_EX_EN, speakExEn)
                if (intent.hasExtra(EXTRA_SPEAK_EX_KO)) speakExKo = intent.getBooleanExtra(EXTRA_SPEAK_EX_KO, speakExKo)
                intent.getStringExtra(EXTRA_VOICE_STYLE)?.let { voiceStyle = it }
                saveOptionsOnly()
                if (isPlaying) {
                    stepInRepeat = 0
                    updateMediaAndUi()
                }
            }
            ACTION_STOP -> {
                stopAll()
            }
        }
        return START_NOT_STICKY
    }

    private fun saveLastPlaylist(jsonStr: String) {
        getSharedPreferences("VocabServiceCache", Context.MODE_PRIVATE)
            .edit()
            .putString("last_words", jsonStr)
            .putString("last_order", playOrder)
            .putInt("last_en_count", enCount)
            .putInt("last_spell_count", spellCount)
            .putInt("last_ko_count", koCount)
            .putFloat("last_speech_speed", speechSpeed)
            .putInt("last_repeats", repeatCount)
            .putString("last_loop", loopMode)
            .putBoolean("last_speak_ex_en", speakExEn)
            .putBoolean("last_speak_ex_ko", speakExKo)
            .putString("last_voice_style", voiceStyle)
            .apply()
    }

    private fun saveOptionsOnly() {
        getSharedPreferences("VocabServiceCache", Context.MODE_PRIVATE)
            .edit()
            .putString("last_order", playOrder)
            .putInt("last_en_count", enCount)
            .putInt("last_spell_count", spellCount)
            .putInt("last_ko_count", koCount)
            .putFloat("last_speech_speed", speechSpeed)
            .putInt("last_repeats", repeatCount)
            .putString("last_loop", loopMode)
            .putBoolean("last_speak_ex_en", speakExEn)
            .putBoolean("last_speak_ex_ko", speakExKo)
            .putString("last_voice_style", voiceStyle)
            .apply()
    }

    private fun loadSavedPlaylist() {
        val prefs = getSharedPreferences("VocabServiceCache", Context.MODE_PRIVATE)
        val jsonStr = prefs.getString("last_words", "") ?: ""
        playOrder = prefs.getString("last_order", "en_ko") ?: "en_ko"
        enCount = prefs.getInt("last_en_count", 1)
        spellCount = prefs.getInt("last_spell_count", 0)
        koCount = prefs.getInt("last_ko_count", 1)
        speechSpeed = prefs.getFloat("last_speech_speed", 0.7f).coerceIn(0.5f, 1.4f)
        repeatCount = prefs.getInt("last_repeats", 5)
        loopMode = prefs.getString("last_loop", "all") ?: "all"
        speakExEn = prefs.getBoolean("last_speak_ex_en", false)
        speakExKo = prefs.getBoolean("last_speak_ex_ko", false)
        voiceStyle = prefs.getString("last_voice_style", "default") ?: "default"
        if (jsonStr.isNotEmpty()) {
            parseWords(jsonStr)
        }
    }

    private fun defaultFallbackJson(): String {
        return "[{\"id\":\"v1\",\"word\":\"apple\",\"koDisplay\":\"사과\",\"koSpeak\":\"사과\",\"letters\":\"A. P. P. L. E.\"}]"
    }

    private fun parseWords(jsonStr: String) {
        words.clear()
        try {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optString("id", "w_$i")
                val word = obj.optString("word", "")
                val koDisplay = obj.optString("koDisplay", "")
                val koWidget = obj.optString("koWidget", koDisplay)
                val koSpeak = obj.optString("koSpeak", koDisplay)
                val defaultLetters = word.uppercase().toCharArray().joinToString(". ") + "."
                val letters = obj.optString("letters", defaultLetters)
                val exEn = obj.optString("exEn", "")
                val exKo = obj.optString("exKo", "")
                if (word.isNotEmpty()) {
                    words.add(WordItem(id, word, koDisplay, koWidget, koSpeak, letters, exEn, exKo))
                }
            }
        } catch (_: Exception) {}
    }

    private fun buildCycleSteps(item: WordItem): List<SpeakStep> {
        val steps = mutableListOf<SpeakStep>()
        val safeEn = enCount.coerceIn(0, 20)
        val safeSpell = spellCount.coerceIn(0, 5)
        val safeKo = koCount.coerceIn(0, 10)

        val spellRate = (speechSpeed * 0.68f).coerceIn(0.42f, 1.15f)
        val enRate = (speechSpeed * 0.95f).coerceIn(0.50f, 1.45f)
        val koRate = speechSpeed.coerceIn(0.50f, 1.50f)

        if (playOrder == "ko_en") {
            repeat(safeKo) { steps.add(SpeakStep(item.koSpeak, "ko-KR", koRate)) }
            repeat(safeSpell) { steps.add(SpeakStep(item.letters, "en-US", spellRate)) }
            repeat(safeEn) { steps.add(SpeakStep(item.word, "en-US", enRate)) }
        } else {
            repeat(safeEn) { steps.add(SpeakStep(item.word, "en-US", enRate)) }
            repeat(safeSpell) { steps.add(SpeakStep(item.letters, "en-US", spellRate)) }
            repeat(safeKo) { steps.add(SpeakStep(item.koSpeak, "ko-KR", koRate)) }
        }

        if (speakExEn && item.exEn.isNotEmpty()) {
            steps.add(SpeakStep(item.exEn, "en-US", enRate))
        }
        if (speakExKo && item.exKo.isNotEmpty()) {
            steps.add(SpeakStep(item.exKo, "ko-KR", koRate))
        }

        if (steps.isEmpty()) {
            steps.add(SpeakStep(item.word, "en-US", enRate))
            steps.add(SpeakStep(item.koSpeak, "ko-KR", koRate))
        }
        return steps
    }

    private fun advanceStep() {
        if (!isPlaying || isPaused || words.isEmpty()) return
        val prevSteps = buildCycleSteps(words[wordIndex])
        val prevStep = prevSteps.getOrNull(stepInRepeat)
        var movedNewWord = false
        var movedNewRepeat = false

        stepInRepeat++
        if (stepInRepeat >= prevSteps.size) {
            stepInRepeat = 0
            currentRepeat++
            movedNewRepeat = true
            if (currentRepeat > repeatCount) {
                currentRepeat = 1
                movedNewWord = true
                if (loopMode == "one") {
                } else if (wordIndex + 1 < words.size) {
                    wordIndex++
                } else if (loopMode == "all") {
                    wordIndex = 0
                } else {
                    stopAll()
                    return
                }
            }
        }
        updateMediaAndUi()

        val nextSteps = buildCycleSteps(words[wordIndex])
        val nextStep = nextSteps.getOrNull(stepInRepeat)
        val isRepeatedEn = (prevStep != null && nextStep != null && prevStep.lang == "en-US" && nextStep.lang == "en-US")

        // 영어 단어 여러 번 반복 시 1.15초, 세트 반복 시 1.1초, 다음 단어 이동 시 1.2초, 영->한 전환 시 0.55초 간격
        val delayMs = when {
            movedNewWord -> 1700L
            movedNewRepeat -> 1250L
            isRepeatedEn -> 1500L
            else -> 600L
        }

        cancelPendingStep()
        val runnable = Runnable {
            pendingStepRunnable = null
            if (isPlaying && !isPaused) {
                speakCurrentStep()
            }
        }
        pendingStepRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    private fun applyVoiceStyleToTts(locale: Locale) {
        val engine = tts ?: return
        engine.language = locale
        val pitch = when (voiceStyle) {
            "female_clear" -> 1.12f
            "female_soft" -> 1.04f
            "male_std" -> 0.84f
            "male_deep" -> 0.72f
            "bright_kid" -> 1.24f
            else -> 1.0f
        }
        engine.setPitch(pitch)
        if (voiceStyle != "default" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                val voices = engine.voices?.filter {
                    it.locale.language == locale.language && !it.isNetworkConnectionRequired
                }?.sortedBy { it.name } ?: emptyList()
                if (voices.size >= 2) {
                    val wantMale = (voiceStyle == "male_std" || voiceStyle == "male_deep")
                    val matched = voices.firstOrNull { v ->
                        val n = v.name.lowercase()
                        if (wantMale) (n.contains("male") || n.contains("-m-") || n.contains("krm") || n.contains("usm") || n.contains("c-"))
                        else (n.contains("female") || n.contains("-f-") || n.contains("krf") || n.contains("usf") || n.contains("a-"))
                    }
                    val chosen = matched ?: if (wantMale) voices[voices.size - 1] else voices[0]
                    engine.voice = chosen
                }
            } catch (_: Exception) {}
        }
    }

    private fun speakCurrentStep() {
        if (!isPlaying || isPaused || words.isEmpty() || !isTtsReady) return
        val item = words[wordIndex]
        val steps = buildCycleSteps(item)
        if (stepInRepeat >= steps.size) stepInRepeat = 0
        val step = steps[stepInRepeat]

        applyVoiceStyleToTts(if (step.lang.startsWith("ko")) Locale.KOREAN else Locale.US)
        tts?.setSpeechRate(step.rate)
        val params = Bundle()
        tts?.speak(step.text, TextToSpeech.QUEUE_FLUSH, params, "vm_step_${wordIndex}_${currentRepeat}_${stepInRepeat}")
    }

    private fun pausePlayback() {
        isPaused = true
        cancelPendingStep()
        tts?.stop()
        updateMediaAndUi()
    }

    private fun resumePlayback() {
        if (words.isEmpty()) return
        isPlaying = true
        isPaused = false
        acquireWakeLockSafe()
        updateMediaAndUi()
        if (isTtsReady) speakCurrentStep()
    }

    private fun skipNext() {
        if (words.isEmpty()) return
        cancelPendingStep()
        tts?.stop()
        wordIndex = (wordIndex + 1) % words.size
        currentRepeat = 1
        stepInRepeat = 0
        isPlaying = true
        isPaused = false
        acquireWakeLockSafe()
        updateMediaAndUi()
        if (isTtsReady) speakCurrentStep()
    }

    private fun skipPrev() {
        if (words.isEmpty()) return
        cancelPendingStep()
        tts?.stop()
        wordIndex = (wordIndex - 1 + words.size) % words.size
        currentRepeat = 1
        stepInRepeat = 0
        isPlaying = true
        isPaused = false
        acquireWakeLockSafe()
        updateMediaAndUi()
        if (isTtsReady) speakCurrentStep()
    }

    private fun acquireWakeLockSafe() {
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(180 * 60 * 1000L)
        }
    }

    private fun broadcastCurrentStateOnly() {
        if (words.isEmpty()) {
            broadcastStoppedOnly()
            return
        }
        val item = words[wordIndex]
        val bIntent = Intent(BROADCAST_STATE).apply {
            setPackage(packageName)
            putExtra("wordId", item.id)
            putExtra("word", item.word)
            putExtra("meaning", item.koDisplay)
            putExtra("wordIndex", wordIndex)
            putExtra("totalWords", words.size)
            putExtra("currentRepeat", currentRepeat)
            putExtra("repeatCount", repeatCount)
            putExtra("isPlaying", isPlaying)
            putExtra("isPaused", isPaused)
            putExtra("stopped", false)
        }
        sendBroadcast(bIntent)
    }

    private fun broadcastStoppedOnly() {
        val bIntent = Intent(BROADCAST_STATE).apply {
            setPackage(packageName)
            putExtra("isPlaying", false)
            putExtra("isPaused", false)
            putExtra("stopped", true)
        }
        sendBroadcast(bIntent)
    }

    private fun updateMediaAndUi() {
        if (words.isEmpty()) return
        val item = words[wordIndex]
        val activePlaying = isPlaying && !isPaused
        val subLine = "${item.koDisplay}  (${wordIndex + 1}/${words.size} · ${currentRepeat}/${repeatCount}회)"

        updateMediaSessionMetadata(item.word, subLine, activePlaying)
        VocabWidgetProvider.updateAllWidgets(this, item.word, item.koWidget, activePlaying)
        startForeground(NOTIF_ID, buildMediaNotification(item.word, subLine, activePlaying))
        broadcastCurrentStateOnly()
    }

    private fun updateMediaSessionMetadata(title: String, artistSubtitle: String, activePlaying: Boolean) {
        val stateCode = if (activePlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val pbState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_PLAY_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_STOP
            )
            .setState(stateCode, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
            .build()
        mediaSession?.setPlaybackState(pbState)

        val meta = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artistSubtitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, "영단어 마스터")
            .build()
        mediaSession?.setMetadata(meta)
    }

    private fun buildMediaNotification(wordTitle: String, meaningSub: String, activePlaying: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevPending = servicePendingIntent(ACTION_PREV_WORD, 1)
        val playPausePending = servicePendingIntent(ACTION_TOGGLE_PLAY_PAUSE, 2)
        val nextPending = servicePendingIntent(ACTION_NEXT_WORD, 3)
        val stopPending = servicePendingIntent(ACTION_STOP, 4)

        val playPauseIcon = if (activePlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playPauseLabel = if (activePlaying) "일시정지" else "재생"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(wordTitle)
            .setContentText(meaningSub)
            .setSubText("영단어 마스터")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pendingOpen)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(activePlaying)
            .addAction(android.R.drawable.ic_media_previous, "이전", prevPending)
            .addAction(playPauseIcon, playPauseLabel, playPausePending)
            .addAction(android.R.drawable.ic_media_next, "다음", nextPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "정지", stopPending)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession?.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun servicePendingIntent(actionStr: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, VocabTtsService::class.java).apply {
            action = actionStr
        }
        return PendingIntent.getService(
            this, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopAll() {
        isPlaying = false
        isPaused = false
        cancelPendingStep()
        tts?.stop()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        VocabWidgetProvider.updateAllWidgets(this, "영단어 마스터", "재생 버튼을 눌러 단어 듣기 시작", false)

        broadcastStoppedOnly()

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "영단어 마스터 미디어 플레이어",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(becomingNoisyReceiver)
        } catch (_: Exception) {}
        isPlaying = false
        cancelPendingStep()
        tts?.stop()
        tts?.shutdown()
        mediaSession?.release()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
