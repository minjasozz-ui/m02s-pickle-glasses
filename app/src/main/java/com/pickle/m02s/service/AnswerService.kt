package com.pickle.m02s.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.pickle.m02s.R
import com.pickle.m02s.capture.PhotoInbox
import com.pickle.m02s.core.Settings
import com.pickle.m02s.pipeline.AnswerPipeline
import com.pickle.m02s.ui.MainActivity

/**
 * 안경 사진을 계속 지켜보는 포그라운드 서비스.
 *
 * - 안경 앱(HeyCyan)이 새 사진을 폰에 저장하면 MediaStore 변경을 받아 바로 분석한다.
 * - 알림의 "말로 묻기" 버튼은 앱을 열어 음성 인식을 바로 시작한다
 *   (Android 13+ 는 백그라운드에서 마이크를 여는 것을 막으므로, 사용자가 누른 알림에서
 *   화면을 띄워 그 화면에서 마이크를 여는 방식이 가장 확실하다).
 */
class AnswerService : Service() {

    private lateinit var inbox: PhotoInbox
    private lateinit var pipeline: AnswerPipeline
    private lateinit var settings: Settings

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        settings.migratePlain(this)
        inbox = PhotoInbox(this)
        pipeline = AnswerPipeline(this)
        pipeline.warmUp()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)

        if (settings.watchGallery) {
            var from = settings.lastPhotoId
            if (from == 0L) {
                // 첫 실행: 이미 쌓여 있는 사진을 몰래 다 분석하지 않고, 지금 지점부터 본다.
                from = inbox.latestId().also { settings.lastPhotoId = it }
            }
            inbox.start(from) { shot ->
                Log.i(TAG, "new glasses photo id=${shot.id} bytes=${shot.jpeg.size}")
                settings.lastPhotoId = shot.id
                updateNotification("사진 분석 중…")
                pipeline.answerPhoto(shot.jpeg)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        inbox.stop()
        pipeline.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "안경 답변", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(text: String = "안경 앱이 저장한 사진을 기다리는 중"): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val listen = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_LISTEN)
                .putExtra(MainActivity.EXTRA_START_LISTENING, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 2,
            Intent(this, AnswerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("M02S 피클")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "말로 묻기", listen)
            .addAction(0, "끄기", stop)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(text: String) {
        runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
        }
    }

    companion object {
        private const val TAG = "AnswerService"
        private const val CHANNEL_ID = "m02s_answer"
        private const val NOTIFICATION_ID = 4021
        const val ACTION_START = "com.pickle.m02s.START"
        const val ACTION_STOP = "com.pickle.m02s.STOP"

        fun start(context: Context) {
            val intent = Intent(context, AnswerService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AnswerService::class.java))
        }
    }
}
