package com.pickle.m02s.pipeline

import android.content.Context
import android.util.Log
import com.pickle.m02s.ai.GeminiClient
import com.pickle.m02s.audio.GlassesSpeaker
import com.pickle.m02s.core.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 사진·질문 → Gemini → 안경 스피커. 앱의 심장부.
 *
 * 사진이 들어온 시각과 첫 소리까지의 시간을 기록해 두면 나중에 지연을 튜닝할 수 있다
 * (아이폰 단축어 조합이 8~9초였고, 여기서는 3~6초를 목표로 한다).
 * 화면이 꺼져 있어도 동작하도록 Context 는 applicationContext 만 들고 있는다.
 */
class AnswerPipeline(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val speaker = GlassesSpeaker(appContext)
    private val settings = Settings(appContext)

    data class Answer(
        val text: String,
        val question: String,
        val mode: Settings.Mode,
        val elapsedMs: Long,
        val atMs: Long = System.currentTimeMillis(),
        val error: Boolean = false,
    )

    private val _lastAnswer = MutableStateFlow<Answer?>(null)
    val lastAnswer: StateFlow<Answer?> = _lastAnswer

    /** 답을 다 읽었을 때(연속 대화에서 다시 듣기 시작하는 신호). */
    private val _spoken = MutableSharedFlow<Answer>(extraBufferCapacity = 4)
    val spoken: SharedFlow<Answer> = _spoken

    fun warmUp() = speaker.warmUp()

    fun stopSpeaking() = speaker.stop()

    fun shutdown() = speaker.shutdown()

    /** 안경 앱이 저장한 사진 한 장. */
    fun answerPhoto(jpeg: ByteArray, mode: Settings.Mode = settings.mode) {
        scope.launch {
            val started = System.currentTimeMillis()
            val question = "사진"
            val answer = try {
                val text = withContext(Dispatchers.IO) {
                    GeminiClient(settings.apiKey, settings.model).ask(jpeg, mode.prompt)
                }
                Answer(text, question, mode, System.currentTimeMillis() - started)
            } catch (e: Exception) {
                Log.w(TAG, "gemini photo failed", e)
                Answer(e.message ?: "Gemini 호출 실패", question, mode,
                    System.currentTimeMillis() - started, error = true)
            }
            publish(answer)
        }
    }

    /** 말로 물은 질문(사진 없이). */
    fun answerQuestion(question: String, mode: Settings.Mode = settings.mode) {
        scope.launch {
            val started = System.currentTimeMillis()
            val full = buildString {
                appendLine(mode.prompt)
                appendLine()
                appendLine("내 질문: $question")
                append("질문에 바로 답해 줘. 사진이 필요한 질문이면 짧게 되물어.")
            }
            val answer = try {
                val text = withContext(Dispatchers.IO) {
                    GeminiClient(settings.apiKey, settings.model).askText(full)
                }
                Answer(text, question, mode, System.currentTimeMillis() - started)
            } catch (e: Exception) {
                Log.w(TAG, "gemini question failed", e)
                Answer(e.message ?: "Gemini 호출 실패", question, mode,
                    System.currentTimeMillis() - started, error = true)
            }
            publish(answer)
        }
    }

    private suspend fun publish(answer: Answer) {
        _lastAnswer.value = answer
        settings.addHistory(
            Settings.Entry(answer.text, answer.question, answer.mode, answer.atMs, answer.error),
        )
        if (settings.speakAnswer) {
            speaker.ensureHeadsetRoute()
            speaker.speak(answer.text)
        }
        _spoken.tryEmit(answer)
    }

    companion object {
        private const val TAG = "AnswerPipeline"
    }
}
