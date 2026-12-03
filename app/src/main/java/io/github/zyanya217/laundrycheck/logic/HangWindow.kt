package io.github.zyanya217.laundrycheck.logic

import io.github.zyanya217.laundrycheck.model.HourlyRow
import kotlin.math.max

/** Which day the clothes come in, relative to now. */
enum class CollectDay { TODAY, TOMORROW, DAY_AFTER_TOMORROW }

data class HangWindow(
    val rows: List<HourlyRow>,
    val startIdx: Int,
    val endIdx: Int,
    val collectDay: CollectDay,
    /** Day number the window was scheduled to start on; differs from [startIdx]'s day once hours have passed. */
    val startDay: Int,
    /** [startDay] relative to today: -1 is a window that began yesterday and is still running. */
    val dayOffset: Int,
    /** True when the chosen start hour had already passed and the window begins at the next full hour. */
    val startMoved: Boolean,
) {
    val expectedHours: Int get() = endIdx - startIdx + 1

    fun hourlySlots(): List<HourlyRow?> {
        val byIdx = rows.associateBy { it.idx }
        return (startIdx..endIdx).map { byIdx[it] }
    }
}

/** Combines two forecasts by hour, ordered by hour. Where both have an hour, [primary] wins. */
fun mergeRows(primary: List<HourlyRow>, fallback: List<HourlyRow>): List<HourlyRow> {
    val byIdx = HashMap<Int, HourlyRow>()
    fallback.forEach { byIdx[it.idx] = it }
    primary.forEach { byIdx[it.idx] = it }
    return byIdx.values.sortedBy { it.idx }
}

/**
 * Hours from the start of hanging up to (and including) the collect hour. A collect hour at or before
 * the start hour means the next day. The first window is the earliest one that has not finished yet,
 * which may be one that began yesterday. [daysAhead] moves it forward by whole days.
 */
fun buildWindow(
    rows: List<HourlyRow>,
    nowIdx: Int,
    startHour: Int,
    collectHour: Int,
    daysAhead: Int = 0,
): HangWindow {
    val today = Math.floorDiv(nowIdx, 24)
    val length = Math.floorMod(collectHour - startHour, 24).let { if (it == 0) 24 else it }
    var first = (today - 1) * 24 + startHour
    while (first + length <= nowIdx) first += 24

    val wanted = first + daysAhead * 24
    val startIdx = max(wanted, nowIdx + 1)
    val endIdx = wanted + length
    val startDay = Math.floorDiv(wanted, 24)

    val byIdx = rows.associateBy { it.idx }
    val inWindow = (startIdx..endIdx).mapNotNull { byIdx[it] }

    val dayDiff = Math.floorDiv(endIdx, 24) - today
    return HangWindow(
        rows = inWindow,
        startIdx = startIdx,
        endIdx = endIdx,
        collectDay = when {
            dayDiff <= 0 -> CollectDay.TODAY
            dayDiff == 1 -> CollectDay.TOMORROW
            else -> CollectDay.DAY_AFTER_TOMORROW
        },
        startDay = startDay,
        dayOffset = startDay - today,
        startMoved = startIdx > wanted,
    )
}
