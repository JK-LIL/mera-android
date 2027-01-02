// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

/** Numeric data only. Labels and target are approved at import, never read from the web report. */
internal data class ActivityScore(
    val level: Int,
    val player: Int,
    val opponent: Int,
    val metrics: List<Int>,
) {
    fun valid(target: Int, labels: String): Boolean {
        if (metrics.size != labels.split(',').size || metrics.any { it !in 0..9999999 }) return false
        if (target == 0) return level == 0 && player == 0 && opponent == 0
        return target in 1..999 && level in 1..3 && maxOf(player, opponent) == target &&
            minOf(player, opponent) in 0 until target
    }

    fun summary(labels: String): String = labels.split(',').zip(metrics)
        .filter { it.second != 0 }.joinToString(" · ") { (name, value) -> "$name: $value" }

    fun numbers() = listOf(level, player, opponent) + metrics

    companion object {
        fun parse(n: List<Int>): ActivityScore? {
            if (n.size !in 4..15 || n.any { it !in 0..9999999 } || n[0] !in 0..3) return null
            return ActivityScore(n[0], n[1], n[2], n.drop(3))
        }
    }
}
