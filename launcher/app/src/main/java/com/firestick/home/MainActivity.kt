package com.firestick.home

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var scroll: ScrollView
    private lateinit var bar: LinearLayout
    private lateinit var pinnedRow: LinearLayout
    private lateinit var appsSection: LinearLayout
    private lateinit var grid: GridLayout
    private lateinit var homeButton: View
    private lateinit var slideshow: SlideshowView
    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var photoMsg: TextView
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var loadedAlbum: String? = null

    private val COLUMNS = 4

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = java.lang.ref.WeakReference(this)
        prefs = Prefs(this)
        val screenH = resources.displayMetrics.heightPixels
        val barH = dp(118)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // ---- Photo slideshow: fills the screen above the menu bar ----
        val banner = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1A237E.toInt(), 0xFF004D40.toInt()))
        }
        slideshow = SlideshowView(this)
        banner.addView(slideshow, FrameLayout.LayoutParams(-1, -1))
        // dark fade at the bottom so the clock is readable on any photo and the bar blends in
        banner.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xFF0E1116.toInt(), 0x990E1116.toInt(), 0x00000000))
        }, FrameLayout.LayoutParams(-1, dp(130), Gravity.BOTTOM))
        val clockBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(48), 0, 0, dp(10)) }
        clock = TextView(this).apply { textSize = 44f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
        date = TextView(this).apply { textSize = 18f; setTextColor(0xDDFFFFFF.toInt()) }
        clock.setShadowLayer(14f, 0f, 3f, 0xAA000000.toInt()); date.setShadowLayer(10f, 0f, 2f, 0xAA000000.toInt())   // readable on bright photos
        clockBox.addView(clock); clockBox.addView(date)
        banner.addView(clockBox, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
        photoMsg = TextView(this).apply {
            textSize = 16f; setTextColor(0xDDFFFFFF.toInt()); gravity = Gravity.END
            setPadding(0, 0, dp(48), dp(14)); visibility = View.GONE
        }
        banner.addView(photoMsg, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
        slideshow.onStatus = { msg -> if (prefs.albumUrl.isNotEmpty()) showPhotoMsg(msg) }
        root.addView(banner, LinearLayout.LayoutParams(-1, screenH - barH))

        // ---- Menu bar: fixed buttons on the left, pinned apps after them ----
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(32), 0, dp(20), dp(8)); clipChildren = false; clipToPadding = false
            setBackgroundColor(0xFF0E1116.toInt())
        }
        bar.addView(barButton("settings", "Settings") { startActivity(Intent(this, SettingsActivity::class.java)) })
        homeButton = barButton("home", "Home") { scroll.smoothScrollTo(0, 0) }
        bar.addView(homeButton)
        bar.addView(barButton("games", "Games") { startActivity(Intent(this, GamesActivity::class.java)) })
        bar.addView(barButton("mirror", "Screen Share") { openScreenShare() })
        bar.addView(barButton("firehome", "Fire TV Home") { openFireHome() })
        bar.addView(View(this).apply { setBackgroundColor(0x44FFFFFF) }, LinearLayout.LayoutParams(dp(2), dp(48)).apply { setMargins(dp(14), 0, dp(14), dp(14)) })
        pinnedRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
        bar.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false
            addView(pinnedRow)
        }, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(bar, LinearLayout.LayoutParams(-1, barH))

        // ---- All apps (scroll down to see) ----
        appsSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        appsSection.addView(TextView(this).apply {
            text = "All apps"; textSize = 22f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(48), dp(20), 0, 0)
        })
        grid = GridLayout(this).apply {
            columnCount = COLUMNS
            setPadding(dp(30), dp(4), dp(30), dp(40))
            clipChildren = false; clipToPadding = false
        }
        val gridWrap = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        gridWrap.addView(grid, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL))
        appsSection.addView(gridWrap)
        appsSection.minimumHeight = screenH
        root.addView(appsSection)

        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; isFillViewport = true
            clipChildren = false
            addView(root)
        }
        setContentView(scroll)

        // Safety net: if focus lands in the other section some other way, cross-fade to it.
        scroll.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            if (now == null || fading) return@addOnGlobalFocusChangeListener
            when {
                isInside(now, bar) && scroll.scrollY != 0 -> fadeTo(0, now)
                isInside(now, grid) && scroll.scrollY < appsSection.top -> fadeTo(appsSection.top, now)
            }
        }
        homeButton.requestFocus()
    }

    private fun isInside(v: View, parent: View): Boolean {
        var p: Any? = v
        while (p is View) { if (p === parent) return true; p = p.parent }
        return false
    }

    /** A small round icon button; its name shows underneath while it has focus. */
    private fun barButton(icon: String, label: String, onClick: () -> Unit): View {
        val circle = FrameLayout(this).apply { background = rounded(0x22FFFFFF, dpf(30f)) }
        val iv = IconView(this, icon)
        circle.addView(iv, FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER))
        val name = TextView(this).apply {
            text = label; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            visibility = View.INVISIBLE; maxLines = 1
        }
        return LinearLayout(this).apply {
            tag = "bar:$icon"
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true; isClickable = true; clipChildren = false
            addView(circle, LinearLayout.LayoutParams(dp(60), dp(60)))
            addView(name, LinearLayout.LayoutParams(dp(110), -2).apply { topMargin = dp(4) })
            setOnClickListener { onClick() }
            setOnFocusChangeListener { _, has ->
                circle.background = rounded(if (has) Color.WHITE else 0x22FFFFFF, dpf(30f))
                iv.tint = if (has) 0xFF0E1116.toInt() else Color.WHITE
                name.visibility = if (has) View.VISIBLE else View.INVISIBLE
                circle.animate().scaleX(if (has) 1.12f else 1f).scaleY(if (has) 1.12f else 1f).setDuration(120).start()
            }
            layoutParams = LinearLayout.LayoutParams(dp(68), -2).apply { topMargin = dp(18) }
        }
    }

    private fun openScreenShare() {
        try {
            startActivity(Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.amazon.cast.sink", "com.amazon.cast.sink.DisplayMirroringSinkActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { toast(this, "Screen Share isn't available on this Fire TV") }
    }

    /** Amazon's own home screen. The redirect leaves it alone until our home opens again (Home button). */
    private fun openFireHome() {
        HomeRedirectService.fireHomeMode = true
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(HomeRedirectService.AMAZON_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) { HomeRedirectService.fireHomeMode = false; toast(this, "Couldn't open the Fire TV home screen") }
    }

    override fun onResume() {
        super.onResume()
        HomeRedirectService.fireHomeMode = false
        ensureHomeRedirectEnabled(this)
        buildPinned()
        buildGrid()
        tickClock()
        slideshow.intervalMs = prefs.slideSeconds * 1000L
        loadAlbum()
        slideshow.start()
        Thread { Daemon.check() }.start()
        HomeRedirectService.instance?.hideCover()
    }

    override fun onPause() {
        // Snapshot of the top of the home screen, shown as a cover while Fire OS delays our return.
        if (scroll.scrollY == 0) try {
            val v = window.decorView
            if (v.width > 0) HomeRedirectService.snapshot = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.RGB_565).also { v.draw(Canvas(it)) }
        } catch (e: Throwable) { }
        super.onPause()
        slideshow.stop()
        main.removeCallbacksAndMessages(null)
    }

    /** Home pressed while we're already showing: back to the slideshow, cursor on Home. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // One Home press can reach us twice (the helper re-opens us ~0.5 s later in case Amazon's screen
        // landed on top). Only reset the cursor for the first, so a quick move after Home isn't undone.
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastHomeReset < REPEAT_HOME_MS) return
        lastHomeReset = now
        scroll.animate().cancel(); scroll.alpha = 1f; fading = false
        goTop(fade = false)
    }
    private var lastHomeReset = 0L

    // Back on the home screen does nothing (it's home), instead of exiting to Amazon's launcher.
    override fun onBackPressed() = goTop()

    private fun goTop(fade: Boolean = true) {
        if (fade && scroll.scrollY != 0) fadeTo(0, homeButton) else { scroll.scrollTo(0, 0); homeButton.requestFocus() }
    }

    private var fading = false

    /** For scripts/smoke.sh (via the adb-only STATE broadcast): what's on screen and where the cursor is. */
    fun debugState(): String {
        val section = if (scroll.scrollY == 0) "slideshow" else if (scroll.scrollY >= appsSection.top) "apps" else "between"
        return "focus=${currentFocus?.tag} section=$section fading=$fading pinned=${pinnedRow.childCount} apps=${grid.childCount}"
    }

    companion object {
        @Volatile var current: java.lang.ref.WeakReference<MainActivity>? = null
        /** Home arrivals closer together than this count as the same press. */
        const val REPEAT_HOME_MS = 1200L
    }

    /** Fade out, jump to [y] with [focus] focused, fade back in (instead of scrolling past the slideshow). */
    private fun fadeTo(y: Int, focus: View) {
        fading = true
        scroll.animate().cancel()
        scroll.animate().alpha(0f).setDuration(150).withEndAction {
            scroll.scrollTo(0, y)
            focus.requestFocus()
            scroll.scrollTo(0, y)   // requestFocus may have nudged the scroll; pin it
            scroll.animate().alpha(1f).setDuration(220).withEndAction { fading = false }.start()
        }.start()
    }

    /** D-pad between the menu bar and the All apps page cross-fades instead of scrolling. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (fading) return true   // ignore input mid-fade
        if (e.action == KeyEvent.ACTION_DOWN) {
            val f = currentFocus
            if (f != null && e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && isInside(f, bar) && grid.childCount > 0) {
                fadeTo(appsSection.top, grid.getChildAt(0)); return true
            }
            if (f != null && e.keyCode == KeyEvent.KEYCODE_DPAD_UP && isInside(f, grid) &&
                (0 until minOf(COLUMNS, grid.childCount)).any { isInside(f, grid.getChildAt(it)) }) {
                fadeTo(0, homeButton); return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Menu button (≡) opens our settings.
        if (keyCode == KeyEvent.KEYCODE_MENU) { startActivity(Intent(this, SettingsActivity::class.java)); return true }
        return super.onKeyDown(keyCode, event)
    }

    private fun buildPinned() {
        val focused = (0 until pinnedRow.childCount).firstOrNull { pinnedRow.getChildAt(it).hasFocus() }
        pinnedRow.removeAllViews()
        val tiles = prefs.tiles.associateBy { it.id }
        for (t in prefs.pinned.mapNotNull { tiles[it] }.take(6)) {
            val (art, isBanner) = t.artwork(this)
            pinnedRow.addView(makeTile(t.label, t.color, art, isBanner && art != null, null,
                dimmed = !t.isAvailable(this), w = dp(118), h = dp(66), labelSize = 13f, margin = 8) { t.launch(this) }
                .apply { tag = "pin:${t.id}" })
        }
        focused?.let { (pinnedRow.getChildAt(it) ?: pinnedRow.getChildAt(pinnedRow.childCount - 1))?.requestFocus() }
    }

    private fun buildGrid() {
        val focusedIndex = (0 until grid.childCount).firstOrNull { grid.getChildAt(it).hasFocus() }
        grid.removeAllViews()
        val tileW = (resources.displayMetrics.widthPixels - dp(60) - COLUMNS * dp(24)) / COLUMNS
        val tileH = tileW * 9 / 16
        for (t in prefs.tiles) {
            val (art, isBanner) = t.artwork(this)
            grid.addView(makeTile(t.label, t.color, art, isBanner && art != null, null,
                dimmed = !t.isAvailable(this), w = tileW, h = tileH) { t.launch(this) }
                .apply { tag = "app:${t.id}" })
        }
        focusedIndex?.let { (grid.getChildAt(it.coerceAtMost(grid.childCount - 1)))?.requestFocus() }
    }

    private fun tickClock() {
        val now = Date()
        clock.text = SimpleDateFormat("h:mm", Locale.getDefault()).format(now)
        date.text = SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(now)
        main.postDelayed({ tickClock() }, 60_000L - System.currentTimeMillis() % 60_000L + 50)
    }

    private fun showPhotoMsg(msg: String?) {
        photoMsg.text = msg ?: ""
        photoMsg.visibility = if (msg == null) View.GONE else View.VISIBLE
    }

    private fun loadAlbum() {
        val album = prefs.albumUrl
        if (album.isEmpty()) {
            showPhotoMsg("Add a Google Photos album in Settings ⚙")
            slideshow.setPhotos(emptyList(), false); loadedAlbum = null
            return
        }
        val cached = prefs.photoCache
        if (cached.isNotEmpty() && loadedAlbum != album) { slideshow.setPhotos(cached, prefs.shuffle); loadedAlbum = album; showPhotoMsg(null) }
        // Re-read the album at most every 6 hours so newly added photos show up.
        val stale = System.currentTimeMillis() - prefs.photoCacheTime > 6 * 3600_000L
        if (cached.isEmpty() || stale) {
            if (cached.isEmpty()) showPhotoMsg("Loading photos…")
            io.execute {
                val result = try { Result.success(GooglePhotos.fetchPhotoUrls(album)) } catch (e: Exception) { Result.failure(e) }
                main.post {
                    result.onSuccess { urls ->
                        if (urls.isEmpty()) { if (cached.isEmpty()) showPhotoMsg("No photos found. Is the album link shared?"); return@onSuccess }
                        val changed = urls.toSet() != cached.toSet()
                        prefs.photoCache = urls
                        if (changed || loadedAlbum != album) { slideshow.setPhotos(urls, prefs.shuffle); loadedAlbum = album }
                        showPhotoMsg(null)
                    }.onFailure {
                        if (cached.isEmpty()) showPhotoMsg("Couldn't reach Google Photos. Retrying…")
                        main.postDelayed({ loadAlbum() }, 90_000L)   // keep trying while the home screen is open
                    }
                }
            }
        }
    }
}
