package com.downloadhub.desktop

import java.awt.Image
import java.awt.Menu
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.TrayIcon

/**
 * System tray presence.
 *
 * A download manager has to keep running after its window is dismissed, otherwise
 * closing the tab kills a transfer. The window is hidden instead, which also takes
 * it off the taskbar, and the tray icon is the only way back to it.
 *
 * The icon is drawn in code rather than loaded from a resource so it always matches
 * the accent colour the app is using and cannot go missing from a package.
 */
class SystemTrayIcon(
    private val onShow: () -> Unit,
    private val onPauseAll: () -> Unit,
    private val onResumeAll: () -> Unit,
    private val onExit: () -> Unit
) {
    private var trayIcon: java.awt.TrayIcon? = null

    val available: Boolean get() = SystemTray.isSupported()

    fun install() {
        if (!available || trayIcon != null) return
        runCatching {
            val tray = SystemTray.getSystemTray()
            val menu = PopupMenu()

            val show = MenuItem("Open 1 download manager").apply {
                addActionListener { onShow() }
            }
            val resume = MenuItem("Resume all").apply {
                addActionListener { onResumeAll() }
            }
            val pause = MenuItem("Pause all").apply {
                addActionListener { onPauseAll() }
            }
            val exit = MenuItem("Exit").apply {
                addActionListener { onExit() }
            }
            menu.add(show)
            menu.add(separator())
            menu.add(resume)
            menu.add(pause)
            menu.add(separator())
            // The same switch as Settings > Window, a right-click away: only an installed copy
            // has a launcher Windows can start at sign-in.
            if (AutoStart.available()) {
                menu.add(java.awt.CheckboxMenuItem("Start with Windows", AutoStart.isEnabled()).apply {
                    // Apply, then show what the registry actually holds.
                    addItemListener { AutoStart.set(state); state = AutoStart.isEnabled() }
                })
                menu.add(separator())
            }
            menu.add(exit)

            // A ready-made picture of AppArtwork's icon (AppIconTest keeps them the same):
            // drawing it here would load the whole graphics library for a start to the tray.
            val artwork = SystemTrayIcon::class.java.getResourceAsStream("/tray-icon.png")
                ?.use { javax.imageio.ImageIO.read(it) } ?: AppArtwork.icon(32)
            val icon = TrayIcon(artwork, "1 download manager")
            icon.setImage(autoSized(icon.image))
            icon.setPopupMenu(menu)
            // Left click is the fastest way back to a hidden window.
            icon.addActionListener { onShow() }
            tray.add(icon)
            trayIcon = icon
            HiddenFrameSpin.watch()
        }
    }

    fun update(activeCount: Int, totalSpeed: Long, percent: Int? = null) {
        val icon = trayIcon ?: return
        val text = when {
            activeCount > 0 -> {
                val speed = com.downloadhub.core.DisplayFormat.speed(totalSpeed)
                val done = percent?.let { "$it% · " }.orEmpty()
                if (speed.isBlank()) "$done$activeCount downloading" else "$done$activeCount • $speed"
            }

            else -> "1 download manager"
        }
        runCatching {

            icon.toolTip = "1 download manager - $text"
        }
    }

    /** A balloon from the tray icon; clicking it opens the window, like the icon itself. */
    fun notify(title: String, text: String) {
        runCatching { trayIcon?.displayMessage(title, text, TrayIcon.MessageType.INFO) }
    }

    fun remove() {
        trayIcon?.let { runCatching { SystemTray.getSystemTray().remove(it) } }
        trayIcon = null
    }

    /** A disabled, blank item used as a divider; AWT has no real separator. */
    private fun separator(): MenuItem = MenuItem("-").apply { isEnabled = false }

    private fun autoSized(image: Image): Image = runCatching {
        val tray = SystemTray.getSystemTray()
        val size = tray.trayIconSize
        image.getScaledInstance(size.width, size.height, Image.SCALE_SMOOTH)
    }.getOrDefault(image)
}