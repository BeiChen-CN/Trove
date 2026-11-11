package com.app.market.install

import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.app.market.data.install.platform.InstallTaskProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class InstallForegroundService : Service(), KoinComponent {
    private val processor: InstallTaskProcessor by inject()
    private val notifications: InstallNotificationCoordinator by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private class TaskRun(var pending: Boolean = false)

    private val jobs = mutableMapOf<String, TaskRun>()
    private val jobLock = Any()
    private var latestStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 先进入前台再校验，避免 startForegroundService 后不调 startForeground 触发 ANR 崩溃
        startForeground(NOTIFICATION_ID, notifications.foregroundNotification())
        notifications.onForegroundChanged(true)
        val taskId = intent?.getStringExtra(EXTRA_TASK_ID) ?: run {
            stopForegroundAndNotify()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val run = TaskRun()
        val candidate = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (true) {
                    // 数据源以处理子任务的 Job 去重；必须等它彻底结束后才能重试。
                    coroutineScope {
                        launch {
                            try {
                                processor.process(taskId)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Throwable) {
                                runCatching { processor.onUnhandledFailure(taskId, error) }
                            }
                        }.join()
                    }
                    val repeat = synchronized(jobLock) {
                        if (run.pending) {
                            run.pending = false
                            true
                        } else {
                            jobs.remove(taskId, run)
                            false
                        }
                    }
                    if (!repeat) break
                }
            } finally {
                val stopId = synchronized(jobLock) {
                    jobs.remove(taskId, run)
                    latestStartId.takeIf { jobs.isEmpty() }
                }
                if (stopId != null && stopSelfResult(stopId)) {
                    stopForegroundAndNotify()
                }
            }
        }
        val shouldStart = synchronized(jobLock) {
            val existing = jobs[taskId]
            latestStartId = startId
            if (existing == null) {
                jobs[taskId] = run
                true
            } else {
                existing.pending = true
                false
            }
        }
        if (shouldStart) {
            candidate.start()
        } else {
            candidate.cancel()
        }
        return START_NOT_STICKY
    }

    private fun stopForegroundAndNotify() {
        // 让协调器接手后台兜底（终态 / 等待确认通知），并撤下前台进度条
        notifications.onForegroundChanged(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        notifications.onForegroundChanged(false)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_PROCESS = "com.app.market.action.PROCESS_INSTALL_TASK"
        const val EXTRA_TASK_ID = "install_task_id"
        private val NOTIFICATION_ID = InstallNotifications.ONGOING_ID
    }
}
