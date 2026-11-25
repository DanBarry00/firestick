package com.firestick.home

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Squad Siege: turn-based artillery on a destructible island. 2–6 teams (pass the controller; any team
 * can be the computer), 3 soldiers each. On your turn one soldier can walk, jump and then fire once,
 * with a few seconds to run for cover afterwards. Explosions blow holes in the ground; the sea is deadly.
 * Health and weapon crates are scattered around (walk into them). Last team standing wins.
 *
 * ◀ ▶ walk  •  ▲ ▼ aim  •  B jump  •  hold A to power up, release to fire  •  L1/R1 or X (⏪ ⏩ on the remote) switch weapon
 */
class SquadSiegeActivity : GameActivity() { override fun createGame() = SquadSiegeView(this) }

class SquadSiegeView(act: Activity) : ArcadeView(act, W, H) {
    companion object {
        const val W = 32f; const val H = 18f
        const val RES = 10                                    // terrain pixels per world unit
        const val TW = (W * RES).toInt(); const val TH = (H * RES).toInt()
        const val WATER = 16.6f
        const val GRAVITY = 18f
        const val WALK = 2.2f; const val JUMP_VX = 3.2f; const val JUMP_VY = 7.5f
        const val SOLDIERS = 3; const val HP = 100
        const val TURN_TIME = 30f; const val RETREAT = 3f
        const val MAX_POWER = 22f
    }
    override val gameName = "Squad Siege"
    override val seatRange = 2..6
    override val allowComputers = true

    // ---------- weapons ----------
    private enum class Weapon(val label: String, val radius: Float, val damage: Int, val fuse: Float, val windy: Boolean, val startAmmo: Int) {
        BAZOOKA("Bazooka", 2.0f, 45, 0f, true, -1),
        GRENADE("Grenade", 1.9f, 45, 3f, false, -1),
        SHOTGUN("Shotgun", 0.8f, 25, 0f, false, -1),
        DYNAMITE("Dynamite", 3.0f, 70, 4f, false, 1),
        CLUSTER("Cluster bomb", 1.5f, 30, 2.5f, false, 1),
        AIRSTRIKE("Air strike", 1.6f, 30, 0f, false, 0),
    }

    private class Soldier(val team: Int, var x: Float, var y: Float) {
        var vx = 0f; var vy = 0f; var hp = HP; var alive = true; var facing = 1; var airborne = false; var dmgShow = 0; var dmgT = 0f
    }
    private class Shot(var x: Float, var y: Float, var vx: Float, var vy: Float, val w: Weapon, var fuse: Float, val bounces: Boolean, val small: Boolean = false)
    private class Crate(var x: Float, var y: Float, val health: Boolean) { var vy = 0f }

    private val solid = BooleanArray(TW * TH)
    private var terrainBmp: Bitmap? = null
    private var soldiers = listOf<Soldier>()
    private val shots = mutableListOf<Shot>()
    private val crates = mutableListOf<Crate>()
    private val booms = mutableListOf<Triple<Float, Float, Float>>()   // x, y, time left (explosion flashes)
    private val ammo = Array(6) { IntArray(Weapon.values().size) }
    private val nextSoldier = IntArray(6)

    private var turn = 0; private var active: Soldier? = null
    private var weapon = Weapon.BAZOOKA
    private var aim = 30f                       // degrees above horizontal
    private var power = 0f; private var charging = false
    private var fired = false; private var turnT = TURN_TIME; private var retreatT = 0f; private var settleT = 0f
    private var wind = 0f
    private var banner = ""; private var bannerT = 0f
    private var winner = -1
    private class Plan(val angle: Float, val power: Float, val weapon: Weapon, val facing: Int)
    private var cpuPlan: Plan? = null; private var cpuT = 0f

    override fun menuLines() = listOf("3 soldiers per team on a destructible island: last team standing wins",
        "◀ ▶ walk • ▲ ▼ aim • B jump • hold A, release to fire • L1/R1 or ⏪ ⏩ weapon")

