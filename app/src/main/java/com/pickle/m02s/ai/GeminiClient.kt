package com.pickle.m02s.ai

import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini REST(generateContent) 최소 클라이언트.
 *
 * - 외부 라이브러리 없이 HttpURLConnection + org.json 만 쓴다(빌드 환경을 가볍게 유지).
 * - 사진은 inlineData(base64) 로 한 장만 보낸다. 1초에 한 장이면 충분하고, 그 이상은 느려지기만 한다.
 * - 모델 이름은 설정에서 바꿀 수 있다(기본값 BuildConfig.DEFAULT_MODEL).
 */
class GeminiClient(private val apiKey: String, private val model: String) {

    class Failure(message: String, val statusCode: Int = 0) : Exception(message)

    /** 사진 + 지시문. */
    fun ask(jpeg: ByteArray, prompt: String, mimeType: String = "image/jpeg"): String {
        val parts = JSONArray().apply {
            put(JSONObject().put("text", prompt))
            put(JSONObject().put("inline_data", JSONObject().apply {
                put("mime_type", mimeType)
                put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP))
            }))
        }
        return post(parts)
    }

    /** 글만. */
    fun askText(prompt: String): String =
        post(JSONArray().apply { put(JSONObject().put("text", prompt)) })

    private fun post(parts: JSONArray): String {
        if (apiKey.isBlank()) throw Failure("Gemini API 키가 비어 있습니다")
        val body = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("parts", parts)
                })
            })
            put("generationConfig", JSONObject().apply {
                put("temperature", 0.3)
                put("maxOutputTokens", 512)
            })
        }

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("x-goog-api-key", apiKey)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            if (code !in 200..299) {
                Log.w(TAG, "HTTP $code: $text")
                throw Failure(errorMessage(code, text), code)
            }
            return extractText(text) ?: throw Failure("응답에 텍스트가 없습니다")
        } finally {
            conn.disconnect()
        }
    }

    private fun errorMessage(code: Int, body: String): String {
        val detail = runCatching {
            JSONObject(body).getJSONObject("error").getString("message")
        }.getOrNull()
        return when (code) {
            400 -> "요청이 거절되었습니다: ${detail ?: "모델 이름/키를 확인해 주세요"}"
            403, 401 -> "API 키가 거절되었습니다: ${detail ?: "키를 다시 확인해 주세요"}"
            429 -> "무료 사용량을 다 썼습니다: ${detail ?: "잠시 뒤 다시 시도"}"
            else -> "Gemini 오류($code): ${detail ?: body.take(120)}"
        }
    }

    companion object {
        private const val TAG = "GeminiClient"

        fun extractText(json: String): String? {
            val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
            val candidates = root.optJSONArray("candidates") ?: return null
            val parts = candidates.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return null
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                parts.optJSONObject(i)?.optString("text")?.let { if (it.isNotBlank()) sb.append(it) }
            }
            return sb.toString().trim().ifBlank { null }
        }
    }
}
