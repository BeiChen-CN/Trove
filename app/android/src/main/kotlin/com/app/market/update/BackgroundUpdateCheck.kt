package com.app.market.update

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.app.market.MainActivity
import com.app.market.R
import com.app.market.domain.exception.InstalledPackagesUnavailableException
import com.app.market.domain.model.market.MarketAppInfo
import com.app.market.domain.model.update.AggregateUpdates
import com.app.market.domain.model.update.aggregateUpdatesFlow
import com.app.market.domain.repository.AppLanguageRepository
import com.app.market.domain.repository.FeaturePreferencesRepository
import com.app.market.domain.repository.MarketSourceRepository
import com.app.market.domain.repository.UpdatePreferencesRepository
import com.app.market.domain.repository.updateSelectionPolicy
import com.app.market.platform.AppStrings
import com.app.market.platform.BackgroundUpdatePolicy
import com.app.market.platform.BackgroundUpdateSettings
import com.app.market.resources.Res
import com.app.market.resources.background_updates
import com.app.market.resources.background_updates_notification
import com.app.market.resources.nav_updates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

internal const val OpenUpdatesAction = "com.app.market.action.OPEN_UPDATES"
private const val JobId = 801
private const val NotificationId = 802
private const val ChannelId = "available_app_updates"

internal class AndroidBackgroundUpdateSettings(private val context: Context) : BackgroundUpdateSettings {
    private val prefs = context.getSharedPreferences("background_updates", Context.MODE_PRIVATE)
    private val scheduler = context.getSystemService(JobScheduler::class.java)
    private val mutablePolicy = MutableStateFlow(BackgroundUpdatePolicy(
        enabled = prefs.getBoolean("enabled", false),
        unmeteredOnly = prefs.getBoolean("unmetered_only", true),
    ))
    override val policy = mutablePolicy.asStateFlow()

    override fun save(policy: BackgroundUpdatePolicy): Boolean {
        if (policy == mutablePolicy.value) return true
        if (policy.enabled) {
            val job = JobInfo.Builder(JobId, ComponentName(context, BackgroundUpdateCheck::class.java))
                .setPeriodic(TimeUnit.HOURS.toMillis(24))
                .setRequiredNetworkType(if (policy.unmeteredOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            if (runCatching { scheduler.schedule(job) }.getOrNull() != JobScheduler.RESULT_SUCCESS) return false
        } else {
            scheduler.cancel(JobId)
            NotificationManagerCompat.from(context).cancel(NotificationId)
            prefs.edit().remove("notified_versions").apply()
        }
        prefs.edit().putBoolean("enabled", policy.enabled).putBoolean("unmetered_only", policy.unmeteredOnly).apply()
        mutablePolicy.value = policy
        return true
    }

    fun notifiedVersions(): Set<String> = prefs.getStringSet("notified_versions", emptySet()).orEmpty()

    fun setNotifiedVersions(versions: Set<String>) {
        prefs.edit().putStringSet("notified_versions", versions).apply()
    }
}

class BackgroundUpdateCheck : JobService(), KoinComponent {
    private val settings: AndroidBackgroundUpdateSettings by inject()
    private val features: FeaturePreferencesRepository by inject()
    private val updates: UpdatePreferencesRepository by inject()
    private val sources: MarketSourceRepository by inject()
    private val languages: AppLanguageRepository by inject()
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val manager = NotificationManagerCompat.from(this)
        if (!settings.policy.value.enabled || !manager.areNotificationsEnabled()) return false
        running = CoroutineScope(Dispatchers.Main).launch {
            val retry = try {
                checkForUpdates(manager)
            } catch (e: CancellationException) {
                throw e
            } catch (_: InstalledPackagesUnavailableException) {
                false
            } catch (e: Exception) {
                android.util.Log.w("BackgroundUpdates", "Background update check failed", e)
                true
            }
            running = null
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return settings.policy.value.enabled
    }

    override fun onDestroy() {
        running?.cancel()
        super.onDestroy()
    }

    private suspend fun checkForUpdates(manager: NotificationManagerCompat): Boolean {
        features.initialized.first { it }
        updates.initialized.first { it }
        val preferences = features.settings.value
        val result = if (preferences.aggregateUpdates) {
            sources.aggregateUpdatesFlow(
                preferences.aggregateSourceOrder,
                preferences.updateSelectionPolicy,
                timeoutMillis = preferences.aggregateSourceTimeoutSeconds.toLong() * 1_000,
            ).lastOrNull() ?: return false
        } else {
            AggregateUpdates(sources.checkUpdatesFlow(updates.updateSource.value).lastOrNull() ?: return false)
        }
        if (!settings.policy.value.enabled || !manager.areNotificationsEnabled()) return false
        val visible = result.updates.filter { (updates.showSystemUpdates.value || !it.isSystemApp) && !updates.isIgnored(it) }
        if (visible.isEmpty() && result.failedSources.isEmpty()) {
            manager.cancel(NotificationId)
            settings.setNotifiedVersions(emptySet())
        } else if (visible.isNotEmpty()) {
            notifyUpdates(manager, visible, result.failedSources.isEmpty())
        }
        return result.total > 0 && result.failedSources.size == result.total
    }

    @SuppressLint("MissingPermission")
    private suspend fun notifyUpdates(manager: NotificationManagerCompat, visible: List<MarketAppInfo>, complete: Boolean) {
        val current = visible.mapTo(mutableSetOf()) { "${it.packageName}:${it.versionCode}" }
        val notified = settings.notifiedVersions()
        if (current.any { it !in notified }) {
            val strings = AppStrings(languages)
            val channel = strings.getString(Res.string.background_updates)
            val title = strings.getString(Res.string.nav_updates)
            val message = strings.getString(Res.string.background_updates_notification, visible.size)
            // 文字资源读取可能挂起，发通知前再次确认开关和权限。
            if (!settings.policy.value.enabled || !manager.areNotificationsEnabled()) return
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(ChannelId, channel, NotificationManager.IMPORTANCE_DEFAULT),
            )
            val click = PendingIntent.getActivity(
                this, NotificationId,
                Intent(this, MainActivity::class.java).setAction(OpenUpdatesAction)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            manager.notify(NotificationId, NotificationCompat.Builder(this, ChannelId)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(message)
                .setContentIntent(click)
                .setAutoCancel(true)
                .build())
        }
        settings.setNotifiedVersions(if (complete) current else notified + current)
    }
}