    // ---------- terrain ----------
    private fun isSolid(x: Float, y: Float): Boolean {
        val px = (x * RES).toInt(); val py = (y * RES).toInt()
        if (px < 0 || px >= TW || py >= TH) return false
        if (py < 0) return false
        return solid[py * TW + px]
    }

    private fun generate() {
        val phase = FloatArray(4) { Random.nextFloat() * 6.28f }
        val base = 9.5f + Random.nextFloat()
        for (px in 0 until TW) {
            val x = px.toFloat() / RES
            // an island: rolling hills, sloping down into the sea at both ends
            var h = base + sin(x * 0.35f + phase[0]) * 1.8f + sin(x * 0.9f + phase[1]) * 0.8f + sin(x * 0.17f + phase[2]) * 1.5f
            val edge = min(x, W - x)
            if (edge < 4f) h += (4f - edge) * 1.6f
            for (py in 0 until TH) solid[py * TW + px] = py.toFloat() / RES > h
        }
        // a few floating ledges and caves for cover
        repeat(4) {
            val cx = 5f + Random.nextFloat() * (W - 10); val cy = 4f + Random.nextFloat() * 3f; val len = 2f + Random.nextFloat() * 3
            fillRect(cx - len / 2, cy, cx + len / 2, cy + 0.6f, true)
        }
        repeat(3) { carve(4f + Random.nextFloat() * (W - 8), 11f + Random.nextFloat() * 3, 1.2f + Random.nextFloat(), redraw = false) }
        renderTerrain(0, 0, TW, TH)
    }

    private fun fillRect(l: Float, t: Float, r: Float, b: Float, v: Boolean) {
        for (py in (t * RES).toInt() until (b * RES).toInt()) for (px in (l * RES).toInt() until (r * RES).toInt())
            if (px in 0 until TW && py in 0 until TH) solid[py * TW + px] = v
    }

    private fun carve(cx: Float, cy: Float, r: Float, redraw: Boolean = true) {
        val x0 = max(0, ((cx - r) * RES).toInt()); val x1 = min(TW - 1, ((cx + r) * RES).toInt())
        val y0 = max(0, ((cy - r) * RES).toInt()); val y1 = min(TH - 1, ((cy + r) * RES).toInt())
        for (py in y0..y1) for (px in x0..x1) {
            val dx = px.toFloat() / RES - cx; val dy = py.toFloat() / RES - cy
            if (dx * dx + dy * dy <= r * r) solid[py * TW + px] = false
        }
        if (redraw) renderTerrain(x0, max(0, y0 - 4), x1 + 1, min(TH, y1 + 5))
    }

    private fun renderTerrain(x0: Int, y0: Int, x1: Int, y1: Int) {
        val bmp = terrainBmp ?: Bitmap.createBitmap(TW, TH, Bitmap.Config.ARGB_8888).also { terrainBmp = it }
        for (py in y0 until y1) for (px in x0 until x1) {
            val i = py * TW + px
            bmp.setPixel(px, py, if (!solid[i]) 0 else {
                val surface = (1..3).any { k -> py - k < 0 || !solid[(py - k) * TW + px] }
                if (surface) 0xFF66BB6A.toInt() else if ((px * 7 + py * 13) % 11 == 0) 0xFF5D4037.toInt() else 0xFF795548.toInt()
            })
        }
    }

    // ---------- setup ----------
    override fun startGame() {
        generate()
        val all = mutableListOf<Soldier>()
        val spots = (0 until seats * SOLDIERS).map { 2.5f + (W - 5f) * (it + 0.5f) / (seats * SOLDIERS) }.shuffled()
        spots.forEachIndexed { k, x -> all.add(Soldier(k % seats, x, groundBelow(x, 0f) ?: 8f)) }
        soldiers = all
        crates.clear()
        repeat(6) { k -> val x = 2f + Random.nextFloat() * (W - 4); crates.add(Crate(x, (groundBelow(x, 0f) ?: 8f) - 0.3f, k % 2 == 0)) }
        for (t in 0 until 6) { Weapon.values().forEachIndexed { i, w -> ammo[t][i] = w.startAmmo }; nextSoldier[t] = 0 }
        shots.clear(); booms.clear(); winner = -1; turn = seats - 1
        nextTurn()
    }

