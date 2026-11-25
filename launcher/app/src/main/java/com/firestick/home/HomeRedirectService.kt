package com.firestick.home

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.ImageView
import kotlin.concurrent.thread

/**
 * Keeps our home screen in front:
 *  - Amazon's home screen appears (Home button, app exit, boot) -> open ours on top of it.
 *  - Controller square button (BUTTON_Y) -> our home; centre button (BUTTON_MODE) does nothing.
 *    In Steam Link both pass through to Steam.
 * The remote's Home key never reaches accessibility services on Fire OS 7.7. [ShellDaemon] (if the PC
 * started it since the last reboot) brings us back instantly; otherwise a snapshot cover hides the delay.
 */
class HomeRedirectService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var foreground: String? = null

    private var cover: View? = null
    private val hideCoverLater = Runnable { hideCover() }

    override fun onServiceConnected() {
        instance = this
        thread { Daemon.check() }
    }

    override fun onDestroy() { instance = null; hideCover(); super.onDestroy() }

    /**
     * Without the shell helper, Fire OS holds our screen back ~5 s after Home. Overlay windows aren't
     * held back, so cover Amazon's home with a snapshot of ours until MainActivity resumes.
     */
    private fun showCover() {
        if (cover != null) return
        val v = ImageView(this).apply {
            setBackgroundColor(0xFF0E1116.toInt()); scaleType = ImageView.ScaleType.FIT_XY
            snapshot?.let { setImageBitmap(it) }
            isFocusable = true; isFocusableInTouchMode = true
            setOnKeyListener { _, _, _ -> true }   // swallow keys so they don't reach Amazon's screen underneath
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.OPAQUE)
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).addView(v, lp); cover = v; v.requestFocus() } catch (e: Exception) { return }
        main.postDelayed(hideCoverLater, 8000)  // never leave it up if something goes wrong
    }

    fun hideCover() {
        main.post {
            main.removeCallbacks(hideCoverLater)
            cover?.let { try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) } catch (e: Exception) { } }
            cover = null
        }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg in TRANSIENT) return   // toasts, volume bar, etc. aren't "the app on screen"
        foreground = pkg
        if (pkg != AMAZON_HOME) {
            // Without the daemon, Home can't be told apart from "user is browsing Amazon's home",
            // so Fire-home mode ends as soon as the user opens something else.
            if (fireHomeMode && !Daemon.running && pkg != packageName) fireHomeMode = false
            return
        }
        val cls = e.className?.toString() ?: return
        // Only the main home screen. Amazon's other launcher screens (long-press-Home menu, app lists,
        // profile picker) are left alone.
        if (!cls.contains("HomeActivity")) return
        if (fireHomeMode) return
        goHome(viaDaemon = true)
    }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_BUTTON_Y && e.keyCode != KeyEvent.KEYCODE_BUTTON_MODE) return false
        // In Steam Link the controller belongs to Steam: both buttons pass through untouched.
        // (Use the remote's Home button to leave.)
        if (foreground in STREAMING_APPS) return false
        // Square (left face button, BUTTON_Y) -> our home. Centre button -> nothing (consumed so
        // Fire OS doesn't treat it as Menu).
        if (e.keyCode == KeyEvent.KEYCODE_BUTTON_Y && e.action == KeyEvent.ACTION_UP && !e.isCanceled) goHome(viaDaemon = false)
        return true
    }

    private fun goHome(viaDaemon: Boolean) {
        if (viaDaemon) {
            if (!Daemon.running) showCover()
            thread { if (!Daemon.home()) main.post { showCover(); startHome() } }
        }
        else startHome()
    }

    private fun startHome() {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    override fun onInterrupt() {}

    companion object {
        const val AMAZON_HOME = "com.amazon.tv.launcher"
        val TRANSIENT = setOf("android", "com.android.systemui", "com.amazon.tv.notificationcenter")
        val STREAMING_APPS = setOf("com.valvesoftware.steamlink", "com.limelight", "com.limelight.root")
        /** Set by the "Fire TV home" button: leave Amazon's home screen alone until our home opens again. */
        @Volatile var fireHomeMode = false
        @Volatile var instance: HomeRedirectService? = null
        @Volatile var snapshot: Bitmap? = null
    }
}

/**
 * Fire OS removes our accessibility service from the enabled list when the app is force-stopped, which
 * silently breaks the Home button. With WRITE_SECURE_SETTINGS (granted by scripts/launcher.sh) we put it back.
 * Returns true if it had to be re-enabled.
 */
fun ensureHomeRedirectEnabled(ctx: Context): Boolean {
    if (ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false
    val me = android.content.ComponentName(ctx, HomeRedirectService::class.java).flattenToString()
    val cr = ctx.contentResolver
    val enabled = android.provider.Settings.Secure.getString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
    if (enabled.split(':').any { it.equals(me, ignoreCase = true) }) return false
    android.provider.Settings.Secure.putString(cr, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        if (enabled.isBlank()) me else "$enabled:$me")
    android.provider.Settings.Secure.putInt(cr, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1)
    return true
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) { if (i.action == Intent.ACTION_BOOT_COMPLETED) ensureHomeRedirectEnabled(ctx) }
}

/**
 * adb-only (the receiver requires DUMP, which only the shell holds):
 *  `am broadcast -a com.firestick.home.SET_ALBUM --es url <link>`  (scripts/set-album.sh)
 *  `am broadcast -a com.firestick.home.STATE`                       (scripts/smoke.sh: cursor/section of the home screen)
 */
class AdbControlReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == "com.firestick.home.SET_ALBUM") {
            Prefs(ctx).albumUrl = i.getStringExtra("url") ?: ""
            resultData = "album=" + Prefs(ctx).albumUrl
        }
        if (i.action == "com.firestick.home.STATE") resultData = MainActivity.current?.get()?.debugState() ?: "no-home"
    }
}
