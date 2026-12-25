package com.music.bitchord.ui.performance

import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MIN_PERFORMANCE_REFRESH_RATE = 50
private const val MAX_REASONABLE_REFRESH_RATE = 240

/** Refresh rates the current display can actually select, normalized for UI labels. */
fun Display?.supportedPerformanceRefreshRates(): List<Int> {
    val fallback = this?.refreshRate?.roundToInt()?.coerceAtLeast(MIN_PERFORMANCE_REFRESH_RATE) ?: 60
    return this?.supportedModes
        ?.asSequence()
        ?.map { it.refreshRate.roundToInt() }
        ?.filter { it in MIN_PERFORMANCE_REFRESH_RATE..MAX_REASONABLE_REFRESH_RATE }
        ?.distinct()
        ?.sorted()
        ?.toList()
        ?.ifEmpty { listOf(fallback) }
        ?: listOf(fallback)
}

/** Maps a saved preference to a real mode, including preferences restored on another device. */
fun Display?.resolvePerformanceRefreshRate(preferred: Int): Int =
    supportedPerformanceRefreshRates().minBy { abs(it - preferred) }

/**
 * Picks a display mode matching the current physical resolution whose refresh
 * rate is closest to [preferred], or `0` (system default) if unavailable.
 * Samsung One UI frequently ignores [android.view.WindowManager.LayoutParams.preferredRefreshRate]
 * alone without a matching [android.view.WindowManager.LayoutParams.preferredDisplayModeId].
 */
fun Display?.resolvePerformanceDisplayModeId(preferred: Int): Int {
    val current = this?.mode ?: return 0
    return this.supportedModes
        ?.asSequence()
        ?.filter {
            it.physicalWidth == current.physicalWidth &&
                it.physicalHeight == current.physicalHeight &&
                it.refreshRate.roundToInt() in MIN_PERFORMANCE_REFRESH_RATE..MAX_REASONABLE_REFRESH_RATE
        }
        ?.minByOrNull { abs(it.refreshRate - preferred.toFloat()) }
        ?.modeId
        ?: 0
}
