package com.firestick.home

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Conquest: a world-domination strategy game on a freshly generated map of islands. 2–6 players
 * (pass the controller; any can be the computer). Each turn: place reinforcements, attack neighbours
 * with dice battles, then move troops. Hold a whole island for bonus troops. Take every territory to win.
 *
 * Controls: D-pad jumps between territories. A = place / select / attack / move.
 * B = cancel selection, or finish the current phase. Start = pause.
 */
class ConquestActivity : GameActivity() { override fun createGame() = ConquestView(this) }

class ConquestView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        const val W = 16f; const val H = 9f
        const val GW = 96; const val GH = 54                    // map grid
        const val TERRITORIES_PER_ISLAND = 6
        val ISLAND_NAMES = listOf("Northreach", "Emberfall", "Mistvale", "Stonehold", "Sunspire", "Driftmoor")
    }
    override val gameName = "Conquest"
    override val seatRange = 2..6
    override val allowComputers = true

    private class Territory(val id: Int, val island: Int, var cx: Float, var cy: Float) {
        val neighbours = mutableSetOf<Int>(); var owner = 0; var armies = 1
    }
    private class Island(val name: String, val bonus: Int, val members: List<Int>)

    private enum class Phase { PLACE, ATTACK, MOVE }
    private var grid = IntArray(GW * GH) { -1 }                 // territory id per cell, -1 = sea
    private var terr = listOf<Territory>()
    private var islands = listOf<Island>()
    private val seaLinks = mutableListOf<Pair<Int, Int>>()
    private var turn = 0; private var phase = Phase.PLACE; private var toPlace = 0
    private var cursor = 0; private var selected = -1
    private var moved = false                                   // one troop move per turn
    private var banner = ""; private var bannerT = 0f
    private var log = ""
    private var cpuT = 0f
    private var mapBmp: Bitmap? = null; private var mapDirty = true
    private val alive = BooleanArray(6)
    private var winner = -1

    override fun menuLines() = listOf("Conquer every territory  •  hold a whole island for bonus troops",
        "D-pad picks territories  •  A acts  •  B cancels or ends the phase  •  pass the controller")

    // ---------- map generation ----------
    override fun startGame() {
        generateMap()
        val order = terr.indices.shuffled()
        order.forEachIndexed { k, id -> terr[id].owner = k % seats; terr[id].armies = 1 }
        // starting troops, scattered over each player's land
        val start = max(12, 30 - seats * 3)
        for (p in 0 until seats) {
            val mine = terr.filter { it.owner == p }
            repeat(start - mine.size) { mine.random().armies++ }
        }
        for (p in 0 until 6) alive[p] = p < seats
        winner = -1; turn = 0; beginTurn()
    }

    private fun generateMap() {
        val nIslands = when { seats <= 2 -> 4; seats <= 4 -> 5; else -> 6 }
        val centres = mutableListOf<Pair<Float, Float>>()
        while (centres.size < nIslands) {   // island centres spread out over the map
            val c = (10f + Random.nextFloat() * (GW - 20)) to (8f + Random.nextFloat() * (GH - 16))
            if (centres.all { hypot(it.first - c.first, it.second - c.second) > 24f }) centres.add(c)
            else if (Random.nextFloat() < 0.02f) centres.add(c)   // don't loop forever on a crowded map
        }
        val seeds = mutableListOf<Triple<Float, Float, Int>>()   // x, y, island
        centres.forEachIndexed { i, (x, y) ->
            repeat(TERRITORIES_PER_ISLAND) {
                val a = Random.nextFloat() * 6.283f; val r = 2f + Random.nextFloat() * 10f
                seeds.add(Triple(x + kotlin.math.cos(a) * r * 1.3f, y + kotlin.math.sin(a) * r, i))
            }
        }
        // each cell belongs to its nearest seed, if it's close enough to that seed's island to be land
        grid = IntArray(GW * GH) { -1 }
        val wobble = FloatArray(GW * GH) { Random.nextFloat() * 1.5f }
        for (y in 0 until GH) for (x in 0 until GW) {
            var best = -1; var bd = Float.MAX_VALUE
            seeds.forEachIndexed { i, (sx, sy, _) -> val d = hypot(sx - x, (sy - y) * 1.2f); if (d < bd) { bd = d; best = i } }
            val isl = seeds[best].third
            val dc = hypot(centres[isl].first - x, (centres[isl].second - y) * 1.3f)
            if (bd < 6.5f + wobble[y * GW + x] && dc < 16f + wobble[y * GW + x] * 2) grid[y * GW + x] = best
        }
        // drop seeds that got no land, renumber
        val used = grid.filter { it >= 0 }.toSet().sorted()
        val remap = used.withIndex().associate { (i, old) -> old to i }
        for (i in grid.indices) if (grid[i] >= 0) grid[i] = remap.getValue(grid[i])
        terr = used.mapIndexed { i, old -> Territory(i, seeds[old].third, 0f, 0f) }
        // centres (average cell), neighbours (touching cells)
        val sx = FloatArray(terr.size); val sy = FloatArray(terr.size); val n = IntArray(terr.size)
        for (y in 0 until GH) for (x in 0 until GW) {
            val t = grid[y * GW + x]; if (t < 0) continue
            sx[t] += x + 0.5f; sy[t] += y + 0.5f; n[t]++
            if (x + 1 < GW) grid[y * GW + x + 1].let { if (it >= 0 && it != t) { terr[t].neighbours.add(it); terr[it].neighbours.add(t) } }
            if (y + 1 < GH) grid[(y + 1) * GW + x].let { if (it >= 0 && it != t) { terr[t].neighbours.add(it); terr[it].neighbours.add(t) } }
        }
        terr.forEach { it.cx = sx[it.id] / n[it.id] * W / GW; it.cy = sy[it.id] / n[it.id] * H / GH }
        // sea routes: link every island to its nearest other island (closest pair of territories), so all land is reachable
        seaLinks.clear()
        val islandIds = terr.map { it.island }.distinct()
        val connected = mutableSetOf(islandIds.first())
        while (connected.size < islandIds.size) {
            var bestPair: Pair<Int, Int>? = null; var bd = Float.MAX_VALUE
            for (a in terr.filter { it.island in connected }) for (b in terr.filter { it.island !in connected }) {
                val d = hypot(a.cx - b.cx, a.cy - b.cy); if (d < bd) { bd = d; bestPair = a.id to b.id }
            }
            val (a, b) = bestPair!!
            seaLinks.add(a to b); terr[a].neighbours.add(b); terr[b].neighbours.add(a); connected.add(terr[b].island)
        }
        islands = islandIds.mapIndexed { k, isl ->
            val members = terr.filter { it.island == isl }.map { it.id }
            Island(ISLAND_NAMES[k % ISLAND_NAMES.size], max(2, members.size / 2), members)
        }
        mapDirty = true
    }

    // ---------- turn flow ----------
    private fun income(p: Int): Int {
        val owned = terr.count { it.owner == p }
        return max(3, owned / 3) + islands.filter { isl -> isl.members.all { terr[it].owner == p } }.sumOf { it.bonus }
    }

    private fun beginTurn() {
        phase = Phase.PLACE; toPlace = income(turn); selected = -1; moved = false
        cursor = terr.filter { it.owner == turn }.maxByOrNull { it.armies }?.id ?: 0
        banner = if (isComputer(turn)) "${seatName(turn)}'s turn" else "${seatName(turn)}: your turn — pass the controller"
        bannerT = 2f; cpuT = 1.2f
        log = "${seatName(turn)} gets $toPlace troops"
    }

    private fun endPhase() {
        selected = -1
        when (phase) {
            Phase.PLACE -> {}
            Phase.ATTACK -> { phase = Phase.MOVE; log = "Move troops: pick a territory, then A on a neighbour of yours for each troop. B ends your turn." }
            Phase.MOVE -> nextPlayer()
        }
    }

    private fun nextPlayer() {
        do { turn = (turn + 1) % seats } while (!alive[turn])
        beginTurn()
    }

    /** One dice battle: attacker rolls up to 3, defender up to 2; highest dice compared, defender wins ties. */
    private fun battle(from: Territory, to: Territory) {
        val a = List(min(3, from.armies - 1)) { Random.nextInt(1, 7) }.sortedDescending()
        val d = List(min(2, to.armies)) { Random.nextInt(1, 7) }.sortedDescending()
        var lostA = 0; var lostD = 0
        for (i in 0 until min(a.size, d.size)) if (a[i] > d[i]) lostD++ else lostA++
        from.armies -= lostA; to.armies -= lostD
        log = "Attack ${a.joinToString(" ")} vs ${d.joinToString(" ")}: attacker loses $lostA, defender loses $lostD"
        if (to.armies <= 0) {
            val loser = to.owner
            to.owner = from.owner
            val move = if (from.neighbours.any { terr[it].owner != from.owner }) max(a.size, (from.armies - 1) / 2) else from.armies - 1
            to.armies = move.coerceIn(1, from.armies - 1); from.armies -= to.armies
            log = "${seatName(from.owner)} captures a territory!"; hit(); mapDirty = true
            if (terr.none { it.owner == loser }) { alive[loser] = false; banner = "${seatName(loser)} is out!"; bannerT = 2f }
            if (terr.all { it.owner == from.owner }) { winner = from.owner; gameOver() }
            selected = if (to.armies > 1) to.id else -1
        } else { beep(); if (from.armies < 2) selected = -1 }
    }

    // ---------- input ----------
    override fun onDirection(player: Int, d: Dir) {
        if (state != State.PLAY || isComputer(turn)) return
        val here = terr[cursor]
        // jump to the nearest territory roughly in that direction
        val next = terr.filter { it.id != cursor }.filter { t ->
            val dx = t.cx - here.cx; val dy = t.cy - here.cy
            when (d) { Dir.LEFT -> dx < -0.05f && kotlin.math.abs(dy) < -dx * 1.5f; Dir.RIGHT -> dx > 0.05f && kotlin.math.abs(dy) < dx * 1.5f
                       Dir.UP -> dy < -0.05f && kotlin.math.abs(dx) < -dy * 1.5f; Dir.DOWN -> dy > 0.05f && kotlin.math.abs(dx) < dy * 1.5f }
        }.minByOrNull { t -> hypot(t.cx - here.cx, t.cy - here.cy) * (1 + 0.5f * kotlin.math.abs(if (d.dx != 0) (t.cy - here.cy) else (t.cx - here.cx))) }
        if (next != null) { cursor = next.id; beep() }
    }

    override fun onAction(player: Int) { if (!isComputer(turn)) act(cursor) }

    private fun act(target: Int) {
        val t = terr[target]
        when (phase) {
            Phase.PLACE -> if (t.owner == turn && toPlace > 0) {
                t.armies++; toPlace--; beep()
                if (toPlace == 0) { phase = Phase.ATTACK; log = "Attack: pick one of your territories with 2+ troops, then an enemy next to it. B when done." }
            }
            Phase.ATTACK -> when {
                t.owner == turn && t.armies > 1 -> { selected = target; beep() }
                selected >= 0 && t.owner != turn && target in terr[selected].neighbours -> battle(terr[selected], t)
            }
            Phase.MOVE -> when {
                selected < 0 && t.owner == turn && t.armies > 1 -> { selected = target; beep() }
                selected >= 0 && target == selected -> selected = -1
                selected >= 0 && t.owner == turn && target in terr[selected].neighbours -> {
                    t.armies++; terr[selected].armies--; moved = true; beep()
                    if (terr[selected].armies <= 1) nextPlayer()
                }
            }
        }
    }

    override fun onBackKey() {
        if (state != State.PLAY) return super.onBackKey()
        if (isComputer(turn)) return
        when {
            phase == Phase.MOVE && moved -> nextPlayer()          // finished moving troops
            selected >= 0 -> selected = -1
            phase == Phase.PLACE -> {}                            // every troop has to be placed first
            else -> endPhase()
        }
    }

    // ---------- computer ----------
    override fun step(dt: Float) {
        if (bannerT > 0) bannerT -= dt
        if (!isComputer(turn)) return
        cpuT -= dt
        if (cpuT > 0) return
        cpuT = if (phase == Phase.PLACE) 0.15f else 0.4f
        val mine = terr.filter { it.owner == turn }
        fun threat(t: Territory) = t.neighbours.filter { terr[it].owner != turn }.sumOf { terr[it].armies }
        when (phase) {
            Phase.PLACE -> {
                val front = mine.filter { threat(it) > 0 }.maxByOrNull { threat(it) - it.armies + Random.nextInt(3) } ?: mine.first()
                cursor = front.id; act(front.id)
            }
            Phase.ATTACK -> {
                val options = mine.filter { it.armies > 2 }.flatMap { a -> a.neighbours.map { terr[it] }.filter { it.owner != turn && a.armies > it.armies + 1 }.map { a to it } }
                val pick = options.maxByOrNull { (a, d) -> a.armies - d.armies }
                if (pick == null) { endPhase(); return }
                cursor = pick.second.id; selected = pick.first.id; battle(pick.first, pick.second)
            }
            Phase.MOVE -> {
                val inner = mine.filter { threat(it) == 0 && it.armies > 1 }.maxByOrNull { it.armies }
                val dest = inner?.neighbours?.map { terr[it] }?.filter { it.owner == turn }?.maxByOrNull { threat(it) }
                if (inner != null && dest != null) { dest.armies += inner.armies - 1; inner.armies = 1 }
                nextPlayer()
            }
        }
    }

    override fun overTitle() = "${seatName(winner)} RULES THE WORLD!"

    // ---------- drawing ----------
    private fun renderMap() {
        val bmp = Bitmap.createBitmap(GW, GH, Bitmap.Config.ARGB_8888)
        for (y in 0 until GH) for (x in 0 until GW) {
            val t = grid[y * GW + x]
            val border = t >= 0 && ((x + 1 < GW && grid[y * GW + x + 1] != t) || (y + 1 < GH && grid[(y + 1) * GW + x] != t))
            bmp.setPixel(x, y, when {
                t < 0 -> 0xFF1E4E79.toInt()
                border -> 0xFF101010.toInt()
                else -> (seatColor(terr[t].owner) and 0x00FFFFFF) or 0xDD000000.toInt()
            })
        }
        mapBmp = bmp; mapDirty = false
    }

    override fun drawGame(c: Canvas) {
        fill.color = 0xFF1E4E79.toInt(); c.drawRect(X(0f), Y(0f), X(W), Y(H), fill)
        if (terr.isEmpty()) return
        if (mapDirty || mapBmp == null) renderMap()
        c.drawBitmap(mapBmp!!, Rect(0, 0, GW, GH), RectF(X(0f), Y(0f), X(W), Y(H)), null)
        val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99FFFFFF.toInt(); strokeWidth = 0.04f * s; pathEffect = android.graphics.DashPathEffect(floatArrayOf(0.12f * s, 0.12f * s), 0f) }
        for ((a, b) in seaLinks) c.drawLine(X(terr[a].cx), Y(terr[a].cy), X(terr[b].cx), Y(terr[b].cy), dash)

        val targets = if (selected >= 0) terr[selected].neighbours.filter { if (phase == Phase.ATTACK) terr[it].owner != turn else terr[it].owner == turn }.toSet() else emptySet()
        for (t in terr) {
            val r = 0.27f * s
            fill.color = if (t.id in targets) 0xFFFFFFFF.toInt() else 0xFF111111.toInt()
            c.drawCircle(X(t.cx), Y(t.cy), r * 1.15f, fill)
            fill.color = seatColor(t.owner); c.drawCircle(X(t.cx), Y(t.cy), r, fill)
            text.textSize = 0.28f * s; text.color = 0xFF000000.toInt()
            c.drawText("${t.armies}", X(t.cx), Y(t.cy + 0.1f), text)
        }
        text.color = 0xFFCFD8DC.toInt()
        if (state != State.PLAY && state != State.PAUSED) return

        // cursor + selection rings
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.07f * s }
        if (selected >= 0) { ring.color = 0xFFFFEB3B.toInt(); c.drawCircle(X(terr[selected].cx), Y(terr[selected].cy), 0.45f * s, ring) }
        ring.color = 0xFFFFFFFF.toInt(); c.drawCircle(X(terr[cursor].cx), Y(terr[cursor].cy), 0.55f * s, ring)

        // status bar
        fill.color = 0xCC000000.toInt(); c.drawRect(X(0f), Y(8.2f), X(W), Y(H), fill)
        text.textSize = 0.3f * s; text.textAlign = Paint.Align.LEFT; text.color = seatColor(turn)
        val what = when (phase) { Phase.PLACE -> "PLACE TROOPS ($toPlace left)"; Phase.ATTACK -> "ATTACK (B: done)"; Phase.MOVE -> "MOVE TROOPS (B: end turn)" }
        c.drawText("${seatName(turn)} — $what", X(0.2f), Y(8.5f), text)
        text.color = 0xFFCFD8DC.toInt(); c.drawText(log, X(0.2f), Y(8.85f), text)
        text.textAlign = Paint.Align.RIGHT
        val hover = terr[cursor]
        val isl = islands.first { cursor in it.members }
        c.drawText("${isl.name} (+${isl.bonus} if you hold it all)  •  ${seatName(hover.owner)}: ${hover.armies}", X(W - 0.2f), Y(8.5f), text)
        text.textAlign = Paint.Align.CENTER
        if (bannerT > 0) { title.textSize = 0.6f * s; c.drawText(banner, X(W / 2), Y(H / 2), title) }
    }
}