    private fun groundBelow(x: Float, from: Float): Float? {
        var y = from
        while (y < WATER) { if (isSolid(x, y)) return y; y += 1f / RES }
        return null
    }

    private fun teamAlive(t: Int) = soldiers.any { it.team == t && it.alive }

    private fun nextTurn() {
        val teams = (0 until seats).filter { teamAlive(it) }
        if (teams.size <= 1) { winner = teams.firstOrNull() ?: -1; gameOver(); return }
        do { turn = (turn + 1) % seats } while (!teamAlive(turn))
        val squad = soldiers.filter { it.team == turn && it.alive }
        active = squad[nextSoldier[turn] % squad.size]; nextSoldier[turn]++
        weapon = Weapon.BAZOOKA; aim = 30f; power = 0f; charging = false; fired = false
        turnT = TURN_TIME; retreatT = 0f; settleT = 0f; cpuPlan = null; cpuT = 1.5f
        wind = (Random.nextFloat() * 2 - 1) * 4f
        if (Random.nextFloat() < 0.4f) { val x = 2f + Random.nextFloat() * (W - 4); crates.add(Crate(x, -1f, Random.nextBoolean())) }   // supply drop
        banner = "${seatName(turn)}" + if (isComputer(turn)) "" else " — pass the controller"; bannerT = 1.5f
    }

    private fun hasAmmo(w: Weapon) = ammo[turn][w.ordinal] != 0

    // ---------- input ----------
    override fun onDirection(player: Int, d: Dir) {}   // walking/aiming use the held stick/D-pad in step()

    override fun onCycle(player: Int, dir: Int) {
        if (state != State.PLAY || fired || isComputer(turn)) return
        val ws = Weapon.values()
        var i = weapon.ordinal
        do { i = (i + dir + ws.size) % ws.size } while (!hasAmmo(ws[i]))
        weapon = ws[i]; beep()
    }

    override fun onAction(player: Int) {
        if (fired || isComputer(turn) || active?.airborne == true || bannerT > 1f) return
        charging = true; power = 0f
    }

    override fun onBackKey() {
        if (state != State.PLAY) return super.onBackKey()
        val s = active ?: return
        if (isComputer(turn) || s.airborne || settleT > 0) return
        s.vx = JUMP_VX * s.facing; s.vy = -JUMP_VY; s.airborne = true
    }

    // ---------- firing ----------
    private fun dirVec(s: Soldier, angle: Float): Pair<Float, Float> {
        val a = Math.toRadians(angle.toDouble())
        return (cos(a) * s.facing).toFloat() to (-sin(a)).toFloat()
    }

    private fun fire(p: Float) {
        val s = active ?: return
        val (dx, dy) = dirVec(s, aim)
        val ox = s.x + dx * 0.6f; val oy = s.y - 0.5f + dy * 0.6f
        if (ammo[turn][weapon.ordinal] > 0) ammo[turn][weapon.ordinal]--
        when (weapon) {
            Weapon.SHOTGUN -> { shotgunBlast(ox, oy, dx, dy); shotgunBlast(ox, oy, dx, dy) }
            Weapon.DYNAMITE -> shots.add(Shot(s.x + s.facing * 0.4f, s.y - 0.3f, s.facing * 1.5f, -2f, weapon, weapon.fuse, bounces = true))
            Weapon.AIRSTRIKE -> { val tx = s.x + s.facing * (3f + p / MAX_POWER * 20f); for (k in -2..2) shots.add(Shot(tx + k * 0.9f, -1f - abs(k) * 0.4f, 0f, 3f, weapon, 0f, bounces = false)) }
            else -> shots.add(Shot(ox, oy, dx * p, dy * p, weapon, weapon.fuse, bounces = weapon != Weapon.BAZOOKA))
        }
        fired = true; charging = false; retreatT = RETREAT; hit()
    }

