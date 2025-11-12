package org.readwithrobin.speechlistener

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.io.File
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * SpeechService – continuous ASR + SFX with lazy cache + LRU + MediaPlayer fallback
 * IMPORTANT: All SpeechRecognizer calls must run on the main thread.
 */
class SpeechService(
    private val context: Context,
    private val emit: (event: String, data: Map<String, Any?>) -> Unit
) {
    private val builtinAliases = mapOf(
        "witch" to listOf("which"),
        "which" to listOf("witch"),
        "knight" to listOf("night"),
        "night" to listOf("knight"),
        "tail" to listOf("tale"),
        "tale" to listOf("tail"),
        "dear" to listOf("deer"),
        "deer" to listOf("dear"),
        "flower" to listOf("flour"),
        "flour" to listOf("flower"),
        "sun" to listOf("son"),
        "son" to listOf("sun"),
        "bear" to listOf("bare"),
        "bare" to listOf("bear"),
        "pear" to listOf("pair", "pare"),
        "pair" to listOf("pear", "pare"),
        "pare" to listOf("pair", "pear"),
        "road" to listOf("rode"),
        "rode" to listOf("road"),
        "sea" to listOf("see"),
        "see" to listOf("sea"),
        "hole" to listOf("whole"),
        "whole" to listOf("hole"),
        "one" to listOf("won"),
        "won" to listOf("one"),
        "fairy" to listOf("ferry"),
        "ferry" to listOf("fairy"),
        "plane" to listOf("plain"),
        "plain" to listOf("plane"),
        "knob" to listOf("nob"),
        "nob" to listOf("knob"),
        "hare" to listOf("hair"),
        "hair" to listOf("hare"),
        "write" to listOf("right"),
        "right" to listOf("write", "rite"),
        "rite" to listOf("right"),
        "mail" to listOf("male"),
        "male" to listOf("mail"),
        "made" to listOf("maid"),
        "maid" to listOf("made"),
        "steal" to listOf("steel"),
        "steel" to listOf("steal"),
        "mite" to listOf("might"),
        "might" to listOf("mite"),
        "weather" to listOf("whether"),
        "whether" to listOf("weather"),
        "break" to listOf("brake"),
        "brake" to listOf("break"),
        "meat" to listOf("meet"),
        "meet" to listOf("meat"),
        "cent" to listOf("scent", "sent"),
        "scent" to listOf("cent", "sent"),
        "sent" to listOf("cent", "scent"),
        "cell" to listOf("sell"),
        "sell" to listOf("cell"),
        "him" to listOf("hymn"),
        "hymn" to listOf("him"),
        "nose" to listOf("knows"),
        "knows" to listOf("nose"),
        "chews" to listOf("choose"),
        "choose" to listOf("chews"),
        "none" to listOf("nun"),
        "nun" to listOf("none"),
        "right" to listOf("write", "rite", "wright"),
        "wright" to listOf("right"),
        "plane" to listOf("plain", "planed"),
        "plain" to listOf("plane"),
        "see" to listOf("sea", "cee"),
        "sea" to listOf("see"),
        "heard" to listOf("herd"),
        "herd" to listOf("heard"),
        "bored" to listOf("board"),
        "board" to listOf("bored"),
        "due" to listOf("dew", "do"),
        "dew" to listOf("due", "do"),
        "do" to listOf("due", "dew"),
        "fair" to listOf("fare"),
        "fare" to listOf("fair"),
        "flower" to listOf("flour", "floor"),
        "flour" to listOf("flower"),
        "floor" to listOf("flower"),
        "four" to listOf("for", "fore"),
        "for" to listOf("four", "fore"),
        "fore" to listOf("four", "for"),
        "grate" to listOf("great"),
        "great" to listOf("grate"),
        "groan" to listOf("grown"),
        "grown" to listOf("groan"),
        "hair" to listOf("hare", "heir"),
        "heir" to listOf("hair"),
        "meet" to listOf("meat", "mete"),
        "mete" to listOf("meet"),
        "pail" to listOf("pale"),
        "pale" to listOf("pail"),
        "principal" to listOf("principle"),
        "principle" to listOf("principal"),
        "rain" to listOf("rein", "reign"),
        "rein" to listOf("rain", "reign"),
        "reign" to listOf("rain", "rein"),
        "scene" to listOf("seen"),
        "seen" to listOf("scene"),
        "so" to listOf("sew", "sow"),
        "sew" to listOf("so", "sow"),
        "sow" to listOf("so", "sew"),
        "stare" to listOf("stair"),
        "stair" to listOf("stare"),
        "wait" to listOf("weight"),
        "weight" to listOf("wait"),
        "wear" to listOf("ware", "where"),
        "ware" to listOf("wear", "where"),
        "where" to listOf("wear", "ware"),
        "yolk" to listOf("yoke"),
        "yoke" to listOf("yolk")
    )

    // ---- config
    private var language: String = "en-US"
    private var cooldownMs: Long = 500
    private var preloadTopN: Int = 32
    private var maxLoaded: Int = 128

    // ---- recognition
    private val main = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var isRunning: Boolean = false

    // ---- matching
    private val keywords = mutableListOf<String>()
    private val normalizedCache = ConcurrentHashMap<String, String>()
    private var lastTranscriptNormalized: String? = null
    private var lastTranscriptTime: Long = 0L
    private val duplicateWindowMs = 300L
    private val finalSuppressionWindowMs = 1500L
    private val lastWordFire = ConcurrentHashMap<String, FireStamp>()
    private val lastFireByWord = ConcurrentHashMap<String, Long>()
    private val currentUtteranceHits = ConcurrentHashMap.newKeySet<String>()

    private enum class FireSource { PARTIAL, FINAL }
    private data class FireStamp(val time: Long, val source: FireSource)

    // ---- sfx
    private val urlByWord = ConcurrentHashMap<String, String>()

    // ---- audio
    private var soundPool: SoundPool? = null
    private val soundIdByWord = ConcurrentHashMap<String, Int>()
    private val wordBySoundId = ConcurrentHashMap<Int, String>()
    private val pendingPlay = ConcurrentHashMap.newKeySet<String>()
    private val fileCacheByUrl = ConcurrentHashMap<String, File>()
    private val filePathByWord = ConcurrentHashMap<String, String>()
    private val executor = Executors.newFixedThreadPool(3)
    private var volumeLeft = 1.0f
    private var volumeRight = 1.0f
    private var maxStreamsReq = 8

    private var backgroundUrl: String? = null
    private var backgroundPlayer: MediaPlayer? = null
    private var backgroundVolume: Float = 1.0f
    private val backgroundLock = Any()

    // ---- audio focus (optional)
    private var audioFocusEnabled = false
    private var hasAudioFocus = false
    private val audioManager by lazy { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var focusRequest: AudioFocusRequest? = null

    // ---- restart/backoff
    private var backoffMs: Long = 120
    private val backoffMin = 120L
    private val backoffMax = 800L

    // ---- LRU for SoundPool
    private val lru = object : LinkedHashMap<String, Int>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?): Boolean {
            if (size > maxLoaded) {
                eldest?.let { evict(it.key, it.value) }
                return true
            }
            return false
        }
    }

    // ---- small helper to ensure work runs on UI thread
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            main.post(block)
        }
    }

    fun setLanguage(lang: String) { language = if (lang.isBlank()) "en-US" else lang }
    fun setCooldown(ms: Long) { cooldownMs = max(0, ms) }
    fun setPreloadTopN(n: Int) { preloadTopN = max(0, n) }
    fun setMaxLoaded(n: Int) { maxLoaded = max(8, n) }

    fun setAudioFocusEnabled(enabled: Boolean) { audioFocusEnabled = enabled }
    fun setVolume(left: Float, right: Float) {
        volumeLeft = min(1f, max(0f, left))
        volumeRight = min(1f, max(0f, right))
    }
    fun setBackgroundTrack(url: String?) {
        backgroundUrl = url?.takeIf { it.isNotBlank() }
    }
    fun setBackgroundVolume(volume: Float) {
        val clamped = min(1f, max(0f, volume))
        backgroundVolume = clamped
        synchronized(backgroundLock) {
            backgroundPlayer?.setVolume(clamped, clamped)
        }
    }
    fun startBackground() {
        val url = backgroundUrl ?: return
        executor.execute {
            try {
                val file = cacheUrlToFile(url)
                main.post {
                    synchronized(backgroundLock) {
                        stopBackgroundInternal()
                        try {
                            val mp = MediaPlayer()
                            mp.isLooping = true
                            mp.setOnErrorListener { player, _, _ ->
                                try { player.release() } catch (_: Exception) {}
                                synchronized(backgroundLock) { backgroundPlayer = null }
                                true
                            }
                            mp.setDataSource(file.absolutePath)
                            mp.prepare()
                            mp.setVolume(backgroundVolume, backgroundVolume)
                            mp.start()
                            backgroundPlayer = mp
                            emit("telemetry", mapOf("event" to "backgroundStart", "url" to url, "path" to file.absolutePath))
                        } catch (e: Exception) {
                            Log.w("SpeechService", "Background start failed: ${e.message}")
                            emit("telemetry", mapOf("event" to "backgroundStart", "error" to e.message))
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("SpeechService", "Background cache failed: ${e.message}")
                emit("telemetry", mapOf("event" to "backgroundStart", "error" to e.message))
            }
        }
    }
    fun stopBackground() {
        main.post { stopBackgroundInternal() }
    }
    private fun stopBackgroundInternal() {
        synchronized(backgroundLock) {
            val player = backgroundPlayer ?: return
            try { player.stop() } catch (_: Exception) {}
            try { player.release() } catch (_: Exception) {}
            backgroundPlayer = null
            emit("telemetry", mapOf("event" to "backgroundStop"))
        }
    }
    fun setStreams(maxStreams: Int) {
        val clamped = min(16, max(1, maxStreams))
        if (clamped == maxStreamsReq) return
        maxStreamsReq = clamped
        rebuildSoundPool()
    }

    fun setKeywordsCsv(csv: String) {
        keywords.clear()
        csv.split(',')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .forEach { keywords.add(it) }
        for ((canonical, aliases) in builtinAliases) {
            if (keywords.contains(canonical)) {
                for (alias in aliases) {
                    if (!keywords.contains(alias)) keywords.add(alias)
                }
            }
        }
        normalizedCache.clear()
        Log.d("SpeechService", "Keywords set: $keywords")
    }

    fun setSfxMapJson(json: String) {
        val map = parseSimpleJson(json)
        urlByWord.clear()
        for ((k, v) in map) urlByWord[k.lowercase()] = v
        for ((canonical, aliases) in builtinAliases) {
            val target = urlByWord[canonical]
            if (target != null) {
                for (alias in aliases) {
                    urlByWord.putIfAbsent(alias, target)
                }
            }
        }
        Log.d("SpeechService", "SFX map keys: ${urlByWord.keys}")
        preloadHotset()
    }

    fun primeAudio() {
        ensureSoundPool()
        // Intentionally no audio focus here; only when listening if enabled
    }

    fun startListening() {
        onMain {
            stopListeningInternal() // idempotent
            requestAudioFocusIfNeeded()

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                emit("onStatus", mapOf("status" to "error", "detail" to "Speech recognizer not available"))
                scheduleBackoffRestart()
                return@onMain
            }

            val sr = try {
                SpeechRecognizer.createSpeechRecognizer(context)
            } catch (e: Exception) {
                Log.e("SpeechService", "createSpeechRecognizer failed: ${e.message}", e)
                emit("onStatus", mapOf("status" to "error", "detail" to "createSpeechRecognizer: ${e.message}"))
                scheduleBackoffRestart()
                return@onMain
            }
            speechRecognizer = sr
            isRunning = true
            resetBackoff()

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    currentUtteranceHits.clear()
                    emit("onStatus", mapOf("status" to "ready"))
                }
                override fun onBeginningOfSpeech() {
                    emit("onStatus", mapOf("status" to "listening"))
                }
                override fun onRmsChanged(rmsdB: Float) { /* no-op */ }
                override fun onBufferReceived(buffer: ByteArray?) { /* no-op */ }
                override fun onEndOfSpeech() { /* continuous mode; we'll restart on results */ }

                override fun onError(error: Int) {
                    emit("onStatus", mapOf("status" to "error", "detail" to "code=$error"))
                    // NO_MATCH (7) is normal; treat everything with gentle backoff restart
                    scheduleBackoffRestart()
                }

                override fun onResults(results: Bundle) {
                    val list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf()
                    handleTranscripts(list, FireSource.FINAL)
                    scheduleBackoffRestart()
                }

                override fun onPartialResults(partialResults: Bundle) {
                    val list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: return
                    emit("telemetry", mapOf("event" to "partial", "transcript" to list.joinToString(" ")))
                    handleTranscripts(list, FireSource.PARTIAL)
                }

                override fun onEvent(eventType: Int, params: Bundle?) { /* no-op */ }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 400L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 250L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 100L)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }

            try {
                sr.startListening(intent)
                emit("onStatus", mapOf("status" to "started"))
            } catch (e: Exception) {
                Log.e("SpeechService", "startListening crash: ${e.message}", e)
                emit("onStatus", mapOf("status" to "error", "detail" to "startListening: ${e.message}"))
                scheduleBackoffRestart()
            }
        }
    }

    fun stopListening() {
        onMain { stopListeningInternal() }
    }

    fun isRunning(): Boolean = isRunning
    fun getHasAudioFocus(): Boolean = hasAudioFocus

    private fun stopListeningInternal() {
        isRunning = false
        speechRecognizer?.let {
            try { it.stopListening() } catch (_: Exception) {}
            try { it.cancel() } catch (_: Exception) {}
            try { it.destroy() } catch (_: Exception) {}
            currentUtteranceHits.clear()
        }
        speechRecognizer = null
        abandonAudioFocusIfNeeded()
        emit("onStatus", mapOf("status" to "stopped"))
    }

    // ---- host lifecycle hooks (Activity)
    fun onHostResume() {
        // no-op; user controls startListening explicitly
    }
    fun onHostPause() {
        // Keep it simple: pause recognizer to avoid OEM background kills
        stopListening()
    }
    fun onHostDestroy() {
        stopListening()
        releaseSoundPool()
        stopBackgroundInternal()
        executor.shutdown()
    }

    // ---- internals

    private fun restart(delayMs: Long) = main.postDelayed({ startListening() }, delayMs)
    private fun scheduleBackoffRestart() {
        val jitter = Random.nextLong(0, 80)
        backoffMs = min(backoffMax, backoffMin + jitter)
        restart(backoffMs)
        emit("telemetry", mapOf("event" to "backoffRestart", "ms" to backoffMs))
    }
    private fun resetBackoff() { backoffMs = backoffMin }

    private fun handleTranscripts(list: List<String>, source: FireSource) {
        if (list.isEmpty()) return
        val normalizedTranscript = normalize(list.joinToString(" "))
        if (normalizedTranscript.isEmpty()) return

        val now = System.currentTimeMillis()
        if (normalizedTranscript == lastTranscriptNormalized && (now - lastTranscriptTime) < duplicateWindowMs) {
            Log.d("SpeechService", "Skipping duplicate transcript: $normalizedTranscript")
            return
        }

        val matched = HashSet<String>()
        for (w in keywords) if (matchesWord(normalizedTranscript, w)) matched.add(w)

        if (matched.isEmpty()) return

        lastTranscriptNormalized = normalizedTranscript
        lastTranscriptTime = now

        for (w in matched) {
            val last = lastWordFire[w]
            if (last != null) {
                val delta = now - last.time
                if (source == FireSource.FINAL && last.source == FireSource.PARTIAL && delta < finalSuppressionWindowMs) {
                    Log.d("SpeechService", "Skipping final repeat for word=$w delta=$delta")
                    continue
                }
                if (delta < duplicateWindowMs && last.source == source) {
                    Log.d("SpeechService", "Skipping rapid repeat for word=$w source=$source delta=$delta")
                    continue
                }
            }

            if (!currentUtteranceHits.add(w)) {
                Log.d("SpeechService", "Skipping already-fired word in this utterance: $w")
                continue
            }

            lastWordFire[w] = FireStamp(now, source)
            fire(w)
        }
    }

    private fun matchesWord(transcript: String, word: String): Boolean {
        val normalizedTranscript = normalize(transcript)
        if (normalizedTranscript.isEmpty()) return false

        val normalizedWord = normalizedCache.getOrPut(word) { normalize(word) }
        if (normalizedWord.isEmpty()) return false

        // Direct match on the full string (handles multi-word phrases)
        if (normalizedTranscript == normalizedWord || normalizedTranscript.contains(normalizedWord)) {
            return true
        }

        val tokens = normalizedTranscript.split(' ').filter { it.isNotBlank() }

        // Exact token match
        if (tokens.any { it == normalizedWord }) return true

        // Lenient fuzzy match (allow up to distance 2 for short words)
        val maxDistance = when {
            normalizedWord.length <= 4 -> 1
            normalizedWord.length <= 8 -> 2
            else -> 3
        }

        for (token in tokens) {
            if (levenshtein(token, normalizedWord) <= maxDistance) return true
        }

        return false
    }

    private fun normalize(raw: String): String {
        return raw
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length

        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)

        for (i in a.indices) {
            curr[0] = i + 1
            for (j in b.indices) {
                val cost = if (a[i] == b[j]) 0 else 1
                curr[j + 1] = minOf(
                    curr[j] + 1,
                    prev[j + 1] + 1,
                    prev[j] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, prev.size)
        }

        return prev[b.length]
    }

    private fun fire(word: String) {
        val now = System.currentTimeMillis()
        val last = lastFireByWord[word] ?: 0L
        if (now - last < cooldownMs) return
        lastFireByWord[word] = now

        val sid = soundIdByWord[word]
        val sp = soundPool
        val path = filePathByWord[word]
        if (sid != null && sp != null) {
            touchLru(word, sid)
            try {
                val ok = sp.play(sid, volumeLeft, volumeRight, 1, 0, 1f) > 0
                emitPlayTelemetry(word, "soundPool", ok, path, null)
                if (!ok) fallbackPlay(word)
                Log.d("SpeechService", "PLAY(loaded) word=$word sid=$sid ok=$ok")
            } catch (e: Exception) {
                Log.w("SpeechService", "SoundPool play failed ($word): ${e.message}")
                emitPlayTelemetry(word, "soundPool", false, path, e.message)
                fallbackPlay(word)
            }
        } else {
            Log.d("SpeechService", "Lazy-load then play $word")
            emitPlayTelemetry(word, "lazy-load", false, path, "notLoaded")
            ensureLoadedAsync(word, playAfterLoad = true)
        }

        emit("onKeywordDetected", mapOf("word" to word))
    }

    fun playWord(word: String): Boolean {
        val w = word.lowercase()
        val sid = soundIdByWord[w]
        val sp = soundPool
        return try {
            if (sid != null && sp != null) {
                touchLru(w, sid)
                val ok = sp.play(sid, volumeLeft, volumeRight, 1, 0, 1f) > 0
                if (!ok) fallbackPlay(w)
                Log.d("SpeechService", "Manual PLAY $w ok=$ok")
                true
            } else {
                ensureLoadedAsync(w, playAfterLoad = true)
                true
            }
        } catch (e: Exception) {
            Log.w("SpeechService", "Manual play failed: ${e.message}")
            fallbackPlay(w)
            true
        }
    }

    // ---- Sound management

    private fun ensureSoundPool() {
        if (soundPool != null) return
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            soundPool = SoundPool.Builder()
                .setAudioAttributes(attrs)
                .setMaxStreams(maxStreamsReq)
                .build()

            soundPool!!.setOnLoadCompleteListener { _, sampleId, status ->
                val word = wordBySoundId[sampleId]
                Log.d("SpeechService", "OnLoadComplete sid=$sampleId status=$status word=$word")
                if (status != 0 || word == null) return@setOnLoadCompleteListener
                soundIdByWord[word] = sampleId
                touchLru(word, sampleId)
                if (pendingPlay.remove(word)) {
                    try {
                        val ok = soundPool?.play(sampleId, volumeLeft, volumeRight, 1, 0, 1f) ?: 0
                        if (ok <= 0) fallbackPlay(word)
                        Log.d("SpeechService", "Auto-PLAY after load: $word ok=${ok > 0}")
                    } catch (_: Exception) {
                        fallbackPlay(word)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("SpeechService", "SoundPool init failed: ${e.message}", e)
            soundPool = null
        }
    }

    private fun rebuildSoundPool() {
        // Recreate with new stream count
        try { releaseSoundPool() } catch (_: Exception) {}
        ensureSoundPool()
        // We don't auto-reload all; lazy-load will refill as needed
        emit("telemetry", mapOf("event" to "rebuildSoundPool", "maxStreams" to maxStreamsReq))
    }

    private fun releaseSoundPool() {
        try { soundPool?.release() } catch (_: Exception) {}
        soundPool = null
        soundIdByWord.clear()
        wordBySoundId.clear()
        synchronized(lru) { lru.clear() }
        pendingPlay.clear()
    }

    private fun preloadHotset() {
        ensureSoundPool()
        if (preloadTopN <= 0) return
        var loaded = 0
        for (w in keywords) {
            if (loaded >= preloadTopN) break
            if (!urlByWord.containsKey(w)) continue
            if (soundIdByWord.containsKey(w)) continue
            ensureLoadedAsync(w, playAfterLoad = false)
            loaded++
        }
        Log.d("SpeechService", "Preloading hotset: $loaded items")
    }

    private fun ensureLoadedAsync(word: String, playAfterLoad: Boolean) {
        val url = urlByWord[word]
        if (url == null) {
            Log.w("SpeechService", "No URL for word '$word'")
            emitPlayTelemetry(word, "lookup", false, null, "missingUrl")
            return
        }
        if (soundIdByWord.containsKey(word)) {
            if (playAfterLoad) fire(word)
            return
        }
        if (playAfterLoad) pendingPlay.add(word)

        executor.execute {
            try {
                val f = cacheUrlToFile(url)
                filePathByWord[word] = f.absolutePath
                ensureSoundPool()
                val sp = soundPool
                if (sp != null) {
                    val id = sp.load(f.absolutePath, 1)
                    wordBySoundId[id] = word
                    Log.d("SpeechService", "Loading '$word' -> sid=$id (${f.absolutePath})")
                } else {
                    if (playAfterLoad) main.post { fallbackPlay(word) }
                }
            } catch (e: Exception) {
                Log.w("SpeechService", "Lazy-load failed for $word: ${e.message}")
                pendingPlay.remove(word)
                emitPlayTelemetry(word, "lazy-load", false, filePathByWord[word], e.message)
                if (playAfterLoad) main.post { fallbackPlay(word) }
            }
        }
    }

    private fun fallbackPlay(word: String) {
        val url = urlByWord[word] ?: return
        executor.execute {
            try {
                val file = cacheUrlToFile(url)
                filePathByWord[word] = file.absolutePath
                main.post {
                    try {
                        val mp = MediaPlayer()
                        mp.setOnCompletionListener { try { it.release() } catch (_: Exception) {} }
                        mp.setOnErrorListener { player, _, _ -> try { player.release() } catch (_: Exception) {}; true }
                        mp.setDataSource(file.absolutePath)
                        mp.prepare()
                        mp.setVolume(volumeLeft, volumeRight)
                        mp.start()
                        Log.d("SpeechService", "MediaPlayer Fallback PLAY $word")
                        emitPlayTelemetry(word, "mediaPlayer", true, file.absolutePath, null)
                    } catch (e: Exception) {
                        Log.w("SpeechService", "MediaPlayer fallback failed ($word): ${e.message}")
                        emitPlayTelemetry(word, "mediaPlayer", false, file.absolutePath, e.message)
                    }
                }
            } catch (e: Exception) {
                Log.w("SpeechService", "Fallback cache failed ($word): ${e.message}")
                emitPlayTelemetry(word, "cache", false, null, e.message)
            }
        }
    }

    private fun touchLru(word: String, id: Int) {
        synchronized(lru) { lru[word] = id }
    }

    private fun evict(word: String, id: Int) {
        try { soundPool?.unload(id) } catch (_: Exception) {}
        soundIdByWord.remove(word)
        wordBySoundId.entries.removeIf { it.value == word }
        pendingPlay.remove(word)
        Log.d("SpeechService", "Evicted '$word' (sid=$id)")
    }

    private fun cacheUrlToFile(urlStr: String): File {
        fileCacheByUrl[urlStr]?.let { return it }
        val fname = urlStr.hashCode().toString() + ".mp3"
        val outFile = File(context.cacheDir, fname)
        if (!outFile.exists()) {
            Log.d("SpeechService", "Downloading $urlStr -> ${outFile.absolutePath}")
            URL(urlStr).openStream().use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        fileCacheByUrl[urlStr] = outFile
        return outFile
    }

    // ---- Audio Focus helpers
    private fun requestAudioFocusIfNeeded() {
        if (!audioFocusEnabled || hasAudioFocus) return
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { /* we don't duck our own playback */ }
                .build()
            val result = audioManager.requestAudioFocus(req)
            hasAudioFocus = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
            focusRequest = req
            emit("telemetry", mapOf("event" to "audioFocus", "granted" to hasAudioFocus))
        } catch (e: Exception) {
            Log.w("SpeechService", "requestAudioFocus failed: ${e.message}")
            hasAudioFocus = false
        }
    }

    private fun abandonAudioFocusIfNeeded() {
        if (!audioFocusEnabled || !hasAudioFocus) return
        try {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } catch (_: Exception) {}
        hasAudioFocus = false
        focusRequest = null
    }

    // ---- Debug surface
    fun debugState(): Map<String, Any?> = mapOf(
        "keywords" to keywords.toList(),
        "urlKeys" to urlByWord.keys.toList(),
        "loaded" to soundIdByWord.keys.toList(),
        "pending" to pendingPlay.toList(),
        "lruSize" to synchronized(lru) { lru.size },
        "backgroundUrl" to backgroundUrl,
        "backgroundPlaying" to (backgroundPlayer != null),
        "backgroundVolume" to backgroundVolume,
        "cooldownMs" to cooldownMs,
        "preloadTopN" to preloadTopN,
        "maxLoaded" to maxLoaded,
        "maxStreams" to maxStreamsReq,
        "volume" to listOf(volumeLeft, volumeRight),
        "audioFocusEnabled" to audioFocusEnabled,
        "hasAudioFocus" to hasAudioFocus,
        "running" to isRunning
    )

    // ---- Simple JSON (flat map "k":"v")
    private fun parseSimpleJson(raw: String): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val s = raw.trim().removePrefix("{").removeSuffix("}")
        if (s.isBlank()) return out
        val parts = s.split(Regex("""\s*,\s*"""))
        for (p in parts) {
            val kv = p.split(Regex("""\s*:\s*"""), limit = 2)
            if (kv.size == 2) {
                val k = kv[0].trim().trim('"')
                val v = kv[1].trim().trim('"')
                if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
            }
        }
        return out
    }

    private fun emitPlayTelemetry(word: String, method: String, ok: Boolean, path: String?, detail: String?) {
        val payload = mutableMapOf<String, Any?>(
            "event" to "play",
            "word" to word,
            "method" to method,
            "ok" to ok
        )
        if (path != null) payload["path"] = path
        if (!detail.isNullOrBlank()) payload["detail"] = detail
        emit("telemetry", payload)
    }
}
