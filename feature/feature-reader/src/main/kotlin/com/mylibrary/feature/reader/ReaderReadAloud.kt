package com.mylibrary.feature.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/**
 * Read aloud, backed by the platform's text-to-speech engine.
 *
 * The engine is a platform resource with a lifecycle — it must be shut down when the reader leaves,
 * and it initialises asynchronously — so it lives in a small object the reader's screen remembers,
 * never in the ViewModel. All the ViewModel does is decide *what* text to speak (see
 * `ReaderViewModel.readAloud`); this class owns *how*, and reports whether it is speaking so the
 * toolbar can offer the right action.
 *
 * [onUnavailable] is called when the device has no usable engine or voice, so the screen can say
 * why nothing happened instead of leaving a button that looks dead.
 */
@Composable
internal fun rememberReaderSpeaker(onUnavailable: () -> Unit = {}): ReaderSpeaker {
    val context = LocalContext.current
    val latestOnUnavailable = rememberUpdatedState(onUnavailable)
    val speaker = remember(context) {
        ReaderSpeaker(context.applicationContext) { latestOnUnavailable.value() }
    }
    DisposableEffect(speaker) {
        onDispose { speaker.shutdown() }
    }
    return speaker
}

@Stable
internal class ReaderSpeaker(
    context: Context,
    private val onUnavailable: () -> Unit = {},
) {

    /** Whether the engine is currently speaking — drives the toolbar's start/stop label. */
    var isSpeaking by mutableStateOf(false)
        private set

    private val mainHandler = Handler(Looper.getMainLooper())

    // Confined to the main thread: speak/stop come from composition/effects, and the engine's
    // progress callbacks are posted here rather than touching Compose state on a binder thread.
    private var engine: TextToSpeech? = null
    private var ready = false
    private var released = false
    private var pendingText: String? = null
    private var session = 0
    private var lastChunkId: String? = null

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            mainHandler.post {
                if (released) return@post
                if (utteranceId != null && utteranceId == lastChunkId) {
                    lastChunkId = null
                    isSpeaking = false
                }
            }
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun onError(utteranceId: String?) {
            mainHandler.post { handleError(utteranceId) }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            mainHandler.post { handleError(utteranceId) }
        }
    }

    init {
        val created = TextToSpeech(context.applicationContext) { status ->
            // Post: the platform may call back synchronously from inside the constructor, before
            // `engine` below is assigned.
            mainHandler.post { handleInit(status) }
        }
        engine = created
    }

    private fun handleInit(status: Int) {
        if (released) return
        ready = status == TextToSpeech.SUCCESS
        val tts = engine
        if (!ready || tts == null) {
            pendingText = null
            isSpeaking = false
            onUnavailable()
            return
        }
        tts.setOnUtteranceProgressListener(progressListener)
        // A request that arrived before the engine was ready is honoured once, rather than dropped:
        // the first tap on "read aloud" is usually the one that races initialisation.
        pendingText?.let { text ->
            pendingText = null
            speakNow(text)
        }
    }

    /** Speaks [text], replacing anything currently being spoken. */
    fun speak(text: String) {
        if (text.isBlank() || released) return
        val tts = engine
        if (!ready || tts == null) {
            pendingText = text
            return
        }
        speakNow(text)
    }

    private fun speakNow(text: String) {
        val tts = engine ?: return
        if (released) return
        if (!applyLanguage(tts, text)) {
            isSpeaking = false
            onUnavailable()
            return
        }

        val chunks = splitIntoChunks(text)
        if (chunks.isEmpty()) return

        val mySession = ++session
        chunks.forEachIndexed { index, chunk ->
            val utteranceId = "mylibrary-read-aloud-$mySession-$index"
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val result = tts.speak(chunk, queueMode, null, utteranceId)
            if (result == TextToSpeech.ERROR) {
                tts.stop()
                lastChunkId = null
                isSpeaking = false
                onUnavailable()
                return
            }
            if (index == chunks.lastIndex) lastChunkId = utteranceId
        }
        isSpeaking = true
    }

    /** Stops speaking, if anything is. */
    fun stop() {
        if (released) return
        session++
        pendingText = null
        lastChunkId = null
        engine?.stop()
        isSpeaking = false
    }

    /** Releases the engine. Called when the reader leaves the screen. */
    fun shutdown() {
        if (released) return
        released = true
        session++
        pendingText = null
        lastChunkId = null
        ready = false
        isSpeaking = false
        engine?.stop()
        engine?.shutdown()
        engine = null
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun handleError(utteranceId: String?) {
        if (released || utteranceId == null) return
        // Ignore errors from a session a newer speak/stop already replaced.
        if (!utteranceId.startsWith("mylibrary-read-aloud-$session-")) return
        session++
        lastChunkId = null
        engine?.stop()
        isSpeaking = false
        onUnavailable()
    }

    /**
     * Picks the voice language from the text itself. Arabic script needs an Arabic voice; without
     * one the platform would either stay silent or spell the letters as English, so we report it.
     */
    private fun applyLanguage(tts: TextToSpeech, text: String): Boolean {
        val arabic = ARABIC_SCRIPT.containsMatchIn(text)
        val preferred = if (arabic) ARABIC_LOCALE else Locale.getDefault()
        if (tts.isLanguageAvailable(preferred) >= TextToSpeech.LANG_AVAILABLE &&
            tts.setLanguage(preferred) >= TextToSpeech.LANG_AVAILABLE
        ) {
            return true
        }
        if (arabic) return false
        // Non-Arabic text on an unusual system locale: fall back to the engine's default.
        val fallback = tts.defaultLanguage ?: return true
        return tts.isLanguageAvailable(fallback) >= TextToSpeech.LANG_AVAILABLE &&
            tts.setLanguage(fallback) >= TextToSpeech.LANG_AVAILABLE
    }

    /**
     * Splits long chapters under the platform's per-utterance input limit, preferring a paragraph,
     * sentence or word boundary so the voice does not cut a word in half.
     */
    private fun splitIntoChunks(text: String): List<String> {
        val limit = (TextToSpeech.getMaxSpeechInputLength() - 200).coerceAtLeast(200)
        if (text.length <= limit) return listOf(text)

        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + limit, text.length)
            if (end < text.length) {
                val boundary = text.lastIndexOfAny(BOUNDARIES, end - 1)
                if (boundary > start + limit / 2) end = boundary + 1
            }
            val piece = text.substring(start, end).trim()
            if (piece.isNotEmpty()) chunks += piece
            start = end
            while (start < text.length && text[start].isWhitespace()) start++
        }
        return chunks
    }

    private companion object {
        val ARABIC_LOCALE: Locale = Locale.forLanguageTag("ar")
        val ARABIC_SCRIPT = Regex("[\\u0600-\\u06FF\\u0750-\\u077F\\u08A0-\\u08FF]")
        val BOUNDARIES = charArrayOf('\n', '.', '!', '?', '؟', '،', ';', ':', ' ')
    }
}
