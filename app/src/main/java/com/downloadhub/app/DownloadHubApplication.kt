package com.downloadhub.app

import android.app.Application
import com.downloadhub.app.download.DownloadRecoveryWorker
import com.downloadhub.app.download.DownloadNotifications

class DownloadHubApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P &&
            getProcessName().endsWith(":incognito")
        ) {
            // The incognito process: its own web data, emptied before first use, and none
            // of the app's storage or background work (two processes must not share them).
            java.io.File(dataDir, "app_webview_incognito").deleteRecursively()
            android.webkit.WebView.setDataDirectorySuffix("incognito")
            return
        }
        container = AppContainer(this)
        DownloadNotifications.createChannels(this)
        DownloadRecoveryWorker.schedule(this)
        com.downloadhub.app.download.QueueScheduleWorker.schedule(this)
        com.downloadhub.app.download.RssWorker.schedule(this)
    }
}
