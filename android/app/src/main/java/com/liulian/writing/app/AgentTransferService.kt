package com.liulian.writing

import android.app.*
import android.content.Intent
import android.os.IBinder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

internal val LocalNotebook = staticCompositionLocalOf<Notebook?> { null }

// 所有窗口与传输服务共享一份书库、保存队列和运行中的任务，不持有 Activity。
class WritingApplication : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    internal val notebook by lazy {
        ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory(this))[Notebook::class.java]
    }
}

/** 仅在用户主动发起的模型传输期间保活；进程被终止后绝不自动重放写入。 */
class AgentTransferService : Service() {
    private val vm get() = (application as WritingApplication).notebook
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val channel = "writing-transfer"
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel, "智能体任务", NotificationManager.IMPORTANCE_LOW))
        val open = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            action = SHOW_CHAT
        }
        val notification = Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("榴莲写作 · 智能体运行中")
            .setContentText("点按查看进度、确认修改或停止生成")
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .build()
        try {
            startForeground(4901, notification)
        } catch (_: RuntimeException) {
            vm.notify("系统限制后台运行，请保持应用在前台")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!vm.busy) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        vm.stop()
        stopSelf()
    }

    companion object {
        const val SHOW_CHAT = "com.liulian.writing.SHOW_CHAT"
    }
}
