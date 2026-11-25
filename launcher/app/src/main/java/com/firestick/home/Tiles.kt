package com.firestick.home

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.net.Uri
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

/**
 * One tile on the home screen.
 *  kind = "app"      -> launches the first installed package in [packages] (or [component] if given)
 *  kind = "games"    -> our built-in games folder
 *  kind = "settings" -> our settings page
 */
data class Tile(
    val id: String,
    val label: String,
    val kind: String = "app",
    val packages: List<String> = emptyList(),
    val component: String? = null,
    val color: Int = 0xFF263238.toInt(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("label", label); put("kind", kind)
        put("packages", JSONArray(packages)); component?.let { put("component", it) }
        put("color", color)
    }

    /** Installed package for this tile, or null. */
    fun installedPackage(ctx: Context): String? {
        val pm = ctx.packageManager
        return packages.firstOrNull { p ->
            try { pm.getApplicationInfo(p, 0).enabled } catch (e: Exception) { false }
        }
    }

    fun isAvailable(ctx: Context) = kind != "app" || installedPackage(ctx) != null

    /** Banner (wide TV artwork) if the app has one, else its icon; null for built-ins. */
    fun artwork(ctx: Context): Pair<Drawable?, Boolean> {
        val pkg = installedPackage(ctx) ?: return null to false
        val pm = ctx.packageManager
        return try {
            val info = pm.getApplicationInfo(pkg, 0)
            val banner = pm.getApplicationBanner(info)
                ?: pm.getLeanbackLaunchIntentForPackage(pkg)?.let { pm.getActivityBanner(it) }
            if (banner != null) banner to true else pm.getApplicationIcon(info) to false
        } catch (e: Exception) { null to false }
    }

    fun launch(ctx: Context) {
        when (kind) {
            "games" -> ctx.startActivity(Intent(ctx, GamesActivity::class.java))
            "settings" -> ctx.startActivity(Intent(ctx, SettingsActivity::class.java))
            else -> {
                val pkg = installedPackage(ctx)
                if (pkg == null) { openStore(ctx); return }
                val pm = ctx.packageManager
                val intent = component?.takeIf { it.startsWith("$pkg/") }?.let {
                    Intent(Intent.ACTION_MAIN).setComponent(ComponentName.unflattenFromString(it))
                } ?: pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
                if (intent == null) { toast(ctx, "$label can't be opened"); return }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { ctx.startActivity(intent) } catch (e: Exception) { toast(ctx, "$label can't be opened") }
            }
        }
    }

    private fun openStore(ctx: Context) {
        val pkg = packages.firstOrNull() ?: return
        if (pkg in SIDELOAD_ONLY) {
            toast(ctx, "$label isn't installed yet. It has to be installed from the PC (scripts/install-apk.sh).")
            return
        }
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("amzn://apps/android?p=$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            toast(ctx, "$label isn't installed. Search for it in the Appstore.")
        }
    }

    companion object {
        fun fromJson(o: JSONObject) = Tile(
            id = o.getString("id"), label = o.getString("label"), kind = o.optString("kind", "app"),
            packages = o.optJSONArray("packages")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
            component = o.optString("component").ifEmpty { null },
            color = o.optInt("color", 0xFF263238.toInt()),
        )


        const val SMARTTUBE = "org.smarttube.stable"
        val SIDELOAD_ONLY = setOf(SMARTTUBE)

        /** Kinds that now live in the menu bar instead of the app grid (may still be in saved lists). */
        fun isBarItem(t: Tile) = t.kind != "app" || t.id == "mirror"

        val DEFAULTS = listOf(
            Tile("netflix", "Netflix", packages = listOf("com.netflix.ninja"), color = 0xFF141414.toInt()),
            // SmartTube = YouTube without ads; falls back to the official app if SmartTube isn't installed.
            Tile("youtube", "YouTube", packages = listOf(SMARTTUBE, "com.teamsmart.videomanager.tv", "com.liskovsoft.smarttubetv.beta", "com.amazon.firetv.youtube"), color = 0xFFCC0000.toInt()),
            Tile("disney", "Disney+", packages = listOf("com.disney.disneyplus"), color = 0xFF0E1A5C.toInt()),
            Tile("hulu", "Hulu", packages = listOf("com.hulu.plus"), color = 0xFF1CE783.toInt()),
            Tile("paramount", "Paramount+", packages = listOf("com.cbs.ott"), color = 0xFF0064FF.toInt()),
            Tile("hbomax", "HBO Max", packages = listOf("com.wbd.stream", "com.hbo.hbonow"), color = 0xFF002BE7.toInt()),
            Tile("peacock", "Peacock", packages = listOf("com.peacock.peacockfiretv", "com.peacocktv.peacockandroid"), color = 0xFF000000.toInt()),
            Tile("appletv", "Apple TV", packages = listOf("com.apple.atve.amazon.appletv"), color = 0xFF000000.toInt()),
            Tile("prime", "Prime Video", packages = listOf("com.amazon.avod", "com.amazon.firebat"),
                component = "com.amazon.avod/com.amazon.avod.client.activity.FireTvHomeScreenActivity", color = 0xFF00A8E1.toInt()),
            Tile("spotify", "Spotify", packages = listOf("com.spotify.tv.android"), color = 0xFF1DB954.toInt()),
            Tile("steamlink", "Steam Link", packages = listOf("com.valvesoftware.steamlink"), color = 0xFF171A21.toInt()),
            Tile("youtube_official", "YouTube (official)", packages = listOf("com.amazon.firetv.youtube"), color = 0xFF8B0000.toInt()),
            Tile("amazonmusic", "Amazon Music", packages = listOf("com.amazon.bueller.music"), color = 0xFF25D1DA.toInt()),
        )
        val DEFAULT_PINNED = listOf("netflix", "youtube", "disney", "hulu")
    }
}

