package org.onekash.kashpass.ui.browse

import org.onekash.kashpass.vault.otp.OtpSpec

/** How close the shown code is to changing; the ring's colour follows it. */
enum class CodeStage { NORMAL, SOON, URGENT }

/**
 * What the one-time code row shows at one moment: the [code] to copy, the [next] code, the
 * whole [secondsLeft] until [code] changes (1 to the period) and its [stage]: SOON from 10
 * seconds left, URGENT from 5.
 */
class CodeState(val code: String, val next: String, val secondsLeft: Long, val period: Long, val stage: CodeStage) {
    override fun toString() = "CodeState(secondsLeft=$secondsLeft, stage=$stage)"
}

/** Computes the code row's state; time is floored to the second, never rounded. */
object CodeClock {

    const val SOON_SECONDS = 10L
    const val URGENT_SECONDS = 5L

    fun state(spec: OtpSpec, nowMillis: Long): CodeState {
        val seconds = Math.floorDiv(nowMillis, 1000L)
        val left = spec.period - Math.floorMod(seconds, spec.period)
        val stage = when {
            left <= URGENT_SECONDS -> CodeStage.URGENT
            left <= SOON_SECONDS -> CodeStage.SOON
            else -> CodeStage.NORMAL
        }
        return CodeState(spec.code(seconds), spec.code(seconds + spec.period), left, spec.period, stage)
    }

    /** Returns the milliseconds until the next whole second after [nowMillis]. */
    fun untilNextSecond(nowMillis: Long): Long = 1000L - Math.floorMod(nowMillis, 1000L)

    /**
     * Splits [code] into two groups for reading: 5 digits as 2+3, 6 as 3+3, 7 as 3+4, 8 as 4+4;
     * shorter codes stay whole.
     */
    fun grouped(code: String): String = when (code.length) {
        5 -> code.substring(0, 2) + " " + code.substring(2)
        6, 7 -> code.substring(0, 3) + " " + code.substring(3)
        8 -> code.substring(0, 4) + " " + code.substring(4)
        else -> code
    }

    /** Returns [code] grouped as [grouped] does, with each digit shown as a dot. */
    fun masked(code: String): String = grouped(code).map { if (it == ' ') it else '\u2022' }.joinToString("")

    /** Returns [code] as the row shows it: [grouped] when [revealed], else [masked]. */
    fun display(code: String, revealed: Boolean): String = if (revealed) grouped(code) else masked(code)

    /** Returns [code] with a space between digits, so a screen reader reads each digit. */
    fun spoken(code: String): String = code.toList().joinToString(" ")
}
