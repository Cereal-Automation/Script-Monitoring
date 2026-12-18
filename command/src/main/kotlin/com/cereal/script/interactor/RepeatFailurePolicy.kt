package com.cereal.script.interactor

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * How a repeating command (a monitor) carries on when a run fails: it waits [backoff] before the next run instead of
 * stopping the task, and tells the user once it has failed for [stalledAfter].
 *
 * @param firstWait The wait after the first failed run; it doubles with every failure after that.
 * @param maxWait The longest wait between two failed runs.
 * @param stalledAfter How long runs must keep failing before the user is told.
 */
data class RepeatFailurePolicy(
    val firstWait: Duration = 1.minutes,
    val maxWait: Duration = 15.minutes,
    val stalledAfter: Duration = 30.minutes,
) {
    /** The wait before the next run after [failures] failed runs in a row (at least 1). */
    fun backoff(failures: Int): Duration {
        val doublings = (failures - 1).coerceIn(0, MAX_DOUBLINGS)
        val wait = firstWait * (1L shl doublings).toDouble()
        return if (wait > maxWait) maxWait else wait
    }

    private companion object {
        // 2^20 times the first wait is far beyond any sensible maximum; capping the shift keeps it from overflowing.
        const val MAX_DOUBLINGS = 20
    }
}
