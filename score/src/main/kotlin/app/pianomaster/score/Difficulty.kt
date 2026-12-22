package app.pianomaster.score

import kotlin.math.ln

/** 粗略估计难度，1（入门）到 10（高级）。只用来排序和筛选。 */
object Difficulty {
    fun of(score: Score, timeline: Timeline): Int {
        if (timeline.steps.isEmpty()) return 1
        val seconds = (timeline.durationMs / 1000).coerceAtLeast(1.0)
        val notes = timeline.notes.filter { !it.grace }
        val density = notes.size / seconds
        val bothHands = timeline.steps.count { s -> s.notes.map { it.hand }.distinct().size == 2 }.toDouble() / timeline.steps.size
        val chord = notes.size.toDouble() / timeline.steps.size
        val span = timeline.steps.map { s ->
            Hand.entries.maxOf { h -> s.notes.filter { it.hand == h }.let { n -> if (n.isEmpty()) 0 else n.last().midi - n.first().midi } }
        }.sorted().let { it[(it.size * 0.9).toInt().coerceAtMost(it.size - 1)] }
        val black = notes.count { it.midi % 12 in setOf(1, 3, 6, 8, 10) }.toDouble() / notes.size
        val leaps = Hand.entries.maxOf { h ->
            val tops = notes.filter { it.hand == h }.map { it.midi }
            if (tops.size < 2) 0.0 else tops.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average()
        }
        val raw = 1.9 * ln(1 + density) + 1.6 * bothHands + 0.8 * (chord - 1) + span / 8.0 + 2.0 * black + leaps / 5.0 - 0.8
        return raw.toInt().coerceIn(1, 10)
    }
}
