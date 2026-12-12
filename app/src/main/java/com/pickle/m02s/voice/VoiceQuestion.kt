package com.pickle.m02s.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * 안경 마이크로 질문을 받아쓴다.
 *
 * M02S 는 폰에 클래식 블루투스 헤드셋으로 붙어 있으므로, SCO 를 열어 두면 SpeechRecognizer 가
 * 폰 마이크가 아니라 안경 마이크 입력을 쓴다. 통화 모드가 아닐 때는 A2DP 출력만으로도
 * 답변은 안경으로 나간다.
 */
class VoiceQuestion(
    private val context: Context,
    private val language: String,
    private val onResult: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onEnd: () -> Unit = {},
) {

    private var recognizer: SpeechRecognizer? = null
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var listening = false

    fun start() {
        if (listening) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onError("이 폰에서 음성 인식을 쓸 수 없어요. Google 앱을 설치/업데이트해 주세요.")
            onEnd()
            return
        }
        beginBluetoothMic()
        listening = true
        val r = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}

            override fun onError(error: Int) {
                listening = false
                endBluetoothMic()
                onError(describe(error))
                onEnd()
            }

            override fun onResults(results: Bundle?) {
                listening = false
                endBluetoothMic()
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (text.isBlank()) onError("잘 못 들었어요. 한 번 더 말해 주세요.") else onResult(text)
                onEnd()
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        }
        runCatching { r.startListening(intent) }.onFailure {
            listening = false
            endBluetoothMic()
            onError("음성 인식을 시작하지 못했어요: ${it.message}")
            onEnd()
        }
    }

    fun stop() {
        runCatching { recognizer?.stopListening() }
        release()
        endBluetoothMic()
    }

    fun cancel() {
        runCatching { recognizer?.cancel() }
        release()
        endBluetoothMic()
    }

    private fun release() {
        listening = false
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun beginBluetoothMic() {
        val am = audio ?: return
        runCatching {
            @Suppress("DEPRECATION")
            if (am.isBluetoothScoAvailableOffCall) {
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                @Suppress("DEPRECATION")
                am.startBluetoothSco()
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = true
            }
        }.onFailure { Log.w(TAG, "SCO start failed", it) }
    }

    private fun endBluetoothMic() {
        val am = audio ?: return
        runCatching {
            @Suppress("DEPRECATION")
            if (am.isBluetoothScoOn) {
                @Suppress("DEPRECATION")
                am.stopBluetoothSco()
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = false
            }
            am.mode = AudioManager.MODE_NORMAL
        }
    }

    private fun describe(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "마이크 입력에 문제가 있어요."
        SpeechRecognizer.ERROR_CLIENT -> "음성 인식이 중간에 끊겼어요."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한을 허용해 주세요."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "인터넷이 불안정해 인식이 안 됐어요."
        SpeechRecognizer.ERROR_NO_MATCH -> "잘 못 들었어요. 한 번 더 말해 주세요."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "말소리를 못 들었어요."
        else -> "음성 인식 오류($error)"
    }

    companion object {
        private const val TAG = "VoiceQuestion"
    }
}
