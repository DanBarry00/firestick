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
        const val W = 32f; const val H = 18f                  // what fits on screen (the camera's view)
        const val MAP_W = 96f; const val MAP_H = 36f          // the whole battlefield
        const val RES = 10                                    // terrain pixels per world unit
        const val TW = (MAP_W * RES).toInt(); const val TH = (MAP_H * RES).toInt()
        const val WATER = 34.4f
        const val SURFACE = 21f                                // typical ground height
        const val CAM_SPEED = 4f; const val LOOK_SPEED = 18f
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
    // camera: top-left of the view in map units; follows the action unless the player is looking around
    private var camX = 0f; private var camY = SURFACE - H * 0.6f
    private var lookMode = false; private var manualT = 0f

    private class Plan(val angle: Float, val power: Float, val weapon: Weapon, val facing: Int)
    private var cpuPlan: Plan? = null; private var cpuT = 0f

    override fun menuLines() = listOf("3 soldiers per team on a destructible island: last team standing wins",
        "◀ ▶ walk • ▲ ▼ aim • B jump • hold A, release to fire • L1/R1 or ⏪ ⏩ weapon",
        "Look around the map: right stick, or X / the remote's ≡ button")

    // ---------- terrain ----------
    private fun isSolid(x: Float, y: Float): Boolean {
        val px = (x * RES).toInt(); val py = (y * RES).toInt()
        if (px < 0 || px >= TW || py >= TH) return false
        if (py < 0) return false
        return solid[py * TW + px]
    }

    private fun generate() {
        val phase = FloatArray(4) { Random.nextFloat() * 6.28f }   // (4th: big peaks)
        val base = SURFACE + Random.nextFloat()
        for (px in 0 until TW) {
            val x = px.toFloat() / RES
            // an island: rolling hills and a couple of big peaks, sloping down into the sea at both ends
            var h = base + sin(x * 0.35f + phase[0]) * 1.8f + sin(x * 0.9f + phase[1]) * 0.8f + sin(x * 0.17f + phase[2]) * 2.2f +
                sin(x * 0.06f + phase[3]) * 4.5f
            val edge = min(x, MAP_W - x)
            if (edge < 6f) h += (6f - edge) * 2.4f
            for (py in 0 until TH) solid[py * TW + px] = py.toFloat() / RES > h
        }
        // a few floating ledges and caves for cover
        repeat(12) {
            val cx = 8f + Random.nextFloat() * (MAP_W - 16); val cy = SURFACE - 8f + Random.nextFloat() * 5f; val len = 2f + Random.nextFloat() * 3.5f
            fillRect(cx - len / 2, cy, cx + len / 2, cy + 0.6f, true)
        }
        repeat(10) { carve(8f + Random.nextFloat() * (MAP_W - 16), SURFACE + 3f + Random.nextFloat() * 6, 1.3f + Random.nextFloat() * 1.4f, redraw = false) }   // caves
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
        if (redraw) renderTerrain(x0, max(0, y0 - 4), x1 + 1, min(TH, y1 + 80))   // depth shading below changes too
    }

    /** Paint terrain pixels: grass on top, then soil that darkens with depth, with a few pebbles. */
    private fun renderTerrain(x0: Int, y0: Int, x1: Int, y1: Int) {
        val bmp = terrainBmp ?: Bitmap.createBitmap(TW, TH, Bitmap.Config.ARGB_8888).also { terrainBmp = it }
        val row = IntArray(x1 - x0)
        val depth = IntArray(x1 - x0)
        for (px in x0 until x1) {   // how deep the first row already is
            var d = 0; var y = y0 - 1
            while (y >= 0 && d < 80 && solid[y * TW + px]) { d++; y-- }
            depth[px - x0] = d
        }
        for (py in y0 until y1) {
            for (px in x0 until x1) {
                val k = px - x0
                if (!solid[py * TW + px]) { depth[k] = 0; row[k] = 0; continue }
                val d = ++depth[k]
                val hash = (px * 73856093 xor py * 19349663) and 1023
                row[k] = when {
                    d <= 2 -> 0xFF8BC34A.toInt()
                    d <= 5 -> 0xFF689F38.toInt()
                    hash < 14 -> 0xFF3E2723.toInt()                                    // pebbles
                    else -> GameStyle.mix(0xFFA1887F.toInt(), 0xFF4E342E.toInt(), ((d - 5) / 70f).coerceAtMost(1f))
                }
            }
            bmp.setPixels(row, 0, x1 - x0, x0, py, x1 - x0, 1)
        }
    }

    // ---------- setup ----------
    override fun startGame() {
        generate()
        val all = mutableListOf<Soldier>()
        val spots = (0 until seats * SOLDIERS).map { 7f + (MAP_W - 14f) * (it + 0.5f) / (seats * SOLDIERS) }.shuffled()
        spots.forEachIndexed { k, x -> all.add(Soldier(k % seats, x, groundBelow(x, 0f) ?: SURFACE)) }
        soldiers = all
        crates.clear()
        repeat(16) { k -> val x = 6f + Random.nextFloat() * (MAP_W - 12); crates.add(Crate(x, (groundBelow(x, 0f) ?: SURFACE) - 0.3f, k % 2 == 0)) }
        for (t in 0 until 6) { Weapon.values().forEachIndexed { i, w -> ammo[t][i] = w.startAmmo }; nextSoldier[t] = 0 }
        shots.clear(); booms.clear(); winner = -1; turn = seats - 1
        nextTurn()
        active?.let { camX = (it.x - W / 2).coerceIn(0f, MAP_W - W); camY = (it.y - H * 0.55f).coerceIn(0f, MAP_H - H) }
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
        weapon = Weapon.BAZOOKA; aim = 30f; power = 0f; charging = false; fired = false; lookMode = false; manualT = 0f
        turnT = TURN_TIME; retreatT = 0f; settleT = 0f; cpuPlan = null; cpuT = 1.5f
        wind = (Random.nextFloat() * 2 - 1) * 4f
        if (Random.nextFloat() < 0.4f) { val x = 6f + Random.nextFloat() * (MAP_W - 12); crates.add(Crate(x, -1f, Random.nextBoolean())) }   // supply drop
        banner = "${seatName(turn)}" + if (isComputer(turn)) "" else " — pass the controller"; bannerT = 1.5f
    }

    private fun hasAmmo(w: Weapon) = ammo[turn][w.ordinal] != 0

    // ---------- input ----------
    override fun onDirection(player: Int, d: Dir) {}   // walking/aiming use the held stick/D-pad in step()

    override fun onCycle(player: Int, dir: Int) {
        if (state != State.PLAY || fired || isComputer(turn) || lookMode) return
        val ws = Weapon.values()
        var i = weapon.ordinal
        do { i = (i + dir + ws.size) % ws.size } while (!hasAmmo(ws[i]))
        weapon = ws[i]; beep()
    }

    override fun onButtonX(player: Int) { if (state == State.PLAY) { lookMode = !lookMode; beep() } }
    override fun onMenuKey(): Boolean { if (state != State.PLAY) return false; lookMode = !lookMode; beep(); return true }

    override fun onAction(player: Int) {
        if (lookMode) { lookMode = false; return }
        if (fired || isComputer(turn) || active?.airborne == true || bannerT > 1f) return
        charging = true; power = 0f
    }

    override fun onBackKey() {
        if (state != State.PLAY) return super.onBackKey()
        if (lookMode) { lookMode = false; return }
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
            if (isSolid(x, y) || soldiers.any { it.alive && hypot(it.x - x, it.y - 0.4f - y) < 0.35f } || x < 0 || x > MAP_W || y > MAP_H) { explode(x, y, Weapon.SHOTGUN); return }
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

        updateCamera(s, dt)

        // controlling the active soldier
        if (!isComputer(turn) && !lookMode && !s.airborne && s.alive && bannerT < 1f) {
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

    private fun updateCamera(s: Soldier, dt: Float) {
        val rx = rightX.firstOrNull { abs(it) > 0.2f } ?: 0f; val ry = rightY.firstOrNull { abs(it) > 0.2f } ?: 0f
        if (rx != 0f || ry != 0f) { camX += rx * LOOK_SPEED * dt; camY += ry * LOOK_SPEED * dt; manualT = 2.5f }
        else if (lookMode) {
            camX += (holdX.firstOrNull { abs(it) > 0.2f } ?: 0f) * LOOK_SPEED * dt
            camY += (holdY.firstOrNull { abs(it) > 0.2f } ?: 0f) * LOOK_SPEED * dt
        } else if (manualT > 0) manualT -= dt
        else {   // follow the shot in flight, otherwise the active soldier
            val shot = shots.firstOrNull()
            val tx = (shot?.x ?: s.x) - W / 2; val ty = (shot?.y ?: s.y) - H * 0.55f
            val k = min(1f, dt * (if (shot != null) CAM_SPEED * 1.5f else CAM_SPEED))
            camX += (tx - camX) * k; camY += (ty - camY) * k
        }
        camX = camX.coerceIn(0f, MAP_W - W); camY = camY.coerceIn(0f, MAP_H - H)
    }

    private fun walk(s: Soldier, dir: Float, dt: Float) {
        s.facing = if (dir > 0) 1 else -1
        val nx = s.x + s.facing * WALK * dt
        // step up small bumps, refuse walls
        var ny = s.y
        while (isSolid(nx, ny - 0.05f) && s.y - ny < 0.5f) ny -= 0.1f
        if (s.y - ny < 0.5f && !isSolid(nx, ny - 0.6f) && nx in 0.2f..MAP_W - 0.2f) { s.x = nx; s.y = ny }
        if (!isSolid(s.x, s.y + 0.05f)) s.airborne = true
    }

    private fun physics(dt: Float) {
        for (sd in soldiers) if (sd.alive) {
            if (sd.dmgT > 0) { sd.dmgT -= dt; if (sd.dmgT <= 0) sd.dmgShow = 0 }
            if (!sd.airborne) { if (!isSolid(sd.x, sd.y + 0.05f)) sd.airborne = true else continue }
            sd.vy += GRAVITY * dt
            val nx = sd.x + sd.vx * dt; val ny = sd.y + sd.vy * dt
            if (isSolid(nx, sd.y - 0.3f)) sd.vx = -sd.vx * 0.3f else sd.x = nx.coerceIn(0.2f, MAP_W - 0.2f)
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
            if (p.y > WATER || p.x < -2 || p.x > MAP_W + 2) it.remove()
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
            if (isSolid(x, y) || y > WATER || x < 0 || x > MAP_W) return x to y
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
    private fun mx(v: Float) = X(v - camX)      // map -> screen
    private fun my(v: Float) = Y(v - camY)
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val hill = android.graphics.Path()

    override fun drawGame(c: Canvas) {
        // sky, sun, far and near hills (parallax), clouds
        gradientRect(c, X(0f), Y(0f), X(W), Y(H), 0xFF4A90D9.toInt(), 0xFFCFE6F5.toInt())
        fill.color = 0x66FFF59D; c.drawCircle(X(25f - camX * 0.05f), Y(3.5f - camY * 0.05f), 2.2f * s, fill)
        fill.color = 0xFFFFF8E1.toInt(); c.drawCircle(X(25f - camX * 0.05f), Y(3.5f - camY * 0.05f), 1.3f * s, fill)
        drawHills(c, 0.15f, 9f, 2.2f, 0xFF9FB8CC.toInt())
        drawHills(c, 0.35f, 11.5f, 1.6f, 0xFF7FA38A.toInt())
        fill.color = 0xE6FFFFFF.toInt()
        val drift = (System.nanoTime() / 1e9f) * 0.3f
        for (k in 0 until 7) {
            val cx = ((k * 17.3f + drift - camX * 0.25f) % 40f + 40f) % 40f - 4f; val cy = 2.5f + (k % 3) * 1.6f - camY * 0.1f
            c.drawOval(X(cx), Y(cy), X(cx + 3f), Y(cy + 0.9f), fill); c.drawOval(X(cx + 0.8f), Y(cy - 0.45f), X(cx + 2.3f), Y(cy + 0.6f), fill)
        }
        // terrain (only the part in view), then the sea
        terrainBmp?.let {
            val src = Rect((camX * RES).toInt(), (camY * RES).toInt(), ((camX + W) * RES).toInt(), ((camY + H) * RES).toInt())
            c.drawBitmap(it, src, RectF(X(0f), Y(0f), X(W), Y(H)), smooth)
        }
        val wy = my(WATER)
        if (wy < Y(H)) {
            gradientRect(c, X(0f), wy, X(W), Y(H), 0xCC1E88E5.toInt(), 0xEE0D47A1.toInt())
            hill.reset(); val t = System.nanoTime() / 4e8f
            hill.moveTo(X(0f), wy)
            var x = 0f; while (x <= W) { hill.lineTo(X(x), wy + kotlin.math.sin(x * 1.3f + t) * 0.08f * s); x += 0.25f }
            edge.color = 0x99E3F2FD.toInt(); edge.strokeWidth = 0.06f * s; c.drawPath(hill, edge)
        }

        for (cr in crates) {
            val l = mx(cr.x - 0.32f); val t = my(cr.y - 0.32f); val r = mx(cr.x + 0.32f); val b = my(cr.y + 0.32f)
            fill.color = 0x55000000; c.drawRoundRect(l + 0.05f * s, t + 0.06f * s, r + 0.05f * s, b + 0.06f * s, 0.08f * s, 0.08f * s, fill)
            fill.color = if (cr.health) 0xFFF5F5F5.toInt() else 0xFFA1887F.toInt(); c.drawRoundRect(l, t, r, b, 0.08f * s, 0.08f * s, fill)
            fill.color = if (cr.health) 0xFFE53935.toInt() else 0xFFFFD54F.toInt()
            c.drawRect(mx(cr.x - 0.07f), my(cr.y - 0.22f), mx(cr.x + 0.07f), my(cr.y + 0.22f), fill)
            c.drawRect(mx(cr.x - 0.22f), my(cr.y - 0.07f), mx(cr.x + 0.22f), my(cr.y + 0.07f), fill)
        }
        for (sd in soldiers) if (sd.alive) drawSoldier(c, sd)
        for (p in shots) { fill.color = 0xFF263238.toInt(); c.drawCircle(mx(p.x), my(p.y), (if (p.small) 0.1f else 0.17f) * s, fill)
            fill.color = 0x88FFFFFF.toInt(); c.drawCircle(mx(p.x - 0.05f), my(p.y - 0.05f), 0.05f * s, fill) }
        for ((bx, by, t) in booms) {
            val k = (t / 0.4f).coerceIn(0f, 1f)
            fill.color = ((k * 200).toInt() shl 24) or 0xFFC107; c.drawCircle(mx(bx), my(by), (2.4f - t * 3) * s, fill)
            fill.color = ((k * 230).toInt() shl 24) or 0xFFFFFF; c.drawCircle(mx(bx), my(by), (1.2f - t * 1.5f).coerceAtLeast(0.1f) * s, fill)
        }

        if (state != State.PLAY && state != State.PAUSED) return
        val sd = active ?: return
        if (sd.alive && !fired && !lookMode) {   // marker + aim dots + power bar
            val bob = kotlin.math.sin(System.nanoTime() / 1.5e8f) * 0.1f
            fill.color = 0xFFFFFFFF.toInt()
            c.drawPath(android.graphics.Path().apply { moveTo(mx(sd.x - 0.22f), my(sd.y - 2f + bob)); lineTo(mx(sd.x + 0.22f), my(sd.y - 2f + bob)); lineTo(mx(sd.x), my(sd.y - 1.65f + bob)); close() }, fill)
            val (dx, dy) = dirVec(sd, aim)
            for (k in 1..6) { fill.color = if (k == 6) 0xFFFF5252.toInt() else 0xDDFFFFFF.toInt(); c.drawCircle(mx(sd.x + dx * (0.4f + k * 0.38f)), my(sd.y - 0.5f + dy * (0.4f + k * 0.38f)), (if (k == 6) 0.09f else 0.05f) * s, fill) }
            if (charging) {
                fill.color = 0xAA000000.toInt(); c.drawRoundRect(mx(sd.x - 0.85f), my(sd.y + 0.2f), mx(sd.x + 0.85f), my(sd.y + 0.45f), 0.1f * s, 0.1f * s, fill)
                gradientRect(c, mx(sd.x - 0.8f), my(sd.y + 0.24f), mx(sd.x - 0.8f + 1.6f * power / MAX_POWER), my(sd.y + 0.41f), 0xFFFFEB3B.toInt(), 0xFFFF5722.toInt())
            }
        }
        drawHud(c)
    }

    private fun drawHills(c: Canvas, parallax: Float, baseY: Float, amp: Float, color: Int) {
        hill.reset()
        val off = camX * parallax; val yOff = camY * parallax * 0.5f
        hill.moveTo(X(0f), Y(H))
        var x = 0f
        while (x <= W + 0.5f) {
            val wx = x + off
            hill.lineTo(X(x), Y(baseY - yOff - (kotlin.math.sin(wx * 0.23f) * amp + kotlin.math.sin(wx * 0.071f + 1f) * amp * 1.2f)))
            x += 0.5f
        }
        hill.lineTo(X(W), Y(H)); hill.close()
        fill.color = color; c.drawPath(hill, fill)
    }

    private fun drawSoldier(c: Canvas, sd: Soldier) {
        val col = seatColor(sd.team)
        val x = mx(sd.x); val y = my(sd.y)
        fill.color = 0x44000000; c.drawOval(x - 0.3f * s, y - 0.06f * s, x + 0.3f * s, y + 0.06f * s, fill)   // shadow
        fill.color = GameStyle.darken(col, 0.35f); c.drawRoundRect(x - 0.24f * s, y - 0.68f * s, x + 0.24f * s, y, 0.14f * s, 0.14f * s, fill)
        fill.color = col; c.drawRoundRect(x - 0.2f * s, y - 0.64f * s, x + 0.2f * s, y - 0.05f * s, 0.12f * s, 0.12f * s, fill)
        fill.color = 0xFFFFCC80.toInt(); c.drawCircle(x + sd.facing * 0.04f * s, y - 0.72f * s, 0.15f * s, fill)          // face
        fill.color = 0xFF33691E.toInt(); c.drawArc(x - 0.2f * s, y - 0.95f * s, x + 0.2f * s, y - 0.55f * s, 180f, 180f, true, fill)  // helmet
        fill.color = 0xFF111111.toInt(); c.drawCircle(x + sd.facing * 0.09f * s, y - 0.72f * s, 0.035f * s, fill)
        // health tag
        val hp = sd.hp.coerceAtLeast(0)
        text.textSize = 0.28f * s; text.isFakeBoldText = true
        val tw = text.measureText("$hp") / 2 + 0.1f * s
        fill.color = 0xCC000000.toInt(); c.drawRoundRect(x - tw, y - 1.38f * s, x + tw, y - 1.06f * s, 0.1f * s, 0.1f * s, fill)
        text.color = GameStyle.lighten(col, 0.3f); c.drawText("$hp", x, y - 1.13f * s, text); text.isFakeBoldText = false
        if (sd.dmgShow != 0) { text.color = if (sd.dmgShow > 0) 0xFFFF5252.toInt() else 0xFF69F0AE.toInt(); c.drawText(if (sd.dmgShow > 0) "-${sd.dmgShow}" else "+${-sd.dmgShow}", x, y - 1.55f * s, text) }
        text.color = GameStyle.TEXT_DIM
    }

    private fun drawHud(c: Canvas) {
        panel(c, X(0.3f), Y(0.25f), X(W - 0.3f), Y(1.35f), 0.25f * s)
        glossyCircle(c, X(0.9f), Y(0.8f), 0.28f * s, seatColor(turn))
        text.textAlign = Paint.Align.LEFT; text.textSize = 0.45f * s; text.color = GameStyle.TEXT; text.isFakeBoldText = true
        c.drawText(seatName(turn), X(1.4f), Y(0.97f), text); text.isFakeBoldText = false
        text.color = if (fired) 0xFFFFB74D.toInt() else GameStyle.TEXT
        c.drawText(if (lookMode) "Looking around" else if (fired) "Take cover!" else "${turnT.toInt()}s", X(5.2f), Y(0.97f), text)
        text.textAlign = Paint.Align.CENTER; text.color = GameStyle.TEXT
        val a = ammo[turn][weapon.ordinal]
        c.drawText("◀  ${weapon.label}${if (a > 0) "  ×$a" else ""}  ▶", X(13f), Y(0.97f), text)
        // wind gauge
        text.textAlign = Paint.Align.LEFT; text.textSize = 0.36f * s; text.color = GameStyle.TEXT_DIM
        c.drawText("WIND", X(17.4f), Y(0.95f), text)
        fill.color = 0x55FFFFFF; c.drawRoundRect(X(18.6f), Y(0.65f), X(22.6f), Y(0.95f), 0.15f * s, 0.15f * s, fill)
        fill.color = 0xFF81D4FA.toInt()
        val wl = 20.6f; val wr = 20.6f + wind / 4f * 2f
        c.drawRoundRect(X(min(wl, wr)), Y(0.68f), X(max(wl, wr)), Y(0.92f), 0.12f * s, 0.12f * s, fill)
        text.textAlign = Paint.Align.CENTER
        // team health bars
        for (t in 0 until seats) {
            val total = soldiers.filter { it.team == t && it.alive }.sumOf { it.hp.coerceAtLeast(0) }
            val bx = 0.6f + t * 2.6f
            fill.color = 0x66000000; c.drawRoundRect(X(bx), Y(17.25f), X(bx + 2.3f), Y(17.6f), 0.15f * s, 0.15f * s, fill)
            fill.color = seatColor(t); c.drawRoundRect(X(bx), Y(17.25f), X(bx + 2.3f * min(1f, total / (HP * SOLDIERS.toFloat()))), Y(17.6f), 0.15f * s, 0.15f * s, fill)
        }
        drawMinimap(c)
        if (lookMode || isComputer(turn)) {} else drawHintsAt(c, if (fired) emptyList() else listOf("A" to "Hold to fire", "B" to "Jump", "X" to "Look around"))
        if (lookMode) drawHintsAt(c, listOf("✛" to "Scroll the map", "A" to "Back to your soldier"))
        if (bannerT > 0) { title.textSize = 1.1f * s; c.drawText(banner, X(W / 2), Y(5f), title) }
    }

    /** The whole battlefield in the top-right corner, with soldiers and the current view. */
    private fun drawMinimap(c: Canvas) {
        val l = 24.4f; val t = 1.6f; val w = 7.2f; val h = w * MAP_H / MAP_W
        panel(c, X(l - 0.15f), Y(t - 0.15f), X(l + w + 0.15f), Y(t + h + 0.15f), 0.18f * s, 0xCC10161F.toInt())
        gradientRect(c, X(l), Y(t), X(l + w), Y(t + h), 0xFF4A90D9.toInt(), 0xFFCFE6F5.toInt())
        terrainBmp?.let { c.drawBitmap(it, Rect(0, 0, TW, TH), RectF(X(l), Y(t), X(l + w), Y(t + h)), smooth) }
        fill.color = 0xCC1E88E5.toInt(); c.drawRect(X(l), Y(t + WATER / MAP_H * h), X(l + w), Y(t + h), fill)
        val k = w / MAP_W
        for (sd in soldiers) if (sd.alive) { fill.color = seatColor(sd.team); c.drawCircle(X(l + sd.x * k), Y(t + (sd.y - 0.4f) * k), (if (sd === active) 0.13f else 0.08f) * s, fill) }
        edge.color = 0xFFFFFFFF.toInt(); edge.strokeWidth = 0.04f * s
        c.drawRect(X(l + camX * k), Y(t + camY * k), X(l + (camX + W) * k), Y(t + (camY + H) * k), edge)
    }

    private fun drawHintsAt(c: Canvas, hints: List<Pair<String, String>>) = drawHints(c, 8.35f, hints)
}
