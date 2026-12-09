package com.example.ai_interview_v2

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import io.flutter.plugin.common.EventChannel

/**
 * 前台录音服务：AudioRecord 采集 16kHz / 单声道 / PCM16，100ms 一帧，
 * 经 EventChannel 推给 Flutter 层，再由 WebSocket 发往服务端。
 * 前台服务（microphone 类型）保证熄屏 / 揣兜时系统不回收录音。
 */
class RecorderService : Service() {

    companion object {
        @Volatile
        var eventSink: EventChannel.EventSink? = null

        private const val NOTI_ID = 1001
        private const val CHANNEL_ID = "interview_recorder"
        private const val SAMPLE_RATE = 16000
        private const val FRAME_BYTES = SAMPLE_RATE / 10 * 2 // 100ms PCM16 = 3200 字节
    }

    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        startForegroundCompat()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (record == null) {
            startRecording()
        }
        return START_STICKY
    }

    private fun startForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "面试录音", NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
        val builder: Notification.Builder =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
        builder.setSmallIcon(applicationInfo.icon)
            .setContentTitle("AI 面试助手")
            .setContentText("正在录音，熄屏也可继续")
            .setOngoing(true)
        val notification = builder.build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTI_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTI_ID, notification)
        }
    }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            emitError("未获得麦克风权限")
            stopSelf()
            return
        }
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, FRAME_BYTES * 2)
        )
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            emitError("录音初始化失败（可能被其他应用占用）")
            stopSelf()
            return
        }
        record = rec
        rec.startRecording()
        worker = Thread {
            val me = Thread.currentThread()
            val frame = ByteArray(FRAME_BYTES)
            while (record === rec && !me.isInterrupted) {
                val n = rec.read(frame, 0, frame.size)
                if (n > 0) {
                    // 必须拷贝：EventChannel 在主线程异步编码，原数组下一轮会被覆写
                    emit(frame.copyOf(n))
                } else if (n < 0) {
                    break
                }
            }
        }
        worker?.start()
    }

    private fun emit(bytes: ByteArray) {
        val sink = eventSink ?: return
        mainHandler.post {
            try {
                sink.success(bytes)
            } catch (e: Exception) {
                // Flutter 侧已取消监听
            }
        }
    }

    private fun emitError(message: String) {
        val sink = eventSink ?: return
        mainHandler.post {
            try {
                sink.success(mapOf("event" to "error", "message" to message))
            } catch (e: Exception) {
            }
        }
    }

    override fun onDestroy() {
        val rec = record
        record = null
        worker?.interrupt()
        try {
            rec?.stop()
        } catch (e: Exception) {
        }
        rec?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
