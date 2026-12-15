package com.example.eldroid_nullpoint.util

import android.app.Activity
import android.content.Intent
import com.example.eldroid_nullpoint.ui.maintenance.MaintenanceActivity
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.lang.ref.WeakReference

/**
 * Listens to maintenance/status and blocks borrower activities with the
 * maintenance screen while it is enabled. The admin web app is unaffected.
 */
object MaintenanceManager {

    @Volatile
    var enabled: Boolean = false
        private set

    @Volatile
    var message: String = "SmartDock is under maintenance. Please try again shortly."
        private set

    private var registration: ListenerRegistration? = null
    private var currentActivity = WeakReference<Activity>(null)
    private var maintenanceActivity = WeakReference<MaintenanceActivity>(null)

    fun start() {
        if (registration != null) return
        registration = FirebaseFirestore.getInstance()
            .collection("maintenance")
            .document("status")
            .addSnapshotListener { snapshot, _ ->
                val data = snapshot?.data ?: emptyMap()
                enabled = data["enabled"] == true
                message = (data["message"] as? String)
                    ?.takeIf { it.isNotBlank() }
                    ?: "SmartDock is under maintenance. Please try again shortly."
                maintenanceActivity.get()?.renderMessage()
                if (enabled) {
                    // Clear the task so no stale confirmation / violation page
                    // survives underneath the maintenance gate.
                    RfidSessionManager.silenceCountdown()
                    currentActivity.get()?.let { show(it) }
                } else {
                    maintenanceActivity.get()?.finish()
                }
            }
    }

    fun attach(activity: Activity) {
        if (activity is MaintenanceActivity) {
            maintenanceActivity = WeakReference(activity)
        } else {
            currentActivity = WeakReference(activity)
            if (enabled) show(activity)
        }
    }

    fun detach(activity: Activity) {
        if (currentActivity.get() === activity) currentActivity = WeakReference(null)
        if (maintenanceActivity.get() === activity) maintenanceActivity = WeakReference(null)
    }

    fun show(activity: Activity) {
        if (activity is MaintenanceActivity || activity.isFinishing) return
        if (maintenanceActivity.get()?.isFinishing == false) return
        val intent = Intent(activity, MaintenanceActivity::class.java)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity.startActivity(intent)
    }
}
