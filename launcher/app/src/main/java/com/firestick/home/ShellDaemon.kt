package com.firestick.home

import android.content.ComponentName
import android.content.Intent
import java.io.File
import java.io.FileInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * A tiny background process that runs as the adb `shell` user. Fire OS 7.7 won't let apps open adb
 * themselves, so the PC starts it (scripts/launcher.sh or scripts/helper.sh); it lives until the next reboot.
 *
 * Why: after the remote's Home key, Fire OS blocks every normal app from opening a screen for 5 s
 * ("app switch" protection), so our home screen showed up late. The shell user is exempt from that,
 * so this process opens our home screen instantly. It does two things:
 *  - watches /dev/input for the remote's Home key (short press only; a long press keeps Amazon's quick menu)
 *  - accepts "home" on 127.0.0.1:[PORT] from our accessibility service
 *
 * It can only open our own home screen; it takes no other commands from the socket.
 */
object ShellDaemon {
    const val PORT = 47123
    const val VERSION = 2
    private const val EV_KEY = 1
    private const val KEY_HOMEPAGE = 172
    private val HOME = ComponentName("com.firestick.home", "com.firestick.home.MainActivity")

    @JvmStatic
    fun main(args: Array<String>) {
        val server = try { ServerSocket(PORT, 8, InetAddress.getByName("127.0.0.1")) } catch (e: Exception) { return } // already running
        thread(isDaemon = true) { watchInput() }
        while (true) {
            val s = try { server.accept() } catch (e: Exception) { continue }
            thread(isDaemon = true) {
                s.use {
                    it.soTimeout = 2000
                    when (it.getInputStream().bufferedReader().readLine()?.trim()) {
                        "home" -> { startHome(); it.getOutputStream().write("ok\n".toByteArray()) }
                        "ping" -> it.getOutputStream().write("pong $VERSION\n".toByteArray())
                        "quit" -> { it.getOutputStream().write("bye\n".toByteArray()); it.close(); System.exit(0) }
                    }
                }
            }
        }
    }

    private val open = ConcurrentHashMap.newKeySet<String>()

    private fun watchInput() {
        while (true) {
            File("/dev/input").listFiles { f -> f.name.startsWith("event") }?.forEach { f ->
                if (open.add(f.path)) thread(isDaemon = true) {
                    try { readDevice(f) } catch (e: Exception) { } finally { open.remove(f.path) }
                }
            }
            Thread.sleep(2000)  // pick up remotes/controllers that connect later
        }
    }

    private fun readDevice(f: File) {
        // struct input_event: timeval (2 longs) + u16 type + u16 code + s32 value. This userspace is 32-bit.
        val size = if (System.getProperty("os.arch")?.contains("64") == true) 24 else 16
        val buf = ByteArray(size)
        var downAt = 0L
        FileInputStream(f).use { inp ->
            while (true) {
                var n = 0
                while (n < size) { val r = inp.read(buf, n, size - n); if (r < 0) return; n += r }
                val b = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
                b.position(size - 8)
                val type = b.short.toInt(); val code = b.short.toInt(); val value = b.int
                if (type != EV_KEY || code != KEY_HOMEPAGE) continue
                if (value == 1) downAt = System.currentTimeMillis()
                else if (value == 0 && System.currentTimeMillis() - downAt < 700) {
                    // Let Fire OS start its own home screen first, then put ours on top of it.
                    thread { Thread.sleep(150); startHome(); Thread.sleep(500); startHome() }
                }
            }
        }
    }

    private fun startHome() {
        val intent = Intent(Intent.ACTION_MAIN).setComponent(HOME).putExtra("from", "home_key")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try {
            val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
            val m = am.javaClass.methods.first { it.name == "startActivity" && it.parameterTypes.size == 10 }
            m.invoke(am, null, "com.android.shell", intent, null, null, null, 0, 0, null, null)
        } catch (e: Throwable) {
            try { Runtime.getRuntime().exec(arrayOf("am", "start", "-n", HOME.flattenToShortString(), "-f", "0x10030000")).waitFor() } catch (e2: Exception) { }
        }
    }
}

/** App-side helpers for [ShellDaemon]. */
object Daemon {
    @Volatile var running = false; private set

    private fun ask(cmd: String): String? = try {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", ShellDaemon.PORT), 300); s.soTimeout = 1500
            s.getOutputStream().write("$cmd\n".toByteArray())
            s.getInputStream().bufferedReader().readLine()
        }
    } catch (e: Exception) { null }

    /** Opens our home screen through the daemon (instant even right after Home). False if it isn't running. Call off the main thread. */
    fun home(): Boolean = (ask("home") == "ok").also { running = it }

    /** Refreshes [running]. Blocking; call off the main thread. */
    fun check() { running = ask("ping") == "pong ${ShellDaemon.VERSION}" }
}
