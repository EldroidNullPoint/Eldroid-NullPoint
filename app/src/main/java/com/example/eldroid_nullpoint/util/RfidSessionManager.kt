package com.example.eldroid_nullpoint.util

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.ui.warning.WrongBoxWarningActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import java.lang.ref.WeakReference

/**
 * Watches the borrower's live RFID session written by the tower and shows an
 * in-app countdown banner while the 15-second tap window is open.
 *
 * The firmware writes rfidSessions/{uid} when a registered card is tapped and
 * marks it inactive when the window expires.
 */
object RfidSessionManager {

    private const val DEFAULT_WINDOW_MS = 15_000L

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var authListener: FirebaseAuth.AuthStateListener? = null
    private var sessionRegistration: ListenerRegistration? = null
    private var currentActivity = WeakReference<Activity>(null)

    private var banner: View? = null
    private var bannerTitle: TextView? = null
    private var bannerBody: TextView? = null
    private var bannerProgress: ProgressBar? = null

    private var sessionActive = false
    private var correctionWindow = false
    private var expiresAt = 0L
    // Countdown anchored to elapsedRealtime using the server's own expiresAt vs
    // updatedAt pair, so a skewed phone/emulator wall clock cannot break it.
    private var anchorRemainingMs = 0L
    private var anchorElapsedMs = 0L

    private fun computeRemainingMs(): Long {
        if (anchorElapsedMs == 0L) return 0L
        return anchorRemainingMs - (SystemClock.elapsedRealtime() - anchorElapsedMs)
    }

    private fun setAnchor(expiresEpoch: Long, serverUpdatedAt: Long) {
        val maxWindow = 120_000L
        val remaining = when {
            expiresEpoch > 0L && serverUpdatedAt > 0L -> expiresEpoch - serverUpdatedAt
            expiresEpoch > 0L -> expiresEpoch - System.currentTimeMillis()
            else -> DEFAULT_WINDOW_MS
        }
        anchorRemainingMs = remaining.coerceIn(0L, maxWindow)
        anchorElapsedMs = SystemClock.elapsedRealtime()
        expiresAt = expiresEpoch
    }
    private var lastSessionId: String? = null
    private var lastShownSecond = -1
    private var endedToastShown = false
    private var lastRepeatedTapAt = 0L

    private val ticker = object : Runnable {
        override fun run() {
            if (!sessionActive) return
            val remainingMs = computeRemainingMs()
            val seconds = ((remainingMs + 999) / 1000).toInt()

            if (remainingMs <= 0) {
                endSession(notify = true)
                return
            }

            if (seconds != lastShownSecond) {
                lastShownSecond = seconds
                updateBanner(seconds)
            }
            handler.postDelayed(this, 250L)
        }
    }

