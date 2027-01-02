// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.interactions

/** Closed numeric vocabulary. No plugin-authored text or wallet amounts enter chat. */
internal data class RallyResult(
    val level: Int, val player: Int, val mera: Int, val best: Int,
    val returns: Int, val smashes: Int, val corners: Int,
    val point: Int, val stroke: Int, val side: Int, val smash: Int, val wonPoint: Int,
) {
    fun valid(): Boolean {
        if (level !in 1..3 || maxOf(player, mera) != 7 || minOf(player, mera) !in 0..6) return false
        val count = player + mera
        // Every point starts with a serve. Mera scores on an even stroke, the player on an odd one.
        if (best !in 1..1000000 || returns !in 0..(count * ((best - 1) / 2)) ||
            best > 2 * returns + 2 || smashes !in 0..returns || corners !in 0..returns) return false
        if (mera > 0 && best < 2 || player == 0 && best % 2 != 0 || mera == 0 && best % 2 != 1) return false
        if (smashes + corners == 0) return point == 0 && stroke == 0 && side == 0 && smash == 0 && wonPoint == 0
        if (point !in 1..count || stroke !in 3..best || stroke % 2 == 0 || side !in -1..1 ||
            smash !in 0..1 || wonPoint !in 0..1 || (smash == 1) != (smashes > 0)) return false
        if ((side != 0 && corners == 0) || (side == 0 && smash == 0)) return false
        if (point == count && (wonPoint == 1) != (player == 7)) return false
        return if (wonPoint == 1) player > 0 else mera > 0 && stroke < best
    }

    fun numbers() = listOf(level, player, mera, best, returns, smashes, corners, point, stroke, side, smash, wonPoint)

    companion object {
        val keys = listOf("level", "player", "mera", "best", "returns", "smashes", "corners",
            "point", "stroke", "side", "smash", "wonPoint")
        fun parse(n: List<Int>): RallyResult? {
            if (n.size != keys.size) return null
            return RallyResult(n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8], n[9], n[10], n[11])
                .takeIf { it.valid() }
        }
    }
}