    private fun shotgunBlast(ox: Float, oy: Float, dx: Float, dy: Float) {
        var x = ox; var y = oy
        repeat(300) {
            x += dx * 0.05f; y += dy * 0.05f
            if (isSolid(x, y) || soldiers.any { it.alive && hypot(it.x - x, it.y - 0.4f - y) < 0.35f } || x < 0 || x > W || y > H) { explode(x, y, Weapon.SHOTGUN); return }
        }
    }

    private fun explode(x: Float, y: Float, w: Weapon) {
        carve(x, y, w.radius)
        booms.add(Triple(x, y, 0.35f)); lose()
        for (s in soldiers) if (s.alive) {
            val d = hypot(s.x - x, s.y - 0.4f - y)
            if (d < w.radius * 1.4f) {
                val f = 1f - d / (w.radius * 1.4f)
                val dmg = (w.damage * f).toInt().coerceAtLeast(3)
                s.hp -= dmg; s.dmgShow += dmg; s.dmgT = 2f
                val k = 9f * f; val nx = if (d > 0.01f) (s.x - x) / d else 0f
                s.vx += nx * k; s.vy -= 4f * f + 2f; s.airborne = true
            }
        }
        crates.removeAll { hypot(it.x - x, it.y - y) < w.radius }
    }

    // ---------- simulation ----------
    override fun step(dt: Float) {
        if (bannerT > 0) bannerT -= dt
        booms.replaceAll { Triple(it.first, it.second, it.third - dt) }; booms.removeAll { it.third <= 0 }
        val s = active ?: return

        // controlling the active soldier
        if (!isComputer(turn) && !s.airborne && s.alive && bannerT < 1f) {
            if (!charging) {
                if (holdX.any { abs(it) > 0.3f } && settleT <= 0) walk(s, holdX.first { abs(it) > 0.3f }, dt)
                if (!fired) aim = (aim - holdY.firstOrNull { abs(it) > 0.3f }.let { it ?: 0f } * 70f * dt).coerceIn(-85f, 85f)
            }
            if (charging) {
                power = min(MAX_POWER, power + MAX_POWER * 0.9f * dt)
                if (!aHeld.any { it } || power >= MAX_POWER) fire(power)
            }
        } else if (isComputer(turn)) cpu(s, dt)

        physics(dt)

        if (!fired) { turnT -= dt; if (turnT <= 0) { fired = true; retreatT = 0f } }
        else if (retreatT > 0) retreatT -= dt
        else if (shots.isEmpty() && soldiers.none { it.alive && it.airborne }) {
            settleT += dt
            if (settleT > 0.8f) {
                soldiers.forEach { if (it.alive && it.hp <= 0) { it.alive = false; booms.add(Triple(it.x, it.y - 0.4f, 0.4f)) } }
                nextTurn()
            }
        }
        if (!s.alive && !fired) { fired = true; retreatT = 0f }
    }

    private fun walk(s: Soldier, dir: Float, dt: Float) {
        s.facing = if (dir > 0) 1 else -1
        val nx = s.x + s.facing * WALK * dt
        // step up small bumps, refuse walls
        var ny = s.y
        while (isSolid(nx, ny - 0.05f) && s.y - ny < 0.5f) ny -= 0.1f
        if (s.y - ny < 0.5f && !isSolid(nx, ny - 0.6f) && nx in 0.2f..W - 0.2f) { s.x = nx; s.y = ny }
        if (!isSolid(s.x, s.y + 0.05f)) s.airborne = true
    }