/** Installed apps that can be opened from a home screen (TV or phone launcher entry), as (package, label), sorted by label. */
fun installedLaunchables(ctx: Context, exclude: Set<String> = emptySet()): List<Pair<String, String>> {
    val pm = ctx.packageManager
    return (pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0) +
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0))
        .map { it.activityInfo.packageName }.distinct()
        .filter { it != ctx.packageName && it !in exclude }
        .map { it to (try { pm.getApplicationLabel(pm.getApplicationInfo(it, 0)).toString() } catch (e: Exception) { it }) }
        .sortedBy { it.second.lowercase() }
}

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()

/** Persistent settings: tile order, photo album, slideshow speed. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("home", Context.MODE_PRIVATE)

    var tiles: List<Tile>
        get() = sp.getString("tiles", null)?.let { s ->
            try { JSONArray(s).let { a -> List(a.length()) { Tile.fromJson(a.getJSONObject(it)) } } } catch (e: Exception) { null }
        }?.filterNot { Tile.isBarItem(it) } ?: Tile.DEFAULTS
        set(v) { sp.edit().putString("tiles", JSONArray(v.map { it.toJson() }).toString()).apply() }

    /** Installed apps the user added to the Games screen (after the built-in games). */
    var gameApps: List<Tile>
        get() = sp.getString("gameApps", null)?.let { s ->
            try { JSONArray(s).let { a -> List(a.length()) { Tile.fromJson(a.getJSONObject(it)) } } } catch (e: Exception) { null }
        } ?: emptyList()
        set(v) { sp.edit().putString("gameApps", JSONArray(v.map { it.toJson() }).toString()).apply() }

    /** Tile ids shown small in the menu bar under the slideshow. */
    var pinned: List<String>
        get() = sp.getString("pinned", null)?.split(',')?.filter { it.isNotBlank() } ?: Tile.DEFAULT_PINNED
        set(v) { sp.edit().putString("pinned", v.joinToString(",")).apply() }

    var albumUrl: String
        get() = sp.getString("albumUrl", "") ?: ""
        set(v) { sp.edit().putString("albumUrl", v.trim()).putString("photoCache", "").apply() }

    /** Cached photo URLs from the album (newline separated). */
    var photoCache: List<String>
        get() = (sp.getString("photoCache", "") ?: "").split('\n').filter { it.isNotBlank() }
        set(v) { sp.edit().putString("photoCache", v.joinToString("\n")).putLong("photoCacheTime", System.currentTimeMillis()).apply() }

    val photoCacheTime: Long get() = sp.getLong("photoCacheTime", 0)

    var slideSeconds: Int
        get() = sp.getInt("slideSeconds", 10)
        set(v) { sp.edit().putInt("slideSeconds", v).apply() }

    var shuffle: Boolean
        get() = sp.getBoolean("shuffle", true)
        set(v) { sp.edit().putBoolean("shuffle", v).apply() }
}
