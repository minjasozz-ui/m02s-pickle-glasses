package com.pickle.m02s.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.pickle.m02s.R
import com.pickle.m02s.capture.PhotoInbox
import com.pickle.m02s.core.Settings
import com.pickle.m02s.pipeline.AnswerPipeline
import com.pickle.m02s.service.AnswerService
import com.pickle.m02s.voice.VoiceQuestion
import kotlinx.coroutines.launch

/**
 * 설정 + 원터치 음성 질문 + 최근 기록.
 *
 * 화면은 일부러 단순하게 유지한다: 여행지에서 장갑 낀 손으로도 누를 수 있는 큰 버튼 하나,
 * 그 옆에 모드 전환과 최근 답변.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var settings: Settings
    private lateinit var pipeline: AnswerPipeline
    private var voice: VoiceQuestion? = null
    private var listening = false

    private lateinit var etApiKey: EditText
    private lateinit var etModel: EditText
    private lateinit var rgMode: RadioGroup
    private lateinit var spLanguage: Spinner
    private lateinit var swWatch: Switch
    private lateinit var swSpeak: Switch
    private lateinit var swContinuous: Switch
    private lateinit var btnTalk: Button
    private lateinit var tvStatus: TextView
    private lateinit var tvAnswer: TextView
    private lateinit var tvHistory: TextView
    private lateinit var btnService: Button

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            updateStatus()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        settings = Settings(this)
        settings.migratePlain(this)
        pipeline = AnswerPipeline(this)

        bindViews()
        loadSettings()
        wireActions()
        requestPermissionsIfNeeded()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                pipeline.spoken.collect { answer ->
                    tvAnswer.text = answer.text
                    tvAnswer.visibility = View.VISIBLE
                    renderHistory()
                    if (settings.continuousListening) startListening()
                }
            }
        }

        if (intent?.getBooleanExtra(EXTRA_START_LISTENING, false) == true) {
            startListening()
        }
    }

    override fun onResume() {
        super.onResume()
        renderHistory()
        updateStatus()
    }

    override fun onPause() {
        voice?.cancel()
        listening = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_START_LISTENING, false)) startListening()
    }

    // ---- 화면 ----

    private fun bindViews() {
        etApiKey = findViewById(R.id.etApiKey)
        etModel = findViewById(R.id.etModel)
        rgMode = findViewById(R.id.rgMode)
        spLanguage = findViewById(R.id.spLanguage)
        swWatch = findViewById(R.id.swWatch)
        swSpeak = findViewById(R.id.swSpeak)
        swContinuous = findViewById(R.id.swContinuous)
        btnTalk = findViewById(R.id.btnTalk)
        tvStatus = findViewById(R.id.tvStatus)
        tvAnswer = findViewById(R.id.tvAnswer)
        tvHistory = findViewById(R.id.tvHistory)
        btnService = findViewById(R.id.btnService)
    }

    private fun loadSettings() {
        etApiKey.setText(settings.apiKey)
        etModel.setText(settings.model)
        rgMode.check(if (settings.mode.isOsaka) R.id.rbOsaka else R.id.rbAssistant)
        swWatch.isChecked = settings.watchGallery
        swSpeak.isChecked = settings.speakAnswer
        swContinuous.isChecked = settings.continuousListening

        val languages = listOf("ko-KR" to "한국어", "ja-JP" to "日本語", "en-US" to "English")
        spLanguage.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, languages.map { it.second },
        )
        spLanguage.setSelection(languages.indexOfFirst { it.first == settings.listenLanguage }.coerceAtLeast(0))
    }

    private fun wireActions() {
        findViewById<Button>(R.id.btnSave).setOnClickListener {
            settings.apiKey = etApiKey.text.toString()
            settings.model = etModel.text.toString()
            settings.mode = if (rgMode.checkedRadioButtonId == R.id.rbAssistant) {
                Settings.Mode.ASSISTANT
            } else Settings.Mode.OSAKA
            settings.watchGallery = swWatch.isChecked
            settings.speakAnswer = swSpeak.isChecked
            settings.continuousListening = swContinuous.isChecked
            settings.listenLanguage = when (spLanguage.selectedItemPosition) {
                1 -> "ja-JP"
                2 -> "en-US"
                else -> "ko-KR"
            }
            Toast.makeText(this, "저장했어요", Toast.LENGTH_SHORT).show()
            if (swWatch.isChecked) AnswerService.start(this) else AnswerService.stop(this)
            updateStatus()
        }

        rgMode.setOnCheckedChangeListener { _, checkedId ->
            settings.mode = if (checkedId == R.id.rbAssistant) Settings.Mode.ASSISTANT else Settings.Mode.OSAKA
        }

        btnTalk.setOnClickListener {
            if (listening) voice?.stop() else startListening()
        }

        findViewById<Button>(R.id.btnTestPhoto).setOnClickListener {
            analyzeLatestGlassesPhoto()
        }

        findViewById<Button>(R.id.btnClearHistory).setOnClickListener {
            settings.clearHistory()
            renderHistory()
            tvAnswer.visibility = View.GONE
        }

        btnService.setOnClickListener {
            if (settings.watchGallery) {
                AnswerService.stop(this)
                settings.watchGallery = false
                swWatch.isChecked = false
                Toast.makeText(this, "자동 감지를 껐어요", Toast.LENGTH_SHORT).show()
            } else {
                settings.watchGallery = true
                swWatch.isChecked = true
                AnswerService.start(this)
                Toast.makeText(this, "자동 감지를 켰어요", Toast.LENGTH_SHORT).show()
            }
            updateStatus()
        }
    }

    private fun updateStatus() {
        val parts = mutableListOf<String>()
        parts += if (settings.apiKey.isBlank()) "❗ API 키 없음" else "API 키 OK"
        parts += if (settings.watchGallery) "자동 감지 중" else "자동 감지 꺼짐"
        parts += "모드: ${settings.mode.label}"
        tvStatus.text = parts.joinToString(" · ")
        btnService.text = if (settings.watchGallery) "자동 감지 끄기" else "자동 감지 켜기"
    }

    private fun renderHistory() {
        val entries = settings.history().take(8)
        if (entries.isEmpty()) {
            tvHistory.text = "아직 기록이 없어요. 안경으로 사진을 찍거나 아래 버튼으로 말해 보세요."
            return
        }
        val fmt = DateFormat.getTimeFormat(this)
        tvHistory.text = entries.joinToString("\n\n") { e ->
            val head = "${fmt.format(e.atMs)} · ${e.mode.label}" +
                if (e.question.isNotBlank() && e.question != "사진") " · \"${e.question}\"" else " · 사진"
            val body = if (e.error) "⚠ ${e.text}" else e.text
            "$head\n$body"
        }
    }

    // ---- 음성 ----

    private fun startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissionsIfNeeded()
            Toast.makeText(this, "마이크 권한을 먼저 허용해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        voice?.cancel()
        listening = true
        btnTalk.text = "듣는 중… (탭하여 멈춤)"
        tvAnswer.visibility = View.GONE
        tvStatus.text = "🎤 말해 주세요"
        voice = VoiceQuestion(
            context = this,
            language = settings.listenLanguage,
            onResult = { text ->
                listening = false
                btnTalk.text = getString(R.string.talk_button)
                tvStatus.text = "🤔 생각 중…"
                pipeline.answerQuestion(text)
            },
            onError = { message ->
                listening = false
                btnTalk.text = getString(R.string.talk_button)
                tvStatus.text = "⚠ $message"
            },
            onEnd = {
                listening = false
                btnTalk.text = getString(R.string.talk_button)
                updateStatus()
            },
        ).also { it.start() }
    }

    // ---- 사진 ----

    private fun analyzeLatestGlassesPhoto() {
        tvStatus.text = "🔎 최근 안경 사진 찾는 중…"
        val shot = PhotoInbox(this).latest()
        if (shot == null) {
            tvStatus.text = "안경 앱 폴더(HeyCyan)에 저장된 사진이 아직 없어요"
            return
        }
        tvStatus.text = "📷 사진 분석 중… (${shot.jpeg.size / 1024}KB)"
        pipeline.answerPhoto(shot.jpeg)
    }

    private fun requestPermissionsIfNeeded() {
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wanted += Manifest.permission.BLUETOOTH_SCAN
            wanted += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wanted += Manifest.permission.POST_NOTIFICATIONS
            wanted += Manifest.permission.READ_MEDIA_IMAGES
        } else {
            wanted += Manifest.permission.READ_EXTERNAL_STORAGE
        }
        wanted += Manifest.permission.RECORD_AUDIO

        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    companion object {
        const val ACTION_LISTEN = "com.pickle.m02s.LISTEN"
        const val EXTRA_START_LISTENING = "start_listening"
    }
}