    private fun physics(dt: Float) {
        for (sd in soldiers) if (sd.alive) {
            if (sd.dmgT > 0) { sd.dmgT -= dt; if (sd.dmgT <= 0) sd.dmgShow = 0 }
            if (!sd.airborne) { if (!isSolid(sd.x, sd.y + 0.05f)) sd.airborne = true else continue }
            sd.vy += GRAVITY * dt
            val nx = sd.x + sd.vx * dt; val ny = sd.y + sd.vy * dt
            if (isSolid(nx, sd.y - 0.3f)) sd.vx = -sd.vx * 0.3f else sd.x = nx.coerceIn(0.2f, W - 0.2f)
            if (sd.vy < 0 && isSolid(sd.x, ny - 0.6f)) sd.vy = 0f
            else if (sd.vy > 0 && isSolid(sd.x, ny)) {
                var y = ny; while (isSolid(sd.x, y - 0.02f) && y > 0) y -= 0.05f
                sd.y = y
                if (sd.vy > 12f) { val d = ((sd.vy - 12f) * 3).toInt(); sd.hp -= d; sd.dmgShow += d; sd.dmgT = 2f }
                sd.vx = 0f; sd.vy = 0f; sd.airborne = false
            } else sd.y = ny
            if (sd.y > WATER) { sd.alive = false; sd.hp = 0; booms.add(Triple(sd.x, WATER, 0.3f)) }
            // crates
            crates.removeAll { c ->
                (hypot(c.x - sd.x, c.y - (sd.y - 0.3f)) < 0.6f).also { got ->
                    if (got) { if (c.health) { sd.hp += 30; sd.dmgShow -= 30; sd.dmgT = 1.5f } else { val w = listOf(Weapon.DYNAMITE, Weapon.CLUSTER, Weapon.AIRSTRIKE).random(); ammo[sd.team][w.ordinal]++; banner = "+1 ${w.label}"; bannerT = 1.2f }; hit() }
                }
            }
        }
        // walking soldiers also pick up crates
        val s = active
        if (s != null && s.alive && !s.airborne) crates.removeAll { c ->
            (hypot(c.x - s.x, c.y - (s.y - 0.3f)) < 0.6f).also { got ->
                if (got) { if (c.health) { s.hp += 30; s.dmgShow -= 30; s.dmgT = 1.5f } else { val w = listOf(Weapon.DYNAMITE, Weapon.CLUSTER, Weapon.AIRSTRIKE).random(); ammo[s.team][w.ordinal]++; banner = "+1 ${w.label}"; bannerT = 1.2f }; hit() }
            }
        }
        for (c in crates) { if (!isSolid(c.x, c.y + 0.3f)) { c.vy += GRAVITY * dt * 0.4f; c.y += c.vy * dt } else c.vy = 0f }
        crates.removeAll { it.y > WATER }

        val it = shots.iterator()
        val spawned = mutableListOf<Shot>()
        while (it.hasNext()) {
            val p = it.next()
            p.vy += GRAVITY * dt * (if (p.w == Weapon.AIRSTRIKE) 0.6f else 1f)
            if (p.w.windy) p.vx += wind * dt
            val nx = p.x + p.vx * dt; val ny = p.y + p.vy * dt
            // impact weapons (no fuse) go off when they touch a soldier; they start 0.6 away from the shooter
            val hitSoldier = p.w.fuse == 0f && soldiers.any { s2 -> s2.alive && hypot(s2.x - nx, s2.y - 0.4f - ny) < 0.35f }
            if (isSolid(nx, ny) || hitSoldier) {
                if (p.bounces && !hitSoldier) {
                    if (isSolid(nx, p.y)) p.vx = -p.vx * 0.5f
                    if (isSolid(p.x, ny)) p.vy = -p.vy * 0.45f
                    p.vx *= 0.8f
                } else { explode(nx, ny, p.w); if (p.w == Weapon.CLUSTER && !p.small) spawned.addAll(clusterlets(nx, ny)); it.remove(); continue }
            } else { p.x = nx; p.y = ny }
            if (p.fuse > 0) { p.fuse -= dt; if (p.fuse <= 0) { explode(p.x, p.y, p.w); if (p.w == Weapon.CLUSTER && !p.small) spawned.addAll(clusterlets(p.x, p.y)); it.remove(); continue } }
            if (p.y > WATER || p.x < -2 || p.x > W + 2) it.remove()
        }
        shots.addAll(spawned)
    }

    private fun clusterlets(x: Float, y: Float) = (0 until 5).map { k ->
        Shot(x, y - 0.3f, (k - 2) * 2.2f, -6f - Random.nextFloat() * 2, Weapon.BAZOOKA, 0f, bounces = false, small = true)
    }

