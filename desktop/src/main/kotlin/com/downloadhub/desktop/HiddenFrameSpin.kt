package com.downloadhub.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString

/**
 * Stops a Java window that was never shown from using a whole processor core.
 *
 * AWT keeps hidden frames of its own (the tray menu's parent is one). On some Windows builds
 * such a frame is left "waiting to be painted": Windows hands its thread the same paint message
 * for ever, and painting a window that is not shown never clears it. Validating or resizing it
 * does nothing; showing it once and hiding it again does. It is a layered window with nothing
 * drawn into it, and it is not activated, so nothing appears on screen.
 */
object HiddenFrameSpin {
    @Suppress("FunctionName")
    private interface User32 : Library {
        fun FindWindowExW(parent: Pointer?, after: Pointer?, className: WString, title: WString?): Pointer?
        fun GetWindowThreadProcessId(hwnd: Pointer, pid: IntArray): Int
        fun IsWindowVisible(hwnd: Pointer): Boolean
        fun GetUpdateRect(hwnd: Pointer, rect: Pointer?, erase: Boolean): Boolean
        fun GetWindowLongW(hwnd: Pointer, index: Int): Int
        fun SetWindowLongW(hwnd: Pointer, index: Int, value: Int): Int
        fun ShowWindow(hwnd: Pointer, cmd: Int): Boolean
    }

    private const val GWL_EXSTYLE = -20
    private const val WS_EX_TOOLWINDOW = 0x80
    private const val SW_HIDE = 0
    private const val SW_SHOWNOACTIVATE = 4
    private const val CHECK_EVERY_MILLIS = 5_000L

    private val user32 by lazy {
        runCatching {
            if (System.getProperty("os.name").orEmpty().startsWith("Windows")) Native.load("user32", User32::class.java) else null
        }.getOrNull()
    }
    private var watching = false

    /** This process's AWT frames that are hidden yet still waiting to be painted. */
    fun stuck(): Set<Pointer> {
        val user = user32 ?: return emptySet()
        val me = ProcessHandle.current().pid().toInt()
        val found = mutableSetOf<Pointer>()
        var window: Pointer? = null
        while (true) {
            val next = user.FindWindowExW(null, window, WString("SunAwtFrame"), null) ?: return found
            window = next
            val owner = IntArray(1)
            user.GetWindowThreadProcessId(next, owner)
            if (owner[0] == me && !user.IsWindowVisible(next) && user.GetUpdateRect(next, null, false)) found += next
        }
    }

    fun cure(window: Pointer) {
        val user = user32 ?: return
        // No taskbar button for the instant it is shown; its own style is put back after.
        val style = user.GetWindowLongW(window, GWL_EXSTYLE)
        user.SetWindowLongW(window, GWL_EXSTYLE, style or WS_EX_TOOLWINDOW)
        user.ShowWindow(window, SW_SHOWNOACTIVATE)
        user.ShowWindow(window, SW_HIDE)
        user.SetWindowLongW(window, GWL_EXSTYLE, style)
    }

    /**
     * Checks for as long as the app runs, since AWT can make another such frame later. Only a
     * frame found stuck twice running is touched, so one about to be shown is left alone.
     */
    @Synchronized
    fun watch() {
        if (watching || user32 == null) return
        watching = true
        Thread {
            var before = emptySet<Pointer>()
            while (true) {
                Thread.sleep(if (before.isEmpty()) CHECK_EVERY_MILLIS else 500)
                val now = runCatching { stuck() }.getOrDefault(emptySet())
                val confirmed = now intersect before
                confirmed.forEach { runCatching { cure(it) } }
                before = now - confirmed
            }
        }.apply { isDaemon = true; name = "hidden-frame-watch" }.start()
    }
}
