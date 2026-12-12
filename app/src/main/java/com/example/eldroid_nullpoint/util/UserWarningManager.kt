package com.example.eldroid_nullpoint.util

import android.app.Activity
import android.content.Context
import com.example.eldroid_nullpoint.ui.warning.WrongBoxWarningActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.lang.ref.WeakReference

/**
 * Watches the signed-in borrower's profile for wrong-box warnings counted by
 * the tower and opens a full warning page with the details.
 */
object UserWarningManager {

    private var appContext: Context? = null
    private var authListener: FirebaseAuth.AuthStateListener? = null
    private var userRegistration: ListenerRegistration? = null
    private var currentActivity = WeakReference<Activity>(null)

    private var lastWarningAt = -1L
    private var lastAccountStatus: String? = null

    fun start(context: Context) {
        appContext = context.applicationContext
        val auth = FirebaseAuth.getInstance()
        if (authListener == null) {
            authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                val uid = firebaseAuth.currentUser?.uid
                stopListening()
                if (!uid.isNullOrBlank()) listenToUser(uid)
            }
            auth.addAuthStateListener(authListener!!)
        }
    }

    /** Called from the app lifecycle so the warning page opens on a live screen. */
    fun attach(activity: Activity) {
        currentActivity = WeakReference(activity)
    }

    fun detach(activity: Activity) {
        if (currentActivity.get() === activity) {
            currentActivity = WeakReference(null)
        }
    }

    private fun listenToUser(uid: String) {
        userRegistration = FirebaseFirestore.getInstance()
            .collection("users")
            .document(uid)
            .addSnapshotListener { snapshot, _ ->
                val data = snapshot?.data ?: return@addSnapshotListener

                val warningAt = (data["wrongBoxLastAt"] as? Number)?.toLong() ?: 0L
                val box = (data["wrongBoxLastBoxNumber"] as? Number)?.toInt() ?: 0
                val expectedBox = (data["wrongBoxLastExpectedBoxNumber"] as? Number)?.toInt() ?: 0
                val warningCount = (data["wrongBoxWarnings"] as? Number)?.toInt() ?: 0
                val accountStatus = data["accountStatus"] as? String ?: ""
                val blockedReason = data["blockedReason"] as? String ?: ""

                // First snapshot establishes a baseline so old warnings do not
                // open the warning page every time the app starts.
                if (lastWarningAt < 0L && lastAccountStatus == null) {
                    lastWarningAt = warningAt
                    lastAccountStatus = accountStatus
                    return@addSnapshotListener
                }

                val warningRaised = warningAt > 0L && warningAt > lastWarningAt && box > 0
                val blockedNow = accountStatus == "SUSPENDED" &&
                    blockedReason == "WRONG_BOX_WARNINGS"
                val newlyBlocked = blockedNow && accountStatus != lastAccountStatus

                if (warningRaised || newlyBlocked) {
                    if (warningRaised) lastWarningAt = warningAt
                    RfidSessionManager.silenceCountdown()

                    val activity = currentActivity.get()
                    if (activity != null && !activity.isFinishing) {
                        val mode = if (blockedNow) {
                            WrongBoxWarningActivity.MODE_BLOCKED
                        } else {
                            WrongBoxWarningActivity.MODE_WARNING
                        }
                        activity.startActivity(
                            WrongBoxWarningActivity.intent(
                                context = activity,
                                mode = mode,
                                actualBox = box,
                                expectedBox = expectedBox,
                                warnings = warningCount.coerceIn(0, 3)
                            )
                        )
                    }
                    // When the app is in the background the warning is still
                    // available from the notification inbox.
                }
                lastAccountStatus = accountStatus
            }
    }

    private fun stopListening() {
        userRegistration?.remove()
        userRegistration = null
        lastWarningAt = -1L
        lastAccountStatus = null
    }
}
