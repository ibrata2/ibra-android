package com.ibraprogram.ibraandroid

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.ibraprogram.ibraandroid.work.Notifier
import com.ibraprogram.ibraandroid.work.UpdateWorker
import kotlinx.coroutines.flow.MutableSharedFlow

class IbraApp : Application() {

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
        UpdateWorker.schedule(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { started++ }
            override fun onActivityStopped(a: Activity) { started = (started - 1).coerceAtLeast(0) }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    companion object {
        @Volatile private var started = 0
        val isForeground: Boolean get() = started > 0

        /** Fires when an install / update / uninstall finished, so screens refresh. */
        val installsChanged = MutableSharedFlow<String>(extraBufferCapacity = 16)
    }
}