    // ---------- computer ----------
    /** Simulate a shot's flight and return where it would land (ignoring soldiers). */
    private fun landing(s: Soldier, angle: Float, p: Float, w: Weapon): Pair<Float, Float> {
        val (dx, dy) = dirVec(s, angle)
        var x = s.x + dx * 0.6f; var y = s.y - 0.5f + dy * 0.6f; var vx = dx * p; var vy = dy * p
        val h = 1f / 60
        repeat(400) {
            vy += GRAVITY * h; if (w.windy) vx += wind * h
            x += vx * h; y += vy * h
            if (isSolid(x, y) || y > WATER || x < 0 || x > W) return x to y
        }
        return x to y
    }

    private fun cpu(s: Soldier, dt: Float) {
        if (fired || !s.alive) return
        cpuT -= dt; if (cpuT > 0) return
        val plan = cpuPlan ?: run {
            val enemies = soldiers.filter { it.alive && it.team != turn }
            var best: Plan? = null; var bestD = Float.MAX_VALUE
            for (face in listOf(-1, 1)) {
                s.facing = face
                for (w in listOf(Weapon.BAZOOKA, Weapon.GRENADE)) for (a in -20..80 step 5) for (pw in 6..22 step 2) {
                    val (lx, ly) = landing(s, a.toFloat(), pw.toFloat(), w)
                    if (hypot(lx - s.x, ly - s.y) < 2.5f) continue   // don't blow yourself up
                    val d = enemies.minOf { hypot(it.x - lx, it.y - 0.4f - ly) } + Random.nextFloat() * 0.8f
                    if (d < bestD) { bestD = d; best = Plan(a.toFloat(), pw.toFloat(), w, face) }
                }
            }
            (best ?: Plan(45f, 14f, Weapon.BAZOOKA, 1)).also { cpuPlan = it }
        }
        s.facing = plan.facing; aim = plan.angle; weapon = plan.weapon
        fire(plan.power)
    }

    override fun overTitle() = if (winner < 0) "EVERYONE'S DOWN: DRAW" else "${seatName(winner)} WINS!"

