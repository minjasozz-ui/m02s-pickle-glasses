package com.pickle.m02s.core

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.pickle.m02s.BuildConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * 앱 설정 + 최근 기록.
 *
 * Gemini API 키는 EncryptedSharedPreferences(Android Keystore) 에 넣는다. Keystore 를 못 쓰는
 * 기기에서는 평문 SharedPreferences 로 조용히 내려간다(앱이 죽는 것보다 낫다).
 */
class Settings(context: Context) {

    private val prefs: SharedPreferences = open(context.applicationContext)

    // ---- Gemini ----
    var apiKey: String
        get() = prefs.getString(KEY_API, "") ?: ""
        set(value) = prefs.edit().putString(KEY_API, value.trim()).apply()

    var model: String
        get() = (prefs.getString(KEY_MODEL, BuildConfig.DEFAULT_MODEL) ?: BuildConfig.DEFAULT_MODEL)
            .ifBlank { BuildConfig.DEFAULT_MODEL }
        set(value) = prefs.edit().putString(
            KEY_MODEL, value.trim().ifBlank { BuildConfig.DEFAULT_MODEL },
        ).apply()

    /** 음성 인식 언어(BCP-47). 오사카에서는 ja-JP 로 두면 일본어 발화도 받아쓴다. */
    var listenLanguage: String
        get() = prefs.getString(KEY_LISTEN_LANG, "ko-KR") ?: "ko-KR"
        set(value) = prefs.edit().putString(KEY_LISTEN_LANG, value).apply()

    // ---- 모드 ----
    var mode: Mode
        get() = runCatching { Mode.valueOf(prefs.getString(KEY_MODE, Mode.OSAKA.name)!!) }
            .getOrDefault(Mode.OSAKA)
        set(value) = prefs.edit().putString(KEY_MODE, value.name).apply()

    // ---- 동작 스위치 ----
    var watchGallery: Boolean
        get() = prefs.getBoolean(KEY_WATCH, true)
        set(value) = prefs.edit().putBoolean(KEY_WATCH, value).apply()

    var speakAnswer: Boolean
        get() = prefs.getBoolean(KEY_SPEAK, true)
        set(value) = prefs.edit().putBoolean(KEY_SPEAK, value).apply()

    /** 답을 읽은 뒤 다시 듣기(연속 대화). */
    var continuousListening: Boolean
        get() = prefs.getBoolean(KEY_CONTINUOUS, false)
        set(value) = prefs.edit().putBoolean(KEY_CONTINUOUS, value).apply()

    var lastPhotoId: Long
        get() = prefs.getLong(KEY_LAST_PHOTO, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_PHOTO, value).apply()

    var lastGlassesMac: String
        get() = prefs.getString(KEY_MAC, "") ?: ""
        set(value) = prefs.edit().putString(KEY_MAC, value).apply()

    // ---- 최근 기록 ----
    data class Entry(val text: String, val question: String, val mode: Mode, val atMs: Long, val error: Boolean)

    fun history(): List<Entry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(
                    text = o.optString("text"),
                    question = o.optString("question"),
                    mode = runCatching { Mode.valueOf(o.optString("mode")) }.getOrDefault(Mode.OSAKA),
                    atMs = o.optLong("at"),
                    error = o.optBoolean("error"),
                )
            }
        }.getOrElse { emptyList() }
    }

    fun addHistory(entry: Entry) {
        val list = ArrayList(history())
        list.add(0, entry)
        val trimmed = list.take(MAX_HISTORY)
        val arr = JSONArray()
        trimmed.forEach { e ->
            arr.put(JSONObject().apply {
                put("text", e.text)
                put("question", e.question)
                put("mode", e.mode.name)
                put("at", e.atMs)
                put("error", e.error)
            })
        }
        prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun clearHistory() = prefs.edit().remove(KEY_HISTORY).apply()

    /** 마이그레이션: 예전 평문 파일에 키가 있으면 옮겨 온다. */
    fun migratePlain(context: Context) {
        if (apiKey.isNotBlank()) return
        val plain = context.getSharedPreferences("m02s_settings", Context.MODE_PRIVATE)
        val old = plain.getString("api_key", null) ?: return
        if (old.isNotBlank()) {
            apiKey = old
            plain.edit().remove("api_key").apply()
        }
    }

    enum class Mode(val label: String, val prompt: String) {
        OSAKA(
            "오사카 번역",
            """
            너는 일본 오사카를 여행하는 한국인을 돕는 통역 도슨트다. 사진을 보고 다음 순서로 한국어로 답해.
            1) 한 줄 요약: 이게 무엇인지(메뉴판/간판/약국 설명/안내문 등).
            2) 핵심 내용: 중요한 항목만 골라 "일본어 - 한국어"로, 가격이 있으면 숫자를 그대로.
            3) 추천: 여행자에게 가장 무난한 선택 1~2개와 이유.
            4) 필요하면 점원에게 할 한 문장(일본어 + 한국어 뜻).
            답은 소리로 읽어 주니 5줄 안팎의 짧은 문장으로, 숫자와 고유명사는 또박또박 말해.
            """.trimIndent(),
        ),
        ASSISTANT(
            "일상 비서",
            """
            너는 나의 친근한 비서 '피클'이다. 사진을 보고 내가 바로 쓸 수 있는 정보를 한국어로 말해.
            물건이면 용도·주의점, 문서면 핵심 3가지, 풍경이면 지금 눈앞에 뭐가 있는지.
            소리로 듣기 좋게 3~5문장, 다정하지만 과하지 않게. 모르는 것은 모른다고 말해.
            """.trimIndent(),
        );

        val isOsaka: Boolean get() = this == OSAKA
    }

    companion object {
        private const val TAG = "Settings"
        private const val FILE_SECURE = "m02s_secure"
        private const val KEY_API = "api_key"
        private const val KEY_MODEL = "model"
        private const val KEY_MODE = "mode"
        private const val KEY_WATCH = "watch_gallery"
        private const val KEY_SPEAK = "speak"
        private const val KEY_CONTINUOUS = "continuous"
        private const val KEY_LISTEN_LANG = "listen_language"
        private const val KEY_LAST_PHOTO = "last_photo_id"
        private const val KEY_MAC = "glasses_mac"
        private const val KEY_HISTORY = "history"
        private const val MAX_HISTORY = 20

        private fun open(context: Context): SharedPreferences = runCatching {
            val master = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                FILE_SECURE,
                master,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            ) as SharedPreferences
        }.getOrElse {
            Log.w(TAG, "EncryptedSharedPreferences unavailable; falling back to plain prefs", it)
            context.getSharedPreferences("m02s_plain", Context.MODE_PRIVATE)
        }
    }
}
