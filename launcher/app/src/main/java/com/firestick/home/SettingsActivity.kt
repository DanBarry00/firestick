package com.firestick.home

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class SettingsActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(60), dp(30), dp(60), dp(60)) }
        setContentView(ScrollView(this).apply { background = screenBackground(); isVerticalScrollBarEnabled = false; addView(list) })
        render()
    }

    private fun render(focusTag: String? = null) {
        list.removeAllViews()
        heading("Settings", 34f)

        // ---- Apps ----
        heading("Home screen apps", 22f)
        note("★ Pin puts an app on the small bar under the slideshow (up to 6). ▲ ▼ change the order of All apps.")
        val tiles = prefs.tiles
        val pinned = prefs.pinned
        tiles.forEachIndexed { i, t ->
            val row = LinearLayout(this).apply {   // one card per app
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(6), dp(10), dp(6)); background = rounded(0x14FFFFFF, dpf(14f))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            row.addView(TextView(this).apply {
                text = "${i + 1}.  ${t.label}" + (if (t.id in pinned) "  ★" else "") + if (!t.isAvailable(this@SettingsActivity)) "   (not installed)" else ""
                textSize = 19f; setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button(if (t.id in pinned) "Unpin" else "★ Pin", "pin$i") {
                if (t.id in pinned) prefs.pinned = pinned - t.id
                else if (pinned.size >= 6) { toast(this, "The bar holds 6 apps. Unpin one first."); return@button }
                else prefs.pinned = pinned + t.id
                render("pin$i")
            })
            row.addView(button("▲", "up$i", enabled = i > 0) { move(i, -1) })
            row.addView(button("▼", "down$i", enabled = i < tiles.lastIndex) { move(i, +1) })
            row.addView(button("Remove", "rm$i") {
                confirm("Remove ${t.label} from the home screen?") {
                    prefs.tiles = tiles.filterIndexed { j, _ -> j != i }; prefs.pinned = prefs.pinned - t.id; render("rm${i.coerceAtMost(tiles.size - 2)}")
                }
            })
            list.addView(row)
        }
        list.addView(rowOf(
            button("+ Add an app", "add") { addAppDialog() },
            button("Reset to default apps", "reset") { confirm("Put back the original app list and order?") { prefs.tiles = Tile.DEFAULTS; prefs.pinned = Tile.DEFAULT_PINNED; render("reset") } },
        ))

        // ---- Games menu ----
        heading("Games menu", 22f)
        note("Add games (or any app) you've installed from the Appstore so they show up on the Games screen.")
        val gameApps = prefs.gameApps
        gameApps.forEachIndexed { i, t ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(6), dp(10), dp(6)); background = rounded(0x14FFFFFF, dpf(14f))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            row.addView(TextView(this).apply { text = t.label; textSize = 19f; setTextColor(Color.WHITE) }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(button("Remove", "grm$i") {
                prefs.gameApps = gameApps.filterIndexed { j, _ -> j != i }; render(if (gameApps.size > 1) "grm${i.coerceAtMost(gameApps.size - 2)}" else "gadd")
            })
            list.addView(row)
        }
        list.addView(rowOf(button("+ Add an app to Games", "gadd") { addGameAppDialog(this) { render("gadd") } }))

        // ---- Photos ----
        heading("Photo slideshow", 22f)
        note(if (prefs.albumUrl.isEmpty()) "No album connected." else "Album: ${prefs.albumUrl}\n${prefs.photoCache.size} photos")
        note("In Google Photos (on your phone), open an album, tap Share → Create link, and enter that link here.\n" +
             "Typing a link with the remote is slow, so you can also send it from the PC: scripts/set-album.sh <link>")
        list.addView(rowOf(
            button(if (prefs.albumUrl.isEmpty()) "Connect album" else "Change album", "album") { albumDialog() },
            button("Reload photos", "reload", enabled = prefs.albumUrl.isNotEmpty()) {
                prefs.photoCache = emptyList(); prefs.albumUrl = prefs.albumUrl; toast(this, "Photos will reload on the home screen"); render("reload")
            },
            button("Change every ${prefs.slideSeconds}s", "speed") {
                val opts = listOf(5, 10, 20, 30, 60)
                prefs.slideSeconds = opts[(opts.indexOf(prefs.slideSeconds) + 1) % opts.size]; render("speed")
            },
            button(if (prefs.shuffle) "Shuffle: on" else "Shuffle: off", "shuffle") { prefs.shuffle = !prefs.shuffle; render("shuffle") },
            button("Disconnect", "unalbum", enabled = prefs.albumUrl.isNotEmpty()) { prefs.albumUrl = ""; render("album") },
        ))

        // ---- System ----
        heading("Fire TV", 22f)
        list.addView(rowOf(
            button("Fire TV settings", "sys") { startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            button("Bluetooth & controllers", "bt") {
                try { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (e: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
            },
        ))

        (focusTag?.let { list.findViewWithTag<View>(it) } ?: list.findViewWithTag("pin0"))?.requestFocus()
    }

    private fun move(i: Int, d: Int) {
        val l = prefs.tiles.toMutableList()
        val j = i + d
        if (j !in l.indices) return
        l.add(j, l.removeAt(i)); prefs.tiles = l
        render(if (d < 0) (if (j > 0) "up$j" else "down$j") else (if (j < l.lastIndex) "down$j" else "up$j"))
    }

    private fun addAppDialog() {
        val present = prefs.tiles.flatMap { it.packages }.toSet()
        val launchables = installedLaunchables(this, exclude = present)
        val extras = buildList {
            Tile.DEFAULTS.filter { d -> d.kind == "app" && prefs.tiles.none { it.id == d.id } }.forEach { add(it) }
        }
        val labels = extras.map { it.label + if (it.isAvailable(this)) "" else "  (not installed)" } + launchables.map { it.second }
        if (labels.isEmpty()) { toast(this, "Every installed app is already on the home screen"); return }
        AlertDialog.Builder(this).setTitle("Add to home screen")
            .setItems(labels.toTypedArray()) { _, which ->
                val newTile = if (which < extras.size) extras[which] else launchables[which - extras.size].let { (pkg, label) ->
                    Tile("app:$pkg", label, packages = listOf(pkg))
                }
                val l = prefs.tiles.toMutableList()
                l.add(newTile); prefs.tiles = l
                toast(this, "Added ${newTile.label}")
                render("add")
            }.show()
    }

    private fun albumDialog() {
        val input = EditText(this).apply {
            setText(prefs.albumUrl.ifEmpty { "https://photos.app.goo.gl/" }); setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI; setSingleLine()
        }
        AlertDialog.Builder(this).setTitle("Google Photos shared album link").setView(input)
            .setPositiveButton("Save") { _, _ ->
                val url = input.text.toString().trim()
                if (url.startsWith("https://photos.app.goo.gl/") || url.startsWith("https://photos.google.com/")) {
                    prefs.albumUrl = url; toast(this, "Album saved. Photos will load on the home screen."); render("album")
                } else toast(this, "That doesn't look like a Google Photos album link")
            }.setNegativeButton("Cancel", null).show()
    }

    // ---- tiny view helpers ----
    private fun heading(s: String, size: Float) = list.addView(TextView(this).apply {
        text = s; textSize = size; typeface = Typeface.create("sans-serif-black", Typeface.NORMAL); letterSpacing = 0.02f
        setTextColor(if (size > 30f) Color.WHITE else 0xFF4FC3F7.toInt()); setPadding(0, dp(if (size > 30f) 10 else 26), 0, dp(8))
    })
    private fun note(s: String) = list.addView(TextView(this).apply { text = s; textSize = 15f; setTextColor(0xFF9AA8B6.toInt()); setPadding(0, 0, 0, dp(10)); setLineSpacing(0f, 1.15f) })
    private fun rowOf(vararg v: View) = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, 0); v.forEach { addView(it) } }
    private fun button(label: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) = pillButton(label, onClick).apply {
        this.tag = tag; isEnabled = enabled; isFocusable = enabled
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10); topMargin = dp(4); bottomMargin = dp(4) }
    }
    private fun confirm(msg: String, yes: () -> Unit) =
        AlertDialog.Builder(this).setMessage(msg).setPositiveButton("Yes") { _, _ -> yes() }.setNegativeButton("No", null).show()
}

/** Pick an installed app and add it to the Games screen. Shared by the Games screen and Settings. */
fun addGameAppDialog(act: Activity, done: () -> Unit) {
    val prefs = Prefs(act)
    val have = prefs.gameApps.flatMap { it.packages }.toSet()
    val apps = installedLaunchables(act, exclude = have)
    if (apps.isEmpty()) { toast(act, "Every installed app is already on the Games screen"); return }
    AlertDialog.Builder(act).setTitle("Add to the Games screen")
        .setItems(apps.map { it.second }.toTypedArray()) { _, which ->
            val (pkg, label) = apps[which]
            prefs.gameApps = prefs.gameApps + Tile("app:$pkg", label, packages = listOf(pkg))
            toast(act, "Added $label to Games"); done()
        }.show()
}