    // ---------- drawing ----------
    override fun drawGame(c: Canvas) {
        fill.color = 0xFF90CAF9.toInt(); c.drawRect(X(0f), Y(0f), X(W), Y(WATER), fill)
        terrainBmp?.let { c.drawBitmap(it, Rect(0, 0, TW, TH), RectF(X(0f), Y(0f), X(W), Y(H)), null) }
        fill.color = 0xCC1565C0.toInt(); c.drawRect(X(0f), Y(WATER), X(W), Y(H), fill)

        for (cr in crates) {
            fill.color = if (cr.health) 0xFFFFFFFF.toInt() else 0xFF8D6E63.toInt()
            c.drawRect(X(cr.x - 0.3f), Y(cr.y - 0.3f), X(cr.x + 0.3f), Y(cr.y + 0.3f), fill)
            fill.color = if (cr.health) 0xFFE53935.toInt() else 0xFFFFD54F.toInt()
            c.drawRect(X(cr.x - 0.06f), Y(cr.y - 0.22f), X(cr.x + 0.06f), Y(cr.y + 0.22f), fill)
            c.drawRect(X(cr.x - 0.22f), Y(cr.y - 0.06f), X(cr.x + 0.22f), Y(cr.y + 0.06f), fill)
        }
        for (sd in soldiers) if (sd.alive) {
            val col = seatColor(sd.team)
            fill.color = col
            c.drawRoundRect(X(sd.x - 0.22f), Y(sd.y - 0.65f), X(sd.x + 0.22f), Y(sd.y), 0.12f * s, 0.12f * s, fill)
            fill.color = 0xFF33691E.toInt()   // helmet
            c.drawRect(X(sd.x - 0.25f), Y(sd.y - 0.78f), X(sd.x + 0.25f), Y(sd.y - 0.58f), fill)
            fill.color = 0xFF000000.toInt(); c.drawCircle(X(sd.x + sd.facing * 0.1f), Y(sd.y - 0.45f), 0.05f * s, fill)
            text.textSize = 0.32f * s; text.color = col
            c.drawText("${sd.hp.coerceAtLeast(0)}", X(sd.x), Y(sd.y - 0.95f), text)
            if (sd.dmgShow != 0) { text.color = if (sd.dmgShow > 0) 0xFFD50000.toInt() else 0xFF2E7D32.toInt(); c.drawText(if (sd.dmgShow > 0) "-${sd.dmgShow}" else "+${-sd.dmgShow}", X(sd.x), Y(sd.y - 1.35f), text) }
        }
        text.color = 0xFFCFD8DC.toInt()
        fill.color = 0xFF212121.toInt()
        for (p in shots) c.drawCircle(X(p.x), Y(p.y), (if (p.small) 0.1f else 0.16f) * s, fill)
        for ((bx, by, t) in booms) { fill.color = ((t / 0.4f * 200).toInt().coerceIn(0, 255) shl 24) or 0xFFA000; c.drawCircle(X(bx), Y(by), (2.2f - t * 3) * s, fill) }

        if (state != State.PLAY && state != State.PAUSED) return
        val sd = active ?: return
        if (sd.alive && !fired) {   // marker + aim line + power
            fill.color = 0xFFFFFFFF.toInt()
            c.drawPath(android.graphics.Path().apply { moveTo(X(sd.x - 0.2f), Y(sd.y - 1.9f)); lineTo(X(sd.x + 0.2f), Y(sd.y - 1.9f)); lineTo(X(sd.x), Y(sd.y - 1.6f)); close() }, fill)
            val (dx, dy) = dirVec(sd, aim)
            for (k in 1..5) c.drawCircle(X(sd.x + dx * (0.4f + k * 0.35f)), Y(sd.y - 0.5f + dy * (0.4f + k * 0.35f)), 0.05f * s, fill)
            if (charging) {
                fill.color = 0xFF000000.toInt(); c.drawRect(X(sd.x - 0.8f), Y(sd.y + 0.2f), X(sd.x + 0.8f), Y(sd.y + 0.4f), fill)
                fill.color = 0xFFFF5722.toInt(); c.drawRect(X(sd.x - 0.8f), Y(sd.y + 0.2f), X(sd.x - 0.8f + 1.6f * power / MAX_POWER), Y(sd.y + 0.4f), fill)
            }
        }
        // HUD
        fill.color = 0xAA000000.toInt(); c.drawRect(X(0f), Y(0f), X(W), Y(1.1f), fill)
        text.textSize = 0.5f * s; text.textAlign = Paint.Align.LEFT; text.color = seatColor(turn)
        c.drawText("${seatName(turn)}   ${if (fired) "Take cover!" else "${turnT.toInt()}s"}", X(0.4f), Y(0.75f), text)
        text.color = 0xFFFFFFFF.toInt(); text.textAlign = Paint.Align.CENTER
        val a = ammo[turn][weapon.ordinal]
        c.drawText("◀ ${weapon.label}${if (a > 0) " ×$a" else ""} ▶", X(W / 2), Y(0.75f), text)
        text.textAlign = Paint.Align.RIGHT
        c.drawText("Wind " + (if (wind < 0) "◀".repeat((-wind).toInt().coerceAtLeast(1)) else "▶".repeat(wind.toInt().coerceAtLeast(1))), X(W - 0.4f), Y(0.75f), text)
        text.textAlign = Paint.Align.CENTER; text.color = 0xFFCFD8DC.toInt()
        // team health bars along the bottom
        for (t in 0 until seats) {
            val total = soldiers.filter { it.team == t && it.alive }.sumOf { it.hp.coerceAtLeast(0) }
            fill.color = seatColor(t)
            c.drawRect(X(1f + t * 5f), Y(17.2f), X(1f + t * 5f + 4.5f * min(1f, total / (HP * SOLDIERS.toFloat()))), Y(17.6f), fill)
        }
        if (bannerT > 0) { title.textSize = 1.2f * s; c.drawText(banner, X(W / 2), Y(4f), title) }
    }
}
