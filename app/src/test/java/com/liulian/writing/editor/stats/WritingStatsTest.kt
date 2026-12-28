package com.liulian.writing

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WritingStatsTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2024, 2, 29)
    private val start = day.atTime(13, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun oldDailyNetCountsRemainSignedAndDoNotInventDetail() {
        val log = WritingLog()
        val report =
            WritingReport(
                mapOf(
                    "2024-02-25" to -4L,
                    "2024-02-26" to 0L,
                    "2024-02-27" to 1L,
                    "2024-02-28" to 20L,
                    "2024-02-29" to 8L,
                    "2024-03-01" to 900L,
                    "invalid" to 5L,
                ),
                log,
                day,
            )
        assertEquals(25L, report.words.values.sum())
        assertEquals(3, report.streak(day))
        assertEquals(0, report.streak(day.minusDays(3)))
        assertEquals(3, report.longest)
        assertEquals(29, report.period(day, true).size)
        assertEquals(LocalDate.of(2024, 2, 26), report.period(day, false).first())
        assertEquals(LocalDate.of(2024, 3, 3), report.period(day, false).last())
        assertTrue(report.recorded.isEmpty())
        assertNull(log.goal(day))
    }

    @Test
    fun countsOnlyAfterBodyEditInForegroundAndDoesNotBridgePause() {
        val log = WritingLog()
        log.change("book", 30, "phone", start, 0, zone)
        log.resume()
        log.tick(start + 300_000, 300_000, zone)
        assertEquals(0L, log.days.getValue(day).activeMs)
        log.change("book", 10, "phone", start + 300_000, 300_000, zone)
        log.pause(start + 310_000, 310_000, zone)
        log.tick(start + 400_000, 400_000, zone)
        log.resume()
        log.pause(start + 600_000, 600_000, zone)
        val result = log.days.getValue(day)
        assertEquals(10_000L, result.activeMs)
        assertEquals(0L, result.idleMs)
        assertEquals(3600L, result.speed)
        assertEquals(40L, result.hours[13])
    }

    @Test
    fun idleIsOneEpisodeAcrossTicksUntilTheNextEdit() {
        val log = WritingLog()
        log.resume()
        log.change("a", 42, "phone", start, 0, zone)
        log.tick(start + 61_000, 61_000, zone)
        log.tick(start + 75_000, 75_000, zone)
        log.change("b", -7, "phone", start + 90_000, 90_000, zone)
        log.pause(start + 160_000, 160_000, zone)
        val result = log.days.getValue(day)
        assertEquals(120_000L, result.activeMs)
        assertEquals(40_000L, result.idleMs)
        assertEquals(2, result.breaks)
        assertEquals(mapOf("a" to 42L, "b" to -7L), result.books)
        assertEquals(mapOf(13 to 35L), result.hours)
        assertEquals(mapOf("phone" to 35L), result.devices)
        assertEquals(result, WritingDay.decode(result.encode()))
    }

    @Test
    fun localMidnightSplitsActiveAndIdleTimeWithoutCreatingWordEvents() {
        val midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val log = WritingLog()
        log.resume()
        log.change("book", 8, "phone", midnight - 20_000, 0, zone)
        log.pause(midnight + 50_000, 70_000, zone)
        assertEquals(20_000L, log.days.getValue(day).activeMs)
        assertEquals(mapOf(23 to 8L), log.days.getValue(day).hours)
        val next = log.days.getValue(day.plusDays(1))
        assertEquals(40_000L, next.activeMs)
        assertEquals(10_000L, next.idleMs)
        assertEquals(1, next.breaks)
        assertTrue(next.hours.isEmpty())
    }

    @Test
    fun missingDaysExcludeUnknownHistoryTodayAndFuture() {
        val report = WritingReport(mapOf("2024-02-25" to 8L, "2024-02-26" to -3L), WritingLog(), day)
        assertFalse(report.missed(day.minusDays(5)))
        assertFalse(report.missed(day.minusDays(4)))
        assertTrue(report.missed(day.minusDays(3)))
        assertTrue(report.missed(day.minusDays(1)))
        assertFalse(report.missed(day))
        assertFalse(report.missed(day.plusDays(1)))
        assertFalse(WritingReport(emptyMap(), WritingLog(), day).missed(day.minusDays(1)))
    }

    @Test
    fun reorderingKeepsEveryMetricAndItsVisibility() {
        val options = WritingOptions(hidden = setOf(WritingMetric.Words), byDevice = false)
        val sorted = options.move(0, 8)
        assertEquals(WritingMetric.Words, sorted.order.last())
        assertEquals(WritingMetric.entries.toSet(), sorted.order.toSet())
        assertEquals(options.hidden, sorted.hidden)
        assertEquals(options, sorted.move(8, 0))
        assertEquals(options, options.move(-1, 3))
    }

    @Test
    fun plansAreEffectiveDatedAndCanBeCancelled() {
        val log = WritingLog()
        log.plan(day, 1000)
        log.plan(day.plusDays(2), 1500)
        log.plan(day.plusDays(4), 0)
        assertNull(log.goal(day.minusDays(1)))
        assertEquals(1000, log.goal(day.plusDays(1)))
        assertEquals(1500, log.goal(day.plusDays(2)))
        assertNull(log.goal(day.plusDays(5)))
    }
}
