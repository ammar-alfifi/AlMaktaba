package com.mylibrary.core.data.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.mylibrary.core.common.AppError
import com.mylibrary.core.common.AppResult
import com.mylibrary.core.domain.engine.SpeechEngine
import com.mylibrary.core.domain.engine.SpeechSegment
import com.mylibrary.core.domain.engine.SpeechVoice
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The `:app` [SpeechEngine]: the platform text-to-speech engine, with cast pitches.
 *
 * Narration speaks at pitch 1.0; each named speaker gets a stable pitch derived from their name
 * (0.85..1.15), so a dialogue keeps distinct voices without any downloaded model. Neural voices
 * (sherpa/Piper in the personal build, Spike S8) implement the same contract behind the same
 * interface — the reader's cast assignment is already correct either way.
 *
 * Segments are spoken sequentially and this suspends until the last one finishes (or a generous
 * timeout passes, so a wedged platform engine can never hang the reader). The engine is a
 * process-lifetime singleton; [stop] silences it, and the OS reclaims it with the process.
 */
@Singleton
class AndroidSpeechEngine @Inject constructor(
    @ApplicationContext context: Context,
) : SpeechEngine {

    override val name: String = "android-tts"

    @Volatile
    private var ready: Boolean = false

    @Volatile
    private var generation: Int = 0

    private val pending = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val lock = Any()

    private val engine = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
    }.apply {
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = complete(utteranceId)
            override fun onError(utteranceId: String?) = complete(utteranceId)

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(utteranceId: String?, errorCode: Int) = complete(utteranceId)
        })
    }

    override fun isAvailable(): Boolean = ready

    override fun availableVoices(): List<SpeechVoice> {
        if (!ready) return emptyList()
        return engine.voices.orEmpty().map { voice ->
            SpeechVoice(
                id = voice.name,
                displayName = voice.name,
                languageTag = voice.locale?.toLanguageTag().orEmpty(),
                isBundledModel = false,
            )
        }
    }

    override suspend fun speak(segments: List<SpeechSegment>): AppResult<Unit> =
        withContext(Dispatchers.IO) {
            if (!ready) {
                return@withContext AppResult.Failure(
                    AppError.DecoderUnavailable("tts", "Text-to-speech is not ready on this device"),
                )
            }
            val myGeneration = synchronized(lock) { ++generation }
            for ((index, segment) in segments.withIndex()) {
                if (synchronized(lock) { generation } != myGeneration) break
                if (segment.text.isBlank()) continue
                engine.setPitch(pitchFor(segment.speaker))
                val utteranceId = "almaktaba-$myGeneration-$index"
                val done = CompletableDeferred<Unit>()
                synchronized(lock) { pending[utteranceId] = done }
                val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                engine.speak(segment.text, queueMode, null, utteranceId)
                // Generous ceiling: ~30s per 200 chars, min 60s — a stuck engine must not hang us.
                val timeoutMs = 60_000L + segment.text.length * 150L
                withTimeoutOrNull(timeoutMs) { done.await() }
                synchronized(lock) { pending.remove(utteranceId) }
            }
            AppResult.Success(Unit)
        }

    override fun stop() {
        synchronized(lock) {
            generation++
            pending.values.forEach { it.complete(Unit) }
            pending.clear()
        }
        engine.stop()
    }

    /** Stable per-speaker pitch: narration 1.0, named speakers spread over 0.85..1.15. */
    private fun pitchFor(speaker: String?): Float {
        if (speaker.isNullOrBlank()) return 1.0f
        val hash = speaker.hashCode().mod(61) // 0..60
        return 0.85f + hash * (0.30f / 60f)
    }

    private fun complete(utteranceId: String?) {
        if (utteranceId == null) return
        synchronized(lock) { pending.remove(utteranceId) }?.complete(Unit)
    }
}
