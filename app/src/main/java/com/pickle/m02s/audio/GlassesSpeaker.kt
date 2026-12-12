package com.pickle.m02s.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * 답변을 안경 스피커로 읽어 준다.
 *
 * M02S 는 폰에 클래식 블루투스 헤드셋(A2DP/HFP)으로 붙는다. 그래서 벤더 SDK 없이
 * 표준 TextToSpeech + 미디어 스트림만으로 안경에서 소리가 난다(전화 모드면 SCO).
 */
class GlassesSpeaker(context: Context) {

    private val appContext = context.applicationContext
    private val ready = AtomicBoolean(false)
    private var tts: TextToSpeech? = null
    private var pendingInit: ((Boolean) -> Unit)? = null

    fun warmUp() {
        if (tts != null) return
        tts = TextToSpeech(appContext) { status ->
            val ok = status == TextToSpeech.SUCCESS
            ready.set(ok)
            tts?.let {
                it.language = Locale.KOREAN
                it.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                runCatching { it.setSpeechRate(1.05f) }
            }
            Log.i(TAG, "TTS init: $ok")
            pendingInit?.invoke(ok)
            pendingInit = null
        }
    }

    /** 전화 통화 중이면 SCO 로, 아니면 A2DP 로 자연스럽게 나간다. */
    fun ensureHeadsetRoute() {
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        @Suppress("DEPRECATION")
        if (am.isBluetoothScoAvailableOffCall) {
            runCatching { am.mode = AudioManager.MODE_NORMAL }
        }
    }

    suspend fun speak(text: String, flush: Boolean = true): Boolean {
        warmUp()
        if (!ready.get()) {
            val ok = suspendCancellableCoroutine<Boolean> { cont ->
                pendingInit = { if (cont.isActive) cont.resume(it) }
            }
            if (!ok) return false
        }
        val engine = tts ?: return false
        return suspendCancellableCoroutine { cont ->
            val id = "m02s-" + System.currentTimeMillis()
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (cont.isActive) cont.resume(true)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    if (cont.isActive) cont.resume(false)
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    if (cont.isActive) cont.resume(false)
                }
            })
            val params = Bundle()
            val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val queued = engine.speak(text, mode, params, id)
            if (queued != TextToSpeech.SUCCESS && cont.isActive) cont.resume(false)
        }
    }

    fun stop() {
        runCatching { tts?.stop() }
    }

    fun shutdown() {
        runCatching { tts?.shutdown() }
        tts = null
        ready.set(false)
    }

    companion object {
        private const val TAG = "GlassesSpeaker"
    }
}
