package com.boomai.ipoedge

import android.app.Application
import com.boomai.ipoedge.work.Notifier
import com.boomai.ipoedge.work.RefreshScheduler

class IpoEdgeApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Notifier.ensureChannel(this)
        RefreshScheduler.schedule(this)
    }
}
