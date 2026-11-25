package com.firestick.home

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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
        const val MAP_H = 8.05f                                  // the status panel sits below the map
        const val TERRITORIES_PER_ISLAND = 6
        val ISLAND_NAMES = listOf("Northreach", "Emberfall", "Mistvale", "Stonehold", "Sunspire", "Driftmoor")
    }
    override val gameName = "Conquest"
    override val seatRange = 2..6
    override val allowComputers = true

    private class Territory(val id: Int, val island: Int, var cx: Float, var cy: Float, val shape: Path) {
        val neighbours = mutableSetOf<Int>(); var owner = 0; var armies = 1
    }
    private class Island(val name: String, val bonus: Int, val members: List<Int>, val shape: Path, val labelX: Float, val labelY: Float)

    private enum class Phase { PLACE, ATTACK, MOVE }
    private var terr = listOf<Territory>()
    private var islands = listOf<Island>()
    private val seaLinks = mutableListOf<Pair<Int, Int>>()
    private var turn = 0; private var phase = Phase.PLACE; private var toPlace = 0
    private var cursor = 0; private var selected = -1
    private var moved = false                                   // one troop move per turn
    private var banner = ""; private var bannerT = 0f
    private var log = ""
    private var cpuT = 0f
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

    /**
     * Islands are smooth blobs; each is split into territories along straight borders (the Voronoi cells
     * of a few random points on it, clipped to the coastline). Map units are the 16 × 9 world.
     */
    private fun generateMap() {
        val nIslands = when { seats <= 2 -> 4; seats <= 4 -> 5; else -> 6 }
        // place islands one at a time: inside the map, and clear of the others with a sea gap
        val placed = mutableListOf<Triple<Float, Float, Path>>()          // centre x, y, coastline
        val taken = android.graphics.Region()
        var tries = 0
        while (placed.size < nIslands && tries < 4000) {
            tries++
            val shrink = 1f - (tries / 4000f) * 0.45f                          // smaller islands if space is tight
            val r = (if (nIslands <= 4) 1.6f else 1.35f) * shrink * (0.9f + Random.nextFloat() * 0.2f)
            val cx = r * 1.85f + Random.nextFloat() * (W - r * 3.7f); val cy = r * 1.4f + Random.nextFloat() * (MAP_H - r * 2.8f)
            val coast = blob(cx, cy, r)
            val padded = Path(coast).apply { transform(android.graphics.Matrix().apply { setScale(1.18f, 1.25f, cx, cy) }) }
            val pr = region(padded)
            if (!taken.isEmpty && android.graphics.Region(pr).op(taken, android.graphics.Region.Op.INTERSECT)) continue
            taken.op(pr, android.graphics.Region.Op.UNION)
            placed.add(Triple(cx, cy, coast))
        }
        val centres = placed.map { it.first to it.second }
        val all = mutableListOf<Territory>(); val isl = mutableListOf<Island>()
        centres.forEachIndexed { i, (cx, cy) ->
            val coast = placed[i].third
            val coastRegion = region(coast)
            // territory seeds: random points well inside the island
            val seeds = mutableListOf<Pair<Float, Float>>()
            var guard = 0
            while (seeds.size < TERRITORIES_PER_ISLAND && guard++ < 2000) {
                val p = (cx + (Random.nextFloat() * 2 - 1) * 2.2f) to (cy + (Random.nextFloat() * 2 - 1) * 1.6f)
                if (inside(coastRegion, p.first, p.second) && seeds.all { hypot(it.first - p.first, it.second - p.second) > 0.75f }) seeds.add(p)
            }
            val firstId = all.size
            seeds.forEachIndexed { k, sd ->
                val cell = voronoiCell(sd, seeds.filterIndexed { j, _ -> j != k })
                val shape = Path().apply { op(cell, coast, Path.Op.INTERSECT) }
                val (mx, my) = centroid(region(shape)) ?: sd
                all.add(Territory(firstId + k, i, mx, my, shape))
            }
            // neighbours on the same island: their cells share a border that's on land
            for (a in firstId until all.size) for (b in a + 1 until all.size)
                if (shareBorder(seeds[a - firstId], seeds[b - firstId], seeds, coastRegion)) { all[a].neighbours.add(b); all[b].neighbours.add(a) }
            val top = all.subList(firstId, all.size).minOf { it.cy }
            isl.add(Island(ISLAND_NAMES[i % ISLAND_NAMES.size], max(2, seeds.size / 2), (firstId until all.size).toList(), coast, cx, top - 0.55f))
        }
        terr = all; islands = isl
        // sea routes: join every island to its nearest unjoined island, so all land is reachable
        seaLinks.clear()
        val connected = mutableSetOf(0)
        while (connected.size < islands.size) {
            var bestPair: Pair<Int, Int>? = null; var bd = Float.MAX_VALUE
            for (a in terr.filter { it.island in connected }) for (b in terr.filter { it.island !in connected }) {
                val d = hypot(a.cx - b.cx, a.cy - b.cy); if (d < bd) { bd = d; bestPair = a.id to b.id }
            }
            val (a, b) = bestPair!!
            seaLinks.add(a to b); terr[a].neighbours.add(b); terr[b].neighbours.add(a); connected.add(terr[b].island)
        }
    }

    /** A smooth, wobbly closed outline around (cx, cy). */
    private fun blob(cx: Float, cy: Float, r: Float): Path {
        val ph = FloatArray(3) { Random.nextFloat() * 6.28f }
        val pts = (0 until 48).map { k ->
            val a = k / 48f * 6.2832f
            val rr = r * (1f + 0.17f * kotlin.math.sin(3 * a + ph[0]) + 0.09f * kotlin.math.sin(5 * a + ph[1]) + 0.05f * kotlin.math.sin(8 * a + ph[2]))
            (cx + kotlin.math.cos(a) * rr * 1.35f) to (cy + kotlin.math.sin(a) * rr)
        }
        return Path().apply {   // curve through the midpoints for a smooth coastline
            val m0 = mid(pts.last(), pts[0]); moveTo(m0.first, m0.second)
            for (k in pts.indices) { val m = mid(pts[k], pts[(k + 1) % pts.size]); quadTo(pts[k].first, pts[k].second, m.first, m.second) }
            close()
        }
    }
    private fun mid(a: Pair<Float, Float>, b: Pair<Float, Float>) = ((a.first + b.first) / 2) to ((a.second + b.second) / 2)

    /** The area closer to [seed] than to any of [others]: a big box cut down by each perpendicular bisector. */
    private fun voronoiCell(seed: Pair<Float, Float>, others: List<Pair<Float, Float>>): Path {
        var poly = listOf(-1f to -1f, W + 1 to -1f, W + 1 to H + 1, -1f to H + 1)
        for (o in others) {
            val mx = (seed.first + o.first) / 2; val my = (seed.second + o.second) / 2
            val nx = o.first - seed.first; val ny = o.second - seed.second
            fun side(p: Pair<Float, Float>) = (p.first - mx) * nx + (p.second - my) * ny   // < 0 = seed's side
            val out = mutableListOf<Pair<Float, Float>>()
            for (k in poly.indices) {
                val a = poly[k]; val b = poly[(k + 1) % poly.size]
                val sa = side(a); val sb = side(b)
                if (sa <= 0) out.add(a)
                if ((sa < 0) != (sb < 0)) { val t = sa / (sa - sb); out.add((a.first + (b.first - a.first) * t) to (a.second + (b.second - a.second) * t)) }
            }
            poly = out
        }
        return Path().apply { poly.forEachIndexed { k, p -> if (k == 0) moveTo(p.first, p.second) else lineTo(p.first, p.second) }; close() }
    }

    private fun shareBorder(a: Pair<Float, Float>, b: Pair<Float, Float>, seeds: List<Pair<Float, Float>>, land: android.graphics.Region): Boolean {
        val mx = (a.first + b.first) / 2; val my = (a.second + b.second) / 2
        val len = hypot(b.first - a.first, b.second - a.second)
        val px = -(b.second - a.second) / len; val py = (b.first - a.first) / len
        var t = -4f
        while (t <= 4f) {   // walk along the bisector: a point equally close to a and b, and no closer to anyone else, on land
            val x = mx + px * t; val y = my + py * t
            val d = hypot(x - a.first, y - a.second)
            if (inside(land, x, y) && seeds.none { it !== a && it !== b && hypot(x - it.first, y - it.second) < d - 0.01f }) return true
            t += 0.04f
        }
        return false
    }

    // Regions work in whole pixels, so test land in a 100× scaled copy.
    private val RS = 100f
    private fun region(p: Path): android.graphics.Region {
        val scaled = Path(p).apply { transform(android.graphics.Matrix().apply { setScale(RS, RS) }) }
        return android.graphics.Region().apply { setPath(scaled, android.graphics.Region(-200, -200, (W * RS).toInt() + 200, (H * RS).toInt() + 200)) }
    }
    private fun inside(r: android.graphics.Region, x: Float, y: Float) = r.contains((x * RS).toInt(), (y * RS).toInt())
    private fun centroid(r: android.graphics.Region): Pair<Float, Float>? {
        val b = r.bounds; var sx = 0f; var sy = 0f; var n = 0
        var y = b.top; while (y < b.bottom) { var x = b.left; while (x < b.right) { if (r.contains(x, y)) { sx += x; sy += y; n++ }; x += 6 }; y += 6 }
        return if (n == 0) null else (sx / n / RS) to (sy / n / RS)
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
            log = "${seatName(from.owner)} captures a territory!"; hit()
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
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val wave = Path()

    override fun drawGame(c: Canvas) {
        // ocean: deep gradient with faint wave lines
        gradientRect(c, X(0f), Y(0f), X(W), Y(H), 0xFF1F5F8B.toInt(), 0xFF0E3355.toInt())
        stroke.color = 0x1AFFFFFF; stroke.strokeWidth = 0.025f * s
        for (row in 0 until 14) {
            wave.reset(); val y = 0.4f + row * 0.62f
            var x = (row % 2) * 0.6f
            wave.moveTo(X(x), Y(y))
            while (x < W) { wave.quadTo(X(x + 0.3f), Y(y - 0.08f), X(x + 0.6f), Y(y)); wave.quadTo(X(x + 0.9f), Y(y + 0.08f), X(x + 1.2f), Y(y)); x += 1.2f }
            c.drawPath(wave, stroke)
        }
        if (terr.isEmpty()) return

        c.save(); c.translate(X(0f), Y(0f)); c.scale(s, s)          // draw the map in world units
        // sea routes: dotted arcs
        stroke.color = 0xAAFFFFFF.toInt(); stroke.strokeWidth = 0.035f
        stroke.pathEffect = android.graphics.DashPathEffect(floatArrayOf(0.05f, 0.1f), 0f)
        for ((a, b) in seaLinks) {
            val ta = terr[a]; val tb = terr[b]
            val mx = (ta.cx + tb.cx) / 2 - (tb.cy - ta.cy) * 0.15f; val my = (ta.cy + tb.cy) / 2 + (tb.cx - ta.cx) * 0.15f
            c.drawPath(Path().apply { moveTo(ta.cx, ta.cy); quadTo(mx, my, tb.cx, tb.cy) }, stroke)
        }
        stroke.pathEffect = null
        for (isl in islands) {   // shallow-water glow and shadow under each island
            stroke.color = 0x3380DEEA; stroke.strokeWidth = 0.35f; c.drawPath(isl.shape, stroke)
            c.save(); c.translate(0.05f, 0.09f); fill.color = 0x55000000; c.drawPath(isl.shape, fill); c.restore()
        }
        val targets = if (selected >= 0) terr[selected].neighbours.filter { if (phase == Phase.ATTACK) terr[it].owner != turn else terr[it].owner == turn }.toSet() else emptySet()
        for (t in terr) {   // territories: owner colour, softly shaded from the top
            val col = GameStyle.mix(seatColor(t.owner), 0xFFF5F0E6.toInt(), 0.22f)
            grad.shader = android.graphics.LinearGradient(0f, t.cy - 1f, 0f, t.cy + 1f, GameStyle.lighten(col, 0.18f), GameStyle.darken(col, 0.12f), android.graphics.Shader.TileMode.CLAMP)
            c.drawPath(t.shape, grad)
            if (t.id in targets) { fill.color = 0x40FFFFFF; c.drawPath(t.shape, fill) }
            stroke.color = 0x99FFFFFF.toInt(); stroke.strokeWidth = 0.025f; c.drawPath(t.shape, stroke)
        }
        for (isl in islands) { stroke.color = 0xCC2B2118.toInt(); stroke.strokeWidth = 0.04f; c.drawPath(isl.shape, stroke) }
        val pulse = 0.5f + 0.5f * kotlin.math.sin(System.nanoTime() / 2.5e8f)
        if (selected >= 0) { stroke.color = 0xFFFFD54F.toInt(); stroke.strokeWidth = 0.07f; c.drawPath(terr[selected].shape, stroke) }
        if (state == State.PLAY && !isComputer(turn)) {
            stroke.color = (((150 + 105 * pulse).toInt()) shl 24) or 0xFFFFFF; stroke.strokeWidth = 0.08f; c.drawPath(terr[cursor].shape, stroke)
        }
        c.restore()

        // island names and troop badges
        text.textSize = 0.22f * s; text.color = 0xDDFFFFFF.toInt(); text.letterSpacing = 0.12f
        for (isl in islands) c.drawText("${isl.name.uppercase()}  +${isl.bonus}", X(isl.labelX), Y(isl.labelY), text)
        text.letterSpacing = 0f
        for (t in terr) {
            fill.color = 0xFFFFFFFF.toInt(); c.drawCircle(X(t.cx), Y(t.cy), 0.25f * s, fill)
            glossyCircle(c, X(t.cx), Y(t.cy), 0.21f * s, seatColor(t.owner))
            text.textSize = 0.24f * s; text.color = 0xFF111111.toInt(); text.isFakeBoldText = true
            c.drawText("${t.armies}", X(t.cx), Y(t.cy + 0.085f), text); text.isFakeBoldText = false
        }
        text.color = GameStyle.TEXT_DIM
        if (state != State.PLAY && state != State.PAUSED) return

        // status panel
        panel(c, X(0.15f), Y(MAP_H + 0.05f), X(W - 0.15f), Y(H - 0.08f), 0.15f * s)
        glossyCircle(c, X(0.5f), Y(MAP_H + 0.45f), 0.2f * s, seatColor(turn))
        text.textAlign = Paint.Align.LEFT; text.textSize = 0.3f * s; text.color = GameStyle.TEXT; text.isFakeBoldText = true
        val what = when (phase) { Phase.PLACE -> "Place troops ($toPlace left)"; Phase.ATTACK -> "Attack"; Phase.MOVE -> "Move troops" }
        c.drawText("${seatName(turn)}  ·  $what", X(0.85f), Y(MAP_H + 0.42f), text); text.isFakeBoldText = false
        text.color = GameStyle.TEXT_DIM; text.textSize = 0.24f * s
        c.drawText(log, X(0.85f), Y(MAP_H + 0.75f), text)
        text.textAlign = Paint.Align.RIGHT
        val hover = terr[cursor]; val isl = islands[hover.island]
        c.drawText("${isl.name}: hold all ${isl.members.size} for +${isl.bonus}  ·  ${seatName(hover.owner)} ${hover.armies} troops", X(W - 0.4f), Y(MAP_H + 0.42f), text)
        text.textAlign = Paint.Align.CENTER
        if (!isComputer(turn)) drawHints(c, 8.62f + 0.12f, when (phase) {
            Phase.PLACE -> listOf("A" to "Place a troop")
            Phase.ATTACK -> listOf("A" to (if (selected < 0) "Pick attacker" else "Attack"), "B" to (if (selected >= 0) "Cancel" else "Done attacking"))
            Phase.MOVE -> listOf("A" to (if (selected < 0) "Pick troops" else "Move one"), "B" to "End turn")
        }.let { listOf("✛" to "Choose") + it })
        if (bannerT > 0) { title.textSize = 0.6f * s; c.drawText(banner, X(W / 2), Y(MAP_H / 2), title) }
    }
}
