package com.example.eldroid_nullpoint.util

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.eldroid_nullpoint.ui.equipment.BorrowConfirmationActivity
import com.example.eldroid_nullpoint.ui.equipment.ReturnConfirmationActivity
import com.example.eldroid_nullpoint.ui.warning.SystemGateActivity
import com.example.eldroid_nullpoint.ui.warning.ViolationActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Global availability gate for the borrower app:
 *  - SmartDock tower powered off / offline  -> SMARTDOCK UNAVAILABLE
 *  - Borrower phone offline                 -> YOU ARE OFFLINE
 *  - Connection lost mid-transaction        -> SMARTDOCK OFFLINE + admin office
 *    instruction (borrow vs return wording from the active session mode)
 *
 * Maintenance mode keeps priority (MaintenanceManager shows its own gate).
 */
object SystemGateManager {

    // Tower heartbeat is adaptive: 10 s while a transaction is active, 60 s idle.
    // Timeouts are measured with elapsedRealtime since the last snapshot, NOT
    // the phone wall clock (clock skew must never cause a false offline gate).
    private const val TOWER_OFFLINE_ACTIVE_MS = 30_000L
    private const val TOWER_OFFLINE_IDLE_MS = 35_000L

    private var appContext: Context? = null
    private var currentActivity = WeakReference<Activity>(null)
    private var gateActivity = WeakReference<SystemGateActivity>(null)
    private var towerRegistration: ListenerRegistration? = null
    private var loanRegistration: ListenerRegistration? = null
    private var authListener: FirebaseAuth.AuthStateListener? = null
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile private var started = false
    @Volatile private var phoneOnline = true
    @Volatile private var towerOnline = true
    @Volatile private var towerDocKnown = false
    @Volatile private var towerDocExists = false
    @Volatile private var lastTowerSeenAt = 0L
    @Volatile private var towerStatus = "UNKNOWN"
    @Volatile private var hasSnapshot = false
    @Volatile private var lastSnapshotElapsed = 0L
    @Volatile private var hasActiveLoan = false
    @Volatile private var gateMode: String? = null
    @Volatile private var gateCause: String? = null

    private val recheck = object : Runnable {
        override fun run() {
            evaluate()
            handler.postDelayed(this, 2_000L)
        }
    }

    fun start(context: Context) {
        if (started) return
        started = true
        appContext = context.applicationContext

        NetworkMonitor.observe(context.applicationContext)
            .onEach { online ->
                phoneOnline = online
                evaluate()
            }
            .launchIn(scope)

        towerRegistration = FirebaseFirestore.getInstance()
            .collection("devices")
            .document("tower-01")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot == null) return@addSnapshotListener
                towerDocKnown = true
                hasSnapshot = true
                lastSnapshotElapsed = SystemClock.elapsedRealtime()
                val data = snapshot.data
                if (!snapshot.exists() || data == null) {
                    towerDocExists = false
                    lastTowerSeenAt = 0L
                } else {
                    towerDocExists = true
                    lastTowerSeenAt = (data["lastSeenAt"] as? Number)?.toLong() ?: 0L
                    towerStatus = data["status"] as? String ?: "UNKNOWN"
                }
                evaluate()
            }

        // Track whether the signed-in borrower currently holds an active loan.
        val auth = FirebaseAuth.getInstance()
        authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
            loanRegistration?.remove()
            loanRegistration = null
            hasActiveLoan = false
            val uid = firebaseAuth.currentUser?.uid
            if (!uid.isNullOrBlank()) {
                loanRegistration = FirebaseFirestore.getInstance()
                    .collection("equipment")
                    .whereEqualTo("borrowedBy", uid)
                    .addSnapshotListener { snap, _ ->
                        if (snap == null) return@addSnapshotListener
                        hasActiveLoan = snap.documents.any { it.getString("status") == "borrowed" }
                        evaluate()
                    }
            }
            evaluate()
        }
        auth.addAuthStateListener(authListener!!)

        handler.postDelayed(recheck, 2_000L)
    }

    fun attach(activity: Activity) {
        currentActivity = WeakReference(activity)
        if (activity !is SystemGateActivity) {
            evaluate()
        } else {
            gateActivity = WeakReference(activity)
        }
    }

    fun detach(activity: Activity) {
        if (currentActivity.get() === activity) currentActivity = WeakReference(null)
        if (gateActivity.get() === activity) gateActivity = WeakReference(null)
    }

    fun onGateDestroyed(activity: SystemGateActivity) {
        if (gateActivity.get() === activity) {
            gateActivity = WeakReference(null)
            gateMode = null
            gateCause = null
        }
    }

    private fun inTransaction(): Boolean {
        val activity = currentActivity.get()
        if (activity is BorrowConfirmationActivity || activity is ReturnConfirmationActivity ||
            activity is ViolationActivity) return true
        if (ViolationManager.isTransactionInProgress()) return true
        return ViolationManager.isSessionActive()
    }

    private fun evaluate() {
        if (!started) return
        val ctx = appContext ?: return
        val tx = inTransaction()
        val returning = ViolationManager.isSessionActive() && ViolationManager.isReturnTransaction()
        val borrowCtx = tx && !returning
        if (towerDocKnown && hasSnapshot) {
            // Offline = no fresh heartbeat snapshot for the timeout window,
            // measured on elapsedRealtime (immune to phone/emulator clock skew).
            val offlineAfter = if (tx) TOWER_OFFLINE_ACTIVE_MS else TOWER_OFFLINE_IDLE_MS
            val sinceSnapshot = SystemClock.elapsedRealtime() - lastSnapshotElapsed
            towerOnline = towerDocExists && towerStatus == "ONLINE" && sinceSnapshot <= offlineAfter
        } else {
            towerOnline = true
        }

        if (MaintenanceManager.enabled) {
            closeGate()
            return
        }

        val unavailable = !phoneOnline || !towerOnline

        val mode: String? = when {
            !unavailable -> null
            returning -> SystemGateActivity.MODE_TX_RETURN
            borrowCtx -> SystemGateActivity.MODE_TX_BORROW
            hasActiveLoan -> SystemGateActivity.MODE_TX_ACTIVE_LOAN
            else -> if (!phoneOnline) SystemGateActivity.MODE_PHONE_OFFLINE
                    else SystemGateActivity.MODE_TOWER_OFFLINE
        }

        if (mode == null) {
            gateMode = null
            gateCause = null
            closeGate()
            return
        }

        // Distinguish why the system is unavailable: the borrower's own phone
        // lost internet vs the SmartDock tower lost power/internet.
        val cause = if (!phoneOnline) SystemGateActivity.CAUSE_PHONE else SystemGateActivity.CAUSE_TOWER

        val existingGate = gateActivity.get()
        if (existingGate != null && !existingGate.isFinishing) {
            // If the reason changed (e.g. phone reconnected but tower still
            // offline), update the displayed page in place.
            if (gateMode != mode || gateCause != cause) {
                gateMode = mode
                gateCause = cause
                existingGate.startActivity(SystemGateActivity.intent(ctx, mode, cause))
            }
            return
        }

        val activity = currentActivity.get()
        if (activity is SystemGateActivity || activity == null || activity.isFinishing) return
        gateMode = mode
        gateCause = cause
        activity.startActivity(SystemGateActivity.intent(ctx, mode, cause))
        // The actual gate instance attaches on resume.
    }

    private fun closeGate() {
        val gate = gateActivity.get() ?: return
        if (!gate.isFinishing) gate.finish()
        gateActivity = WeakReference(null)
        gateMode = null
        gateCause = null
    }
}
