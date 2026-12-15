package com.example.eldroid_nullpoint

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.eldroid_nullpoint.util.MaintenanceManager
import com.example.eldroid_nullpoint.util.RfidSessionManager
import com.example.eldroid_nullpoint.util.SystemGateManager
import com.example.eldroid_nullpoint.util.UserWarningManager
import com.example.eldroid_nullpoint.util.ViolationManager

/** Application class — entry point for app-level initialisation. */
class SmartDockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        MaintenanceManager.start(this)
        RfidSessionManager.start(this)
        UserWarningManager.start(this)
        ViolationManager.start(this)
        SystemGateManager.start(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                MaintenanceManager.attach(activity)
                RfidSessionManager.attach(activity)
                UserWarningManager.attach(activity)
                ViolationManager.attach(activity)
                SystemGateManager.attach(activity)
            }

            override fun onActivityDestroyed(activity: Activity) {
                MaintenanceManager.detach(activity)
                RfidSessionManager.detach(activity)
                UserWarningManager.detach(activity)
                ViolationManager.detach(activity)
                SystemGateManager.detach(activity)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }
}
