package com.example.eldroid_nullpoint.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.example.eldroid_nullpoint.ui.maintenance.MaintenanceActivity
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.lang.ref.WeakReference

/**
 * Listens to maintenance/status and blocks borrower activities with the
 * maintenance screen while maintenance is active.
 *
 * Two sources activate maintenance:
 *  - enabled == true: an administrator toggled it immediately (manual).
 *  - scheduledStartAt..scheduledEndAt: a scheduled window that activates and
 *    ends automatically. Time is calibrated against serverUpdatedAt so a phone
 *    with a skewed clock still switches at the correct moment.
 */
object MaintenanceManager {

    private const val DEFAULT_MESSAGE =
        "SmartDock is under maintenance. Please try again shortly."
    private const val PREFS = "smartdock_maintenance"
    private const val KEY_ANNOUNCED = "announced_schedule_id"

    @Volatile
    var enabled: Boolean = false
        private set

    @Volatile
    var manualEnabled: Boolean = false
        private set

    @Volatile
    var scheduleActive: Boolean = false
        private set

    @Volatile
    var message: String = DEFAULT_MESSAGE
        private set

    @Volatile
    var announcement: String = ""
        private set

    @Volatile
    var scheduledStartAt: Long = 0L
        private set

    @Volatile
    var scheduledEndAt: Long = 0L
        private set

    private var appContext: Context? = null
    private var registration: ListenerRegistration? = null
    private var currentActivity = WeakReference<Activity>(null)
    private var maintenanceActivity = WeakReference<MaintenanceActivity>(null)
    private val handler = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null
    @Volatile private var clockOffsetMs: Long = 0L
    @Volatile private var manualMessage: String = DEFAULT_MESSAGE

    fun start(context: Context) {
        appContext = context.applicationContext
        if (registration != null) return
        registration = FirebaseFirestore.getInstance()
            .collection("maintenance")
            .document("status")
            .addSnapshotListener { snapshot, _ ->
                val data = snapshot?.data ?: emptyMap()
                manualEnabled = data["enabled"] == true
                manualMessage = (data["message"] as? String)
                    ?.takeIf { it.isNotBlank() }
                    ?: DEFAULT_MESSAGE
                announcement = data["announcement"] as? String ?: ""
                scheduledStartAt = (data["scheduledStartAt"] as? Number)?.toLong() ?: 0L
                scheduledEndAt = (data["scheduledEndAt"] as? Number)?.toLong() ?: 0L
                val scheduleId = data["scheduleId"] as? String ?: ""
                val serverTs = data["serverUpdatedAt"] as? Timestamp
                clockOffsetMs = serverTs?.let {
                    it.toDate().time - System.currentTimeMillis()
                } ?: 0L
                maybeAnnounce(scheduleId)
                applyState()
            }
    }

    private fun serverNow(): Long = System.currentTimeMillis() + clockOffsetMs

    private fun maybeAnnounce(scheduleId: String) {
        if (scheduleId.isBlank()) return
        val ctx = appContext ?: return
        val now = serverNow()
        val expired = scheduledEndAt > 0L && now >= scheduledEndAt
        if (expired) return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_ANNOUNCED, "") == scheduleId) return
        val body = announcement.ifBlank {
            "SmartDock has scheduled maintenance. Do not use SmartDock during this time - any attempt may have consequences."
        }
        Notifier.showMaintenanceAnnouncement(ctx, "Scheduled SmartDock maintenance", body)
        prefs.edit().putString(KEY_ANNOUNCED, scheduleId).apply()
    }

    private fun applyState() {
        val now = serverNow()
        val active = scheduledStartAt > 0L &&
            now >= scheduledStartAt &&
            (scheduledEndAt == 0L || now < scheduledEndAt)
        scheduleActive = active

        val display = if (!manualEnabled && active && announcement.isNotBlank()) {
            announcement
        } else {
            manualMessage
        }
        if (display != message) {
            message = display
            maintenanceActivity.get()?.renderMessage()
        }

        val next = manualEnabled || active
        val wasEnabled = enabled
        enabled = next
        if (next) {
            if (!wasEnabled) {
                // Clear any stale confirmation / violation page underneath the gate.
                RfidSessionManager.silenceCountdown()
                currentActivity.get()?.let { show(it) }
            }
        } else if (wasEnabled) {
            maintenanceActivity.get()?.finish()
        }
        ensureTicker()
    }

    private fun ensureTicker() {
        val needsTicker = scheduledStartAt > 0L &&
            (scheduledEndAt == 0L || serverNow() < scheduledEndAt)
        val existing = ticker
        if (needsTicker && existing == null) {
            val runnable = object : Runnable {
                override fun run() {
                    applyState()
                }
            }
            ticker = runnable
            handler.postDelayed(runnable, 1000L)
        } else if (!needsTicker && existing != null) {
            handler.removeCallbacks(existing)
            ticker = null
        } else if (needsTicker && existing != null) {
            handler.removeCallbacks(existing)
            handler.postDelayed(existing, 1000L)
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
