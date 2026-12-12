package com.pickle.m02s.capture

import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * 안경 앱이 폰에 저장한 사진을 집어 온다.
 *
 * M02S 는 촬영 명령 자체가 벤더 인증 게이트(서명 티켓)에 막혀 있어, 서드파티 앱이 셔터를
 * 직접 누를 수 없다(docs/SDK-NOTES.md 참고). 대신 안경 앱이 저장한 사진을 감시해서
 * 그 사진으로 Gemini 에 묻는 구조를 기본으로 둔다. 게이트가 열리는 기기/앱 프로비저닝이
 * 생기면 VendorCapture 로 갈아끼우면 된다.
 */
class PhotoInbox(private val context: Context) {

    data class Shot(val id: Long, val uri: Uri, val jpeg: ByteArray, val takenAtMs: Long)

    private var observer: ContentObserver? = null

    /**
     * 새 사진이 올라오면 [onShot] 을 부른다. [afterId] 보다 큰 id 만 대상.
     * 안경 앱 폴더 이름(heycyan/cyanbridge)이 보이면 그 사진을 우선한다.
     */
    fun start(afterId: Long, onShot: (Shot) -> Unit) {
        stop()
        val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val handler = Handler(Looper.getMainLooper())
        val obs = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, changeUri: Uri?) {
                runCatching { scan(afterId, onShot) }.onFailure { Log.w(TAG, "scan failed", it) }
            }
        }
        observer = obs
        context.contentResolver.registerContentObserver(uri, true, obs)
        // 서비스가 켜진 시점 이후에 찍힌 사진부터 본다.
        runCatching { scan(afterId, onShot) }
    }

    fun stop() {
        observer?.let { runCatching { context.contentResolver.unregisterContentObserver(it) } }
        observer = null
    }

    /** 가장 최근에 저장된 안경 사진 1장(시험 버튼용). */
    fun latest(): Shot? {
        var found: Shot? = null
        query(order = "${MediaStore.Images.Media._ID} DESC LIMIT 1", selection = null, args = null) { shot ->
            if (found == null) found = shot
        }
        return found
    }

    /** 지금까지 저장된 안경 사진의 최대 id(첫 실행 때 과거 사진을 몽땅 분석하지 않도록). */
    fun latestId(): Long {
        var max = 0L
        query(order = "${MediaStore.Images.Media._ID} DESC LIMIT 1", selection = null, args = null) {
            if (it.id > max) max = it.id
        }
        return max
    }

    private fun scan(afterId: Long, onShot: (Shot) -> Unit) {
        query(
            order = "${MediaStore.Images.Media._ID} ASC LIMIT 3",
            selection = "${MediaStore.Images.Media._ID} > ?",
            args = arrayOf(afterId.toString()),
            onShot = onShot,
        )
    }

    private fun query(order: String, selection: String?, args: Array<String>?, onShot: (Shot) -> Unit) {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.RELATIVE_PATH,
        )
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args, order,
        )?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val dateCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val pathCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val addedSec = c.getLong(dateCol)
                val path = c.getString(pathCol) ?: ""
                // 안경 앱 폴더가 아니면 건너뛴다(스크린샷·카메라 사진과 섞이지 않게).
                if (!isGlassesFolder(path)) continue
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val jpeg = readJpeg(uri) ?: continue
                onShot(Shot(id, uri, jpeg, addedSec * 1000))
            }
        }
    }

    private fun isGlassesFolder(path: String): Boolean {
        val p = path.lowercase()
        return p.contains("heycyan") || p.contains("cyanbridge") || p.contains("m02s") ||
            p.contains("dcim/glasses")
    }

    /** 긴 변 1280px 로 줄여 JPEG 로 만든다(전송량·지연 절감). */
    private fun readJpeg(uri: Uri): ByteArray? = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0) return bytes

        var sample = 1
        while (max(opts.outWidth, opts.outHeight) / sample > 1600) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return bytes

        val longSide = max(bmp.width, bmp.height)
        val scaled = if (longSide > 1280) {
            val ratio = 1280f / longSide
            Bitmap.createScaledBitmap(bmp, (bmp.width * ratio).toInt(), (bmp.height * ratio).toInt(), true)
        } else bmp

        ByteArrayOutputStream().use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            out.toByteArray()
        }
    }.onFailure { Log.w(TAG, "read photo failed: $uri", it) }.getOrNull()

    companion object {
        private const val TAG = "PhotoInbox"
    }
}
