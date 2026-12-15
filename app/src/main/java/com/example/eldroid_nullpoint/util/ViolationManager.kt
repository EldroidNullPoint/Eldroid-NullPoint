package com.example.eldroid_nullpoint.util

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.ui.equipment.BorrowConfirmationActivity
import com.example.eldroid_nullpoint.ui.equipment.ReturnConfirmationActivity
import com.example.eldroid_nullpoint.ui.warning.BlockedActivity
import com.example.eldroid_nullpoint.ui.warning.ViolationActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.lang.ref.WeakReference

/**
 * Watches the signed-in borrower's live RFID session and account status for
 * tower-detected violations (multiple items removed/returned, wrong
 * compartment) and automatic account restrictions, then opens the full-screen
 * violation page.
 *
 * State is owned by the ESP32 (rfidSessions/{uid}) and the account document
 * (users/{uid}), so closing the app during a countdown never cancels it.
 */
object ViolationManager {

    private val AUTO_BLOCK_REASONS = setOf(
        "MULTIPLE_ITEMS_REMOVED",
        "MULTIPLE_ITEMS_RETURNED",
        "WRONG_COMPARTMENT_RETURN",
        "WRONG_BOX_WARNINGS"
    )

    private var currentActivity = WeakReference<Activity>(null)
    private var authListener: FirebaseAuth.AuthStateListener? = null
    private var sessionRegistration: ListenerRegistration? = null
    private var userRegistration: ListenerRegistration? = null

    private var shownViolationId: String = ""
    private var shownBlockedFor: String = ""
    private var lastAccountStatus: String? = null
    private var baselineLoaded = false
    private var appContext: Context? = null

    // Latest active violation snapshot so the page can be re-opened when the
    // app returns to the foreground (even if the background launch was blocked).
    @Volatile private var activeViolationId: String = ""
    @Volatile private var activeType: String = ""
    @Volatile private var activeBoxes: String = ""
    @Volatile private var activeExpectedBox: Int = 0
    @Volatile private var activeEndsAt: Long = 0L
    @Volatile private var activeTotalTaken: Int = 0
    @Volatile private var hasActiveViolation: Boolean = false
    private var shownConfirmationKey: String = ""

    // Set when a wrong-compartment placement is corrected and the return is
    // committed from the violation flow; suppresses the normal return receipt.
    @Volatile private var wrongCompartmentResolvedAt: Long = 0L
    private var lastOutcomeAt: Long = 0L
    private var lastDeniedAt: Long = 0L
    private var confirmationWasPending: Boolean = false
    private var lastVerifyingBox: Int = 0

    fun shouldSuppressReturnConfirmation(): Boolean =
        System.currentTimeMillis() - wrongCompartmentResolvedAt < 15000L

    @Volatile private var lastSessionMode: String = "borrow"
    @Volatile private var lastSessionActive: Boolean = false

    /** True while a borrow confirmation or violation is in progress. */
    fun isTransactionInProgress(): Boolean = hasActiveViolation || confirmationWasPending

    /** True while the tower reports an open RFID session for this user. */
    fun isSessionActive(): Boolean = lastSessionActive

    /** True when the current/most recent session is a return transaction. */
    fun isReturnTransaction(): Boolean = lastSessionMode == "return"

    /** True while the tower reports an unresolved violation for this user. */
    fun isViolationActive(): Boolean = hasActiveViolation