    fun start(context: Context) {
        appContext = context.applicationContext
        val auth = FirebaseAuth.getInstance()
        if (authListener == null) {
            authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
                val uid = firebaseAuth.currentUser?.uid
                stopSession()
                if (!uid.isNullOrBlank()) listenToSession(uid)
            }
            auth.addAuthStateListener(authListener!!)
        }
    }

    /** Called from the app lifecycle so the banner follows the visible screen. */
    fun attach(activity: Activity) {
        hideBanner()
        currentActivity = WeakReference(activity)
        if (sessionActive && computeRemainingMs() > 0) {
            showBanner(activity)
        }
    }

    fun detach(activity: Activity) {
        if (currentActivity.get() === activity) {
            hideBanner()
            currentActivity = WeakReference(null)
        }
    }

    /**
     * Hides the countdown banner without changing the RFID session itself.
     * Used when a more important warning needs the screen.
     */
    fun silenceCountdown() {
        sessionActive = false
        handler.removeCallbacks(ticker)
        hideBanner()
    }

    /** Remaining seconds in the current tap/correction window. */
    fun remainingSeconds(): Int {
        if (expiresAt <= 0L) return 0
        val remainingMs = computeRemainingMs()
        return ((remainingMs + 999) / 1000).toInt().coerceAtLeast(0)
    }

    /** Re-show the countdown after a full-screen warning page closes. */
    fun resumeCountdown() {
        if (correctionWindow) return
        if (computeRemainingMs() <= 0) return
        sessionActive = true
        lastShownSecond = -1
        handler.removeCallbacks(ticker)
        currentActivity.get()?.let { activity ->
            if (!activity.isFinishing) showBanner(activity)
        }
        handler.post(ticker)
    }

    private fun listenToSession(uid: String) {
        sessionRegistration = FirebaseFirestore.getInstance()
            .collection("rfidSessions")
            .document(uid)
            .addSnapshotListener { snapshot, _ ->
                val data = snapshot?.data ?: return@addSnapshotListener
                if (data["uid"] != uid) return@addSnapshotListener

                val active = data["active"] == true
                val sessionId = data["sessionId"] as? String ?: ""
                val expires = (data["expiresAt"] as? Number)?.toLong() ?: 0L
                val serverUpdatedAt = (data["updatedAt"] as? Number)?.toLong() ?: 0L
                val correction = data["correction"] == true
                val repeatedTapAt = (data["repeatedTapAt"] as? Number)?.toLong() ?: 0L

                // Repeated tap while a transaction is active: the tower does not
                // restart the timer; just notify the borrower.
                if (repeatedTapAt > 0L && repeatedTapAt != lastRepeatedTapAt) {
                    lastRepeatedTapAt = repeatedTapAt
                    appContext?.let { context ->
                        Toast.makeText(
                            context,
                            context.getString(R.string.rfid_repeated_tap_toast),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }

                // Post-borrow monitoring (waiting for "Confirm Borrow"): the
                // tap window is over, so never show the 15-second tap banner.
                if (data["awaitingConfirmation"] == true) {
                    if (sessionActive || correctionWindow) endSession(notify = false)
                    handler.removeCallbacks(ticker)
                    hideBanner()
                    return@addSnapshotListener
                }

                val expiredOnServer = expires > 0L && serverUpdatedAt > 0L && expires <= serverUpdatedAt
                if (!active || expiredOnServer) {
                    if (sessionId == lastSessionId) {
                        endSession(notify = false)
                    }
                    return@addSnapshotListener
                }

                // Only start a countdown for a fresh tap, not the initial snapshot.
                if (sessionId == lastSessionId) return@addSnapshotListener
                lastSessionId = sessionId
                setAnchor(expires, serverUpdatedAt)
                lastShownSecond = -1
                endedToastShown = false
                correctionWindow = correction

                if (correction) {
                    // Correction time belongs only to the wrong-box page.
                    sessionActive = false
                    handler.removeCallbacks(ticker)
                    hideBanner()
                    return@addSnapshotListener
                }

                sessionActive = true
                currentActivity.get()?.let { activity ->
                    if (!activity.isFinishing) showBanner(activity)
                }
                handler.removeCallbacks(ticker)
                handler.post(ticker)
            }
    }

    private fun showBanner(activity: Activity) {
        // The full warning page has its own fix countdown.
        if (correctionWindow) return
        if (activity is WrongBoxWarningActivity) return
        if (banner != null) {
            updateBanner(currentSeconds())
            return
        }
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val view = LayoutInflater.from(activity)
            .inflate(R.layout.view_rfid_countdown, root, false)
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP
            topMargin = (12 * activity.resources.displayMetrics.density).toInt()
            marginStart = (12 * activity.resources.displayMetrics.density).toInt()
            marginEnd = (12 * activity.resources.displayMetrics.density).toInt()
        }
        root.addView(view, params)

        banner = view
        bannerTitle = view.findViewById(R.id.tvRfidCountdownTitle)
        bannerBody = view.findViewById(R.id.tvRfidCountdownBody)
        bannerProgress = view.findViewById(R.id.pbRfidCountdown)
        updateBanner(currentSeconds())
    }

    private fun updateBanner(seconds: Int) {
        val safeSeconds = seconds.coerceAtLeast(0)
        bannerTitle?.text = appContext?.getString(R.string.rfid_countdown_title) ?: "RFID tap active"
        bannerBody?.text = appContext?.getString(R.string.rfid_countdown_body, safeSeconds)
            ?: "$safeSeconds seconds left to take or return your item."
        bannerProgress?.max = 15
        bannerProgress?.progress = safeSeconds.coerceIn(0, 15)
    }

    private fun hideBanner() {
        val view = banner ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        banner = null
        bannerTitle = null
        bannerBody = null
        bannerProgress = null
    }

    private fun currentSeconds(): Int {
        val remainingMs = computeRemainingMs()
        return ((remainingMs + 999) / 1000).toInt().coerceAtLeast(0)
    }

    private fun endSession(notify: Boolean) {
        sessionActive = false
        correctionWindow = false
        expiresAt = 0L
        handler.removeCallbacks(ticker)
        hideBanner()
        if (notify && !endedToastShown) {
            endedToastShown = true
            appContext?.let { context ->
                Toast.makeText(
                    context,
                    context.getString(R.string.rfid_session_ended),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun stopSession() {
        sessionRegistration?.remove()
        sessionRegistration = null
        lastSessionId = null
        lastRepeatedTapAt = 0L
        sessionActive = false
        correctionWindow = false
        expiresAt = 0L
        handler.removeCallbacks(ticker)
        hideBanner()
    }
}
