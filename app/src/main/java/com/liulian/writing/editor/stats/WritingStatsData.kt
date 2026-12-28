package com.liulian.writing

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import kotlinx.coroutines.delay
import org.json.JSONObject

internal const val WRITING_IDLE_MS = 60_000L

/** 明细可能不全所以不能用它重新计算每天的净增字数 */
internal data class WritingDay(
    val activeMs: Long = 0,
    val idleMs: Long = 0,
    val breaks: Int = 0,
    val timedWords: Long = 0,
    val hours: Map<Int, Long> = emptyMap(),
    val books: Map<String, Long> = emptyMap(),
    val devices: Map<String, Long> = emptyMap(),
) {
    val timed
        get() = activeMs + idleMs > 0

    val speed: Long?
        get() = if (activeMs < 1000) null else (timedWords * 3_600_000.0 / activeMs).toLong()

    fun encode(): String =
        JSONObject()
            .put("active", activeMs)
            .put("idle", idleMs)
            .put("breaks", breaks)
            .put("timed", timedWords)
            .put("hours", JSONObject(hours.mapKeys { it.key.toString() }))
            .put("books", JSONObject(books))
            .put("devices", JSONObject(devices))
            .toString()

    companion object {
        fun decode(text: String): WritingDay {
            val o = JSONObject(text)
            fun counts(key: String): Map<String, Long> =
                o.getJSONObject(key).let { data ->
                    data.keys().asSequence().associateWith { data.getLong(it) }
                }
            return WritingDay(
                o.getLong("active"),
                o.getLong("idle"),
                o.getInt("breaks"),
                o.getLong("timed"),
                counts("hours").mapKeys { it.key.toInt() }.filterKeys { it in 0..23 },
                counts("books"),
                counts("devices"),
            )
        }
    }
}

/** 本章的临时估算不能重复计入当天总数 */
internal data class WritingBurst(val start: Long, val last: Long, val words: Long) {
    fun active(now: Long) = now - last in 0 until WRITING_IDLE_MS

    fun seconds(now: Long) = ((now - start) / 1000).coerceAtLeast(1)

    fun rate(now: Long) = words.coerceAtLeast(0) * 3600 / seconds(now)
}

/** 只有在前台改动正文才开始计时并且只在主线程更新统计 */
internal class WritingLog {
    val days = androidx.compose.runtime.mutableStateMapOf<LocalDate, WritingDay>()
    private val goals = TreeMap<LocalDate, Int>()
    private val dirty = mutableSetOf<LocalDate>()
    var burst by mutableStateOf<WritingBurst?>(null)
        private set

    private var foreground = false
    private var lastTick: Long? = null
    private var lastEdit = 0L
    private var idle = false

    fun goal(day: LocalDate): Int? = goals.floorEntry(day)?.value?.takeIf { it > 0 }

    fun plan(day: LocalDate, words: Int) {
        goals[day] = words
        dirty += day
    }

    fun resume() {
        foreground = true
    }

    fun pause(wall: Long, elapsed: Long, zone: ZoneId = ZoneId.systemDefault()) {
        tick(wall, elapsed, zone)
        foreground = false
        burst = null
        lastTick = null
        idle = false
    }

    private fun update(date: LocalDate, day: WritingDay) {
        days[date] = day
        dirty += date
    }

    fun change(
        bookId: String,
        delta: Long,
        device: String,
        wall: Long,
        elapsed: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ) {
        val time = Instant.ofEpochMilli(wall).atZone(zone)
        val date = time.toLocalDate()
        if (foreground) {
            tick(wall, elapsed, zone)
            lastTick = elapsed
            lastEdit = elapsed
            val running = burst?.takeIf { it.active(elapsed) }
            burst = WritingBurst(running?.start ?: elapsed, elapsed, (running?.words ?: 0L) + delta)
            idle = false
        }
        val day = days[date] ?: WritingDay()
        update(
            date,
            day.copy(
                timedWords = day.timedWords + if (foreground) delta else 0L,
                hours = day.hours + (time.hour to (day.hours.getOrDefault(time.hour, 0L) + delta)),
                books = day.books + (bookId to (day.books.getOrDefault(bookId, 0L) + delta)),
                devices = day.devices + (device to (day.devices.getOrDefault(device, 0L) + delta)),
            ),
        )
    }

    // 计时用不受调钟影响的时钟而判断跨天才看当地时间
    fun tick(wall: Long, elapsed: Long, zone: ZoneId = ZoneId.systemDefault()) {
        var start = lastTick ?: return
        lastTick = elapsed
        while (start < elapsed) {
            val instant = wall - (elapsed - start)
            val date = Instant.ofEpochMilli(instant).atZone(zone).toLocalDate()
            val midnight = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val end = minOf(elapsed, start + (midnight - instant))
            val active = (lastEdit + WRITING_IDLE_MS - start).coerceIn(0L, end - start)
            val rest = end - start - active
            val day = days[date] ?: WritingDay()
            update(
                date,
                day.copy(
                    activeMs = day.activeMs + active,
                    idleMs = day.idleMs + rest,
                    breaks = day.breaks + if (rest > 0 && !idle) 1 else 0,
                ),
            )
            if (rest > 0) idle = true
            start = end
        }
    }

    // 按天保存的只有汇总数字而不包含书稿原文
    fun restore(context: Context) {
        context.getSharedPreferences(STORE, 0).all.forEach { (key, value) ->
            runCatching {
                when {
                    key.startsWith("day:") ->
                        days[LocalDate.parse(key.substringAfter(':'))] = WritingDay.decode(value as String)
                    key.startsWith("goal:") -> goals[LocalDate.parse(key.substringAfter(':'))] = value as Int
                    else -> Unit
                }
            }
        }
    }

    fun flush(context: Context) {
        if (dirty.isEmpty()) return
        val edit = context.getSharedPreferences(STORE, 0).edit()
        dirty.forEach { date ->
            days[date]?.let { edit.putString("day:$date", it.encode()) }
            goals[date]?.let { edit.putInt("goal:$date", it) }
        }
        edit.apply()
        dirty.clear()
    }

    companion object {
        private const val STORE = "writing-stats-v1"
    }
}

internal fun Notebook.recordWriting(before: Library, after: Library, wall: Long) {
    if (before.book.id != after.book.id) return
    val chapter = after.book.chapter
    val sameChapter = before.book.chapter.id == chapter.id
    if (before.daily === after.daily && (!sameChapter || before.book.chapter.body == chapter.body)) return
    val key = Instant.ofEpochMilli(wall).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    val delta = after.daily.getOrDefault(key, 0L) - before.daily.getOrDefault(key, 0L)
    writingLog.change(
        after.book.id,
        delta,
        Build.MODEL.orEmpty().ifBlank { "Android" },
        wall,
        SystemClock.elapsedRealtime(),
    )
}

@Composable
internal fun WritingClock(vm: Notebook) {
    if (!LocalWindowInfo.current.isWindowFocused || vm.book.chapter.finalized) return
    val context = vm.getApplication<android.app.Application>()
    val log = vm.writingLog
    LifecycleResumeEffect(log, vm.book.id, vm.book.chapter.id) {
        log.resume()
        onPauseOrDispose {
            log.pause(System.currentTimeMillis(), SystemClock.elapsedRealtime())
            log.flush(context)
        }
    }
    LaunchedEffect(log) {
        while (true) {
            delay(15_000)
            log.tick(System.currentTimeMillis(), SystemClock.elapsedRealtime())
            log.flush(context)
        }
    }
}