    fun start(context: Context) {
        appContext = context.applicationContext
        val auth = FirebaseAuth.getInstance()
        if (authListener == null) {
            authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                val uid = firebaseAuth.currentUser?.uid
                stopListening()
                if (!uid.isNullOrBlank()) {
                    listenSession(uid)
                    listenUser(uid)
                }
            }
            auth.addAuthStateListener(authListener!!)
        }
    }

    fun attach(activity: Activity) {
        currentActivity = WeakReference(activity)
        if (hasActiveViolation && activity !is ViolationActivity && !activity.isFinishing) {
            RfidSessionManager.silenceCountdown()
            val id = activeViolationId
            shownViolationId = id
            activity.startActivity(
                ViolationActivity.intent(
                    context = activity,
                    type = activeType,
                    boxes = activeBoxes,
                    expectedBox = activeExpectedBox,
                    endsAt = activeEndsAt,
                    violationId = id,
                    totalTaken = activeTotalTaken
                )
            )
        }
    }

    fun detach(activity: Activity) {
        if (currentActivity.get() === activity) {
            currentActivity = WeakReference(null)
        }
    }

    private fun listenSession(uid: String) {
        sessionRegistration = FirebaseFirestore.getInstance()
            .collection("rfidSessions")
            .document(uid)
            .addSnapshotListener { snapshot, _ ->
                val data = snapshot?.data ?: return@addSnapshotListener
                if (data["uid"] != uid) return@addSnapshotListener

                val active = data["violationActive"] == true
                val status = data["violationStatus"] as? String ?: ""
                val violationId = data["violationId"] as? String ?: ""
                val type = data["violationType"] as? String ?: ""
                val boxes = data["violationBoxes"] as? String ?: ""
                val expectedBox = (data["violationExpectedBox"] as? Number)?.toInt() ?: 0
                val endsAt = (data["violationEndsAt"] as? Number)?.toLong() ?: 0L
                val totalTaken = (data["totalTaken"] as? Number)?.toInt() ?: 0
                val sessionActive = data["active"] == true
                lastSessionActive = sessionActive
                val awaiting = data["awaitingConfirmation"] == true
                val pendingBox = (data["pendingBorrowBox"] as? Number)?.toInt() ?: 0
                val pendingDue = (data["pendingBorrowDueAt"] as? Number)?.toLong() ?: 0L
                val startedAt = (data["startedAt"] as? Number)?.toLong() ?: 0L
                val sessionId = data["sessionId"] as? String ?: ""
                val sessionMode = data["mode"] as? String ?: ""
                if (sessionMode.isNotBlank()) lastSessionMode = sessionMode
                val outcome = data["sessionOutcome"] as? String ?: ""
                val outcomeAt = (data["sessionOutcomeAt"] as? Number)?.toLong() ?: 0L
                val deniedCode = data["lastDeniedCode"] as? String ?: ""
                val deniedAt = (data["lastDeniedAt"] as? Number)?.toLong() ?: 0L
                val verifyingBox = (data["returnVerifyingBox"] as? Number)?.toInt() ?: 0

                if (!sessionActive) shownConfirmationKey = ""

                // Immediate feedback when the tower detects a return placement
                // (before the short verification settle commits it).
                if (verifyingBox > 0 && verifyingBox != lastVerifyingBox) {
                    lastVerifyingBox = verifyingBox
                    toast(appContext?.getString(R.string.return_verifying_toast, verifyingBox) ?: "")
                } else if (verifyingBox == 0) {
                    lastVerifyingBox = 0
                }

                // Tower -> phone one-shot notifications.
                if (deniedAt > 0L && deniedAt != lastDeniedAt) {
                    lastDeniedAt = deniedAt
                    if (deniedCode.isNotBlank()) toast(deniedMessage(deniedCode))
                }
                var outcomeJustHandled = false
                if (outcomeAt > 0L && outcomeAt != lastOutcomeAt) {
                    lastOutcomeAt = outcomeAt
                    outcomeJustHandled = true
                    handleSessionOutcome(outcome)
                }

                // Remember a corrected wrong-compartment return so HomeActivity
                // does not pop the normal Return Confirmation receipt over it.
                val resolvedType = data["violationType"] as? String ?: type
                if (status == "RESOLVED" && resolvedType == ViolationActivity.TYPE_WRONG_COMPARTMENT) {
                    wrongCompartmentResolvedAt = System.currentTimeMillis()
                }

                // A violation only exists while its session is still ACTIVE.
                // Closed/stale session documents (active=false) must never
                // re-open a violation page (e.g. at login).
                if (sessionActive && active && status == "ACTIVE" && type.isNotBlank()) {
                    activeViolationId = violationId
                    activeType = type
                    activeBoxes = boxes
                    activeExpectedBox = expectedBox
                    activeEndsAt = endsAt
                    activeTotalTaken = totalTaken
                    hasActiveViolation = true

                    if (violationId.isNotBlank() && violationId == shownViolationId) return@addSnapshotListener
                    shownViolationId = violationId

                    RfidSessionManager.silenceCountdown()
                    // The confirmation receipt must not sit on top of the
                    // violation page (or open after it). Reset the key so the
                    // receipt re-opens if the violation clears back to a
                    // pending borrow (e.g. placed item removed again).
                    confirmationWasPending = false
                    shownConfirmationKey = ""
                    dismissConfirmationScreens()
                    val ok = launch(
                        ViolationActivity.intent(
                            context = appContext ?: return@addSnapshotListener,
                            type = type,
                            boxes = boxes,
                            expectedBox = expectedBox,
                            endsAt = endsAt,
                            violationId = violationId,
                            totalTaken = totalTaken
                        )
                    )
                    if (!ok) shownViolationId = ""
                    return@addSnapshotListener
                }
                hasActiveViolation = false

                // Pending borrow (staged by the tower, not yet borrowed):
                // show the Confirm Borrow receipt. It is the single place the
                // borrower confirms; pressing it writes borrowConfirmedAt.
                if (sessionActive && awaiting && pendingBox > 0) {
                    val key = "$sessionId-$pendingBox"
                    if (key != shownConfirmationKey) {
                        shownConfirmationKey = key
                        showBorrowConfirmation(pendingBox, startedAt, pendingDue)
                    }
                    confirmationWasPending = true
                } else if (confirmationWasPending) {
                    // Confirmation is no longer pending: the borrow was confirmed
                    // (or the 60 s window recorded it), cancelled, aborted, or reset.
                    confirmationWasPending = false
                    shownConfirmationKey = ""
                    dismissConfirmationScreens()
                    if (!outcomeJustHandled && !sessionActive && status.isBlank() && outcome.isBlank()) {
                        toast(appContext?.getString(R.string.borrow_recorded_toast) ?: "Borrow recorded.")
                    }
                }
            }
    }

    private fun toast(message: String) {
        if (message.isBlank()) return
        Handler(Looper.getMainLooper()).post {
            try {
                Toast.makeText(appContext ?: return@post, message, Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
            }
        }
    }

    private fun deniedMessage(code: String): String {
        val ctx = appContext ?: return ""
        return when (code) {
            "BLOCKED_OR_FLAGGED_ACCOUNT" -> ctx.getString(R.string.denied_blocked)
            "OVERDUE_RESTRICTED" -> ctx.getString(R.string.denied_overdue)
            "DISABLED_RFID" -> ctx.getString(R.string.denied_rfid_disabled)
            "INACTIVE_ACCOUNT" -> ctx.getString(R.string.denied_inactive)
            "RFID_LOOKUP_FAILED" -> ctx.getString(R.string.denied_lookup_failed)
            else -> ctx.getString(R.string.denied_generic)
        }
    }

    private fun handleSessionOutcome(outcome: String) {
        val ctx = appContext
        val message = when (outcome) {
            "BORROW_CANCELLED" -> ctx?.getString(R.string.session_outcome_borrow_cancelled)
            "RETURN_CANCELLED" -> ctx?.getString(R.string.session_outcome_return_cancelled)
            "RETURN_ABORTED" -> ctx?.getString(R.string.session_outcome_return_aborted)
            "BORROW_ABORTED" -> ctx?.getString(R.string.session_outcome_borrow_aborted)
            else -> null
        }
        if (outcome in setOf("BORROW_CANCELLED", "BORROW_ABORTED", "RETURN_CANCELLED", "RETURN_ABORTED")) {
            confirmationWasPending = false
            dismissConfirmationScreens()
            // The violation page must not keep showing a stale outcome.
            val activity = currentActivity.get()
            if (activity is ViolationActivity && !activity.isFinishing) activity.finish()
        }
        if (message != null) toast(message)
    }

    private fun dismissConfirmationScreens() {
        val activity = currentActivity.get() ?: return
        if (activity is BorrowConfirmationActivity || activity is ReturnConfirmationActivity) {
            if (!activity.isFinishing) activity.finish()
        }
    }

    private fun showBorrowConfirmation(boxNumber: Int, startedAt: Long, dueAt: Long) {
        val boxId = "box_" + boxNumber.toString().padStart(2, '0')
        FirebaseFirestore.getInstance()
            .collection(Equipment.COLLECTION)
            .document(boxId)
            .get()
            .addOnSuccessListener { doc ->
                val equipment = if (doc.exists()) Equipment.from(doc) else null
                val intent = BorrowConfirmationActivity.intentFromIot(
                    context = appContext ?: return@addOnSuccessListener,
                    equipment = equipment,
                    boxNumber = boxNumber,
                    itemName = equipment?.name ?: "Box $boxNumber",
                    borrowedAt = startedAt,
                    dueAt = dueAt
                )
                val activity = currentActivity.get()
                if (activity != null && !activity.isFinishing && activity !is ViolationActivity
                    && activity !is BorrowConfirmationActivity) {
                    if (!hasActiveViolation) activity.startActivity(intent)
                } else if (activity == null && !hasActiveViolation) {
                    Handler(Looper.getMainLooper()).post {
                        try {
                            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            appContext?.startActivity(intent)
                        } catch (_: Exception) {
                        }
                    }
                }
            }
    }

    private fun listenUser(uid: String) {
        userRegistration = FirebaseFirestore.getInstance()
            .collection("users")
            .document(uid)
            .addSnapshotListener { snapshot, _ ->
                val data = snapshot?.data ?: return@addSnapshotListener
                // Ignore cached snapshots: a stale cached SUSPENDED value must
                // not pop the blocked page after the admin already reinstated.
                if (snapshot.metadata.isFromCache) return@addSnapshotListener
                val accountStatus = data["accountStatus"] as? String ?: ""
                val blockedReason = data["blockedReason"] as? String ?: ""
                val statusReason = data["accountStatusReason"] as? String ?: ""
                val blockedAt = (data["blockedAt"] as? Number)?.toLong() ?: 0L

                if (!baselineLoaded) {
                    baselineLoaded = true
                    lastAccountStatus = accountStatus
                    // On a fresh process, still show the restriction page once
                    // if the account is currently blocked.
                    if (accountStatus == "SUSPENDED") {
                        val key = "$blockedReason-$blockedAt"
                        if (key != shownBlockedFor) {
                            shownBlockedFor = key
                            launchBlockedPage(blockedReason, statusReason)
                        }
                    }
                    return@addSnapshotListener
                }

                val blockedNow = accountStatus == "SUSPENDED"
                if (blockedNow && (lastAccountStatus != "SUSPENDED" || shownBlockedFor != "$blockedReason-$blockedAt")) {
                    shownBlockedFor = "$blockedReason-$blockedAt"
                    RfidSessionManager.silenceCountdown()
                    launchBlockedPage(blockedReason, statusReason)
                }
                // Live feedback when the borrowing deadline expires while the
                // app is open (otherwise only visible on next Home resume).
                if (accountStatus == "OVERDUE_RESTRICTED" && lastAccountStatus != "OVERDUE_RESTRICTED") {
                    toast(appContext?.getString(R.string.overdue_live_toast) ?: "")
                }
                lastAccountStatus = accountStatus
            }
    }

    /**
     * Timeout block: open the full-screen blocked page with the violation
     * specific instructions and sign the user out. The page remains visible
     * (it was started before sign-out) until "Back to Login".
     */
    private fun launchBlockedPage(blockedReason: String, statusReason: String) {
        val context = appContext ?: return
        val boxes = activeBoxes
        val intent = BlockedActivity.intent(
            context = context,
            blockedReason = blockedReason,
            accountStatusReason = statusReason,
            boxes = if (activeType == ViolationActivity.TYPE_MULTI_REMOVED ||
                activeType == ViolationActivity.TYPE_MULTI_RETURNED) boxes else ""
        )
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            // If the OS blocks the launch, the login gate still catches this
            // account on the next attempt.
        }
        try {
            FirebaseAuth.getInstance().signOut()
        } catch (_: Exception) {
        }
    }

    private fun launch(intent: android.content.Intent): Boolean {
        val activity = currentActivity.get()
        if (activity != null && !activity.isFinishing) {
            if (activity !is ViolationActivity) activity.startActivity(intent)
            return true
        }
        return try {
            appContext?.let { ctx ->
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
                true
            } ?: false
        } catch (_: Exception) {
            // Background launch blocked by OS; the page opens when the app is
            // next resumed because the Firestore state persists.
            false
        }
    }

    private fun stopListening() {
        sessionRegistration?.remove()
        userRegistration?.remove()
        sessionRegistration = null
        userRegistration = null
        shownViolationId = ""
        shownBlockedFor = ""
        lastAccountStatus = null
        baselineLoaded = false
        hasActiveViolation = false
        activeViolationId = ""
        activeType = ""
        activeBoxes = ""
        activeExpectedBox = 0
        activeEndsAt = 0L
        activeTotalTaken = 0
        shownConfirmationKey = ""
        confirmationWasPending = false
        lastOutcomeAt = 0L
        lastDeniedAt = 0L
        lastVerifyingBox = 0
        lastSessionActive = false
    }
}
