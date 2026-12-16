package com.zhongzi.autoclockin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.trinadhthatakula.wadb.Wadb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WirelessPairingService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var closePairingSession: (() -> Unit)? = null
    @Volatile
    private var discoveredPort: Int? = null
    @Volatile
    private var isProcessingCode = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopDiscovery()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SUBMIT_CODE -> {
                val code = intent.getStringExtra(EXTRA_PAIRING_CODE)?.trim() ?: ""
                val port = intent.getIntExtra(EXTRA_PAIRING_PORT, discoveredPort ?: -1)
                if (code.isNotEmpty() && port > 0) {
                    handlePairingCode(port, code)
                } else {
                    postResultNotification(false, "未捕获到有效配对端口或 6 位配对码，请重新点开配对码弹窗。")
                }
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIF_ID_PAIRING, buildWaitingNotification())
                startDiscovery()
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        stopDiscovery()
        super.onDestroy()
    }

    private fun startDiscovery() {
        stopDiscovery()
        discoveredPort = null
        isProcessingCode = false
        ConfigManager(this).appendLog("INFO", "已启动无线调试配对监听，等待打开“使用配对码配对设备”...")

        mainHandler.post {
            try {
                val s = Wadb.discoverPairingPort(
                    applicationContext,
                    { port ->
                        if (!isProcessingCode) {
                            discoveredPort = port
                            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                            if (port != null) {
                                ConfigManager(this).appendLog("INFO", "已发现无线调试配对端口: $port")
                                nm.notify(NOTIF_ID_PAIRING, buildInputCodeNotification(port))
                            } else {
                                nm.notify(NOTIF_ID_PAIRING, buildWaitingNotification())
                            }
                        }
                    },
                    { err ->
                        ConfigManager(this).appendLog("WARN", "配对端口监听提示: $err")
                    }
                )
                closePairingSession = { s.close() }
            } catch (e: Exception) {
                ConfigManager(this).appendLog("ERROR", "启动配对监听失败: ${e.message}")
                postResultNotification(false, "启动配对监听失败: ${e.message}")
                stopSelf()
            }
        }
    }

    private fun stopDiscovery() {
        val closer = closePairingSession
        closePairingSession = null
        if (closer != null) {
            mainHandler.post {
                try {
                    closer.invoke()
                } catch (_: Exception) {}
            }
        }
    }

    private fun handlePairingCode(port: Int, code: String) {
        if (isProcessingCode) return
        isProcessingCode = true
        stopDiscovery()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(
            NOTIF_ID_PAIRING,
            NotificationCompat.Builder(this, CHANNEL_PAIRING)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("正在配对并执行永久授权...")
                .setContentText("端口 $port · 请保持无线调试开启几秒钟")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
        )

        CoroutineScope(Dispatchers.IO).launch {
            val (ok, msg) = WirelessAdbHelper.pairAndGrantPermanentPermission(applicationContext, port, code)
            postResultNotification(ok, msg)
            mainHandler.post {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_PAIRING, "无线调试配对引导", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    private fun buildWaitingNotification(): Notification {
        val stopIntent = Intent(this, WirelessPairingService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this,
            7002,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_PAIRING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("正在监听无线调试配对...")
            .setContentText("请在开发者选项中打开「无线调试」→「使用配对码配对设备」")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(0, "停止监听", stopPi)
            .build()
    }

    private fun buildInputCodeNotification(port: Int): Notification {
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("输入 6 位配对码")
            .build()

        val replyIntent = Intent(this, PairingReplyReceiver::class.java).apply {
            action = PairingReplyReceiver.ACTION_REPLY_CODE
            putExtra(EXTRA_PAIRING_PORT, port)
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPi = PendingIntent.getBroadcast(this, 7001, replyIntent, replyFlags)

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "输入 6 位配对码",
            replyPi
        ).addRemoteInput(remoteInput).build()

        val stopIntent = Intent(this, WirelessPairingService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this,
            7002,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_PAIRING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("发现配对服务 (端口 $port)")
            .setContentText("点下方按钮直接输入 6 位配对码即可完成永久授权")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .addAction(replyAction)
            .addAction(0, "取消", stopPi)
            .build()
    }

    private fun postResultNotification(ok: Boolean, msg: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val openAppPi = PendingIntent.getActivity(
            this,
            7003,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_PAIRING)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (ok) "永久授权成功！" else "无线调试授权未完成")
            .setContentText(msg)
            .setStyle(NotificationCompat.BigTextStyle().bigText(msg))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAppPi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID_RESULT, notif)
    }

    companion object {
        const val CHANNEL_PAIRING = "zhongzi_wireless_pairing"
        const val NOTIF_ID_PAIRING = 7101
        const val NOTIF_ID_RESULT = 7102
        const val KEY_PAIRING_CODE = "key_pairing_code"
        const val ACTION_START = "com.zhongzi.autoclockin.PAIRING_START"
        const val ACTION_STOP = "com.zhongzi.autoclockin.PAIRING_STOP"
        const val ACTION_SUBMIT_CODE = "com.zhongzi.autoclockin.PAIRING_SUBMIT"
        const val EXTRA_PAIRING_PORT = "extra_pairing_port"
        const val EXTRA_PAIRING_CODE = "extra_pairing_code"

        fun start(context: Context) {
            val intent = Intent(context, WirelessPairingService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
