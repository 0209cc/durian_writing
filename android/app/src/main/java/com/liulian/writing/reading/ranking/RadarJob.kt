package com.liulian.writing

import android.app.job.*
import android.content.*
import java.time.*
import kotlinx.coroutines.*

private const val JOB = 120029

private fun Context.radarPrefs() = getSharedPreferences("radar-schedule", Context.MODE_PRIVATE)

internal fun radarEnabled(context: Context) = context.radarPrefs().getBoolean("enabled", true)

internal fun setRadarEnabled(context: Context, enabled: Boolean) {
    context.radarPrefs().edit().putBoolean("enabled", enabled).apply()
    scheduleRadar(context, reset = true)
}

// 按当地日历安排在正午执行以免夏令时变化后偏离时间
internal fun radarNoon(now: ZonedDateTime, last: String?): ZonedDateTime {
    val today = now.toLocalDate()
    val noon = today.atTime(LocalTime.NOON).atZone(now.zone)
    return if (last == today.toString()) noon.plusDays(1) else noon
}

internal fun scheduleRadar(context: Context, reset: Boolean = false, finished: Int? = null) {
    val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
    if (reset || !radarEnabled(context)) {
        scheduler.cancel(JOB)
        scheduler.cancel(JOB + 1)
        if (!radarEnabled(context)) return
    }
    if (finished == null && (scheduler.getPendingJob(JOB) != null || scheduler.getPendingJob(JOB + 1) != null)) return
    val now = ZonedDateTime.now()
    val next = radarNoon(now, context.radarPrefs().getString("last", null))
    // 用另一个任务位置安排明天的更新以免中断今天的任务
    val id = if (finished == JOB) JOB + 1 else JOB
    scheduler.schedule(
        JobInfo.Builder(id, ComponentName(context, RadarJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setMinimumLatency(Duration.between(now, next).toMillis().coerceAtLeast(0))
            .build()
    )
}

class RadarClockChanged : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = scheduleRadar(context, reset = true)
}

class RadarJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!radarEnabled(this)) return false
        running =
            CoroutineScope(Dispatchers.Main).launch {
                val now = ZonedDateTime.now()
                val prefs = radarPrefs()
                if (!now.isBefore(radarNoon(now, prefs.getString("last", null)))) {
                    try {
                        withContext(Dispatchers.IO) { refreshRadar(applicationContext) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        /* 保留上次可用的榜单以便稍后手动刷新 */
                    }
                    ensureActive()
                    prefs.edit().putString("last", now.toLocalDate().toString()).apply()
                }
                scheduleRadar(applicationContext, finished = params.jobId)
                jobFinished(params, false)
            }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return radarEnabled(this)
    }

    override fun onDestroy() {
        running?.cancel()
        super.onDestroy()
    }
}
