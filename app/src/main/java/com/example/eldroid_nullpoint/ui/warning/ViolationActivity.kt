package com.example.eldroid_nullpoint.ui.warning

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityViolationBinding
import com.example.eldroid_nullpoint.util.RfidSessionManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/**
 * Full-screen transaction violation / restriction page.
 *
 * The ESP32 tower is the single authority for violation state. It writes the
 * violation type, affected compartments and countdown deadline (epoch ms from
 * NTP time) into rfidSessions/{uid}. This screen only renders that state in
 * real time and never starts, extends or resets the countdown itself.
 */
class ViolationActivity : AppCompatActivity() {

    companion object {
        const val TYPE_MULTI_REMOVED = "MULTIPLE_ITEMS_REMOVED"
        const val TYPE_MULTI_RETURNED = "MULTIPLE_ITEMS_RETURNED"
        const val TYPE_WRONG_COMPARTMENT = "WRONG_COMPARTMENT_RETURN"
        const val TYPE_LOAN_LIMIT = "BORROW_LIMIT_REACHED"
        const val TYPE_RETURN_NO_BORROW = "RETURN_WITHOUT_BORROW"
        const val TYPE_RETURN_NOT_ALLOWED = "RETURN_NOT_ALLOWED"
        const val TYPE_BLOCKED = "BLOCKED"

        private const val EXTRA_TYPE = "extra_type"
        private const val EXTRA_BOXES = "extra_boxes"
        private const val EXTRA_EXPECTED_BOX = "extra_expected_box"
        private const val EXTRA_ENDS_AT = "extra_ends_at"
        private const val EXTRA_VIOLATION_ID = "extra_violation_id"
        private const val EXTRA_TOTAL_TAKEN = "extra_total_taken"

        fun intent(
            context: Context,
            type: String,
            boxes: String,
            expectedBox: Int,
            endsAt: Long,
            violationId: String,
            totalTaken: Int = 0
        ): Intent = Intent(context, ViolationActivity::class.java)
            .putExtra(EXTRA_TYPE, type)
            .putExtra(EXTRA_BOXES, boxes)
            .putExtra(EXTRA_EXPECTED_BOX, expectedBox)
            .putExtra(EXTRA_ENDS_AT, endsAt)
            .putExtra(EXTRA_VIOLATION_ID, violationId)
            .putExtra(EXTRA_TOTAL_TAKEN, totalTaken)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private lateinit var binding: ActivityViolationBinding
    private val handler = Handler(Looper.getMainLooper())
    private var sessionRegistration: ListenerRegistration? = null
    private var tickerRunning = false

    private var violationType: String = TYPE_MULTI_REMOVED
    private var violationId: String = ""
    private var expectedBox: Int = 0
    private var endsAt: Long = 0L
    private var boxes: String = ""
    private var totalTaken: Int = 0
    private var serverStatus: String = "ACTIVE"
    private var resolvedAt: Long = 0L
    // Countdown anchored to elapsedRealtime using server timestamps, so a
    // skewed phone/emulator clock cannot distort the 30-second timer.
    private var anchorRemainingMs: Long = 0L
    private var anchorElapsedMs: Long = 0L

    private fun setCountdownAnchor(expiresEpoch: Long, serverUpdatedAt: Long) {
        val remaining = when {
            expiresEpoch > 0L && serverUpdatedAt > 0L -> expiresEpoch - serverUpdatedAt
            expiresEpoch > 0L -> expiresEpoch - System.currentTimeMillis()
            else -> 0L
        }
        anchorRemainingMs = remaining.coerceIn(0L, 300_000L)
        anchorElapsedMs = SystemClock.elapsedRealtime()
    }

    private fun remainingMs(): Long {
        if (anchorElapsedMs == 0L) return (endsAt - System.currentTimeMillis()).coerceAtMost(300_000L)
        return anchorRemainingMs - (SystemClock.elapsedRealtime() - anchorElapsedMs)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!tickerRunning) return
            if (violationType == TYPE_BLOCKED) return
            val remainingMs = remainingMs()
            val seconds = ((remainingMs + 999) / 1000).toInt().coerceAtLeast(0)
            binding.progressViolationTimeLeft.progress = seconds.coerceIn(0, 30)
            binding.tvWaitingLine.visibility = if (remainingMs <= 0 && serverStatus != "EXPIRED") View.VISIBLE else View.GONE
            if (remainingMs > 0) {
                binding.tvViolationTimeLeft.text = seconds.toString()
            } else if (serverStatus == "EXPIRED") {
                binding.tvViolationTimeLeft.text = "0"
            } else {
                binding.tvViolationTimeLeft.text = "0"
                binding.tvVerificationStatus.setText(R.string.violation_status_verifying)
            }
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityViolationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        readExtras(intent)
        render()
        binding.btnViolationBackToDashboard.setOnClickListener { goToDashboard() }
        listenToSession()
        startTicker()
    }

    private fun goToDashboard() {
        val intent = Intent(this, com.example.eldroid_nullpoint.ui.home.HomeActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readExtras(intent)
        render()
        listenToSession()
        startTicker()
    }

    override fun onDestroy() {
        tickerRunning = false
        handler.removeCallbacks(ticker)
        sessionRegistration?.remove()
        sessionRegistration = null
        super.onDestroy()
    }

    private fun readExtras(intent: Intent) {
        violationType = intent.getStringExtra(EXTRA_TYPE) ?: TYPE_MULTI_REMOVED
        boxes = intent.getStringExtra(EXTRA_BOXES).orEmpty()
        expectedBox = intent.getIntExtra(EXTRA_EXPECTED_BOX, 0)
        endsAt = intent.getLongExtra(EXTRA_ENDS_AT, 0L)
        anchorElapsedMs = 0L
        // Initial estimate clamped to the 30 s violation window; the Firestore
        // snapshot immediately re-anchors with the server's updatedAt value.
        anchorRemainingMs = (endsAt - System.currentTimeMillis()).coerceIn(0L, 30_000L)
        anchorElapsedMs = SystemClock.elapsedRealtime()
        violationId = intent.getStringExtra(EXTRA_VIOLATION_ID).orEmpty()
        totalTaken = intent.getIntExtra(EXTRA_TOTAL_TAKEN, 0)
        serverStatus = "ACTIVE"
        resolvedAt = 0L
    }

    private fun render() {
        val blocked = violationType == TYPE_BLOCKED
        val title: Int
        val message: Int
        val instruction: String
        val warning: String
        when (violationType) {
            TYPE_MULTI_REMOVED -> {
                title = R.string.violation_title_multi_removed
                message = R.string.violation_msg_multi_removed
                instruction = getString(R.string.violation_instr_multi_removed)
                warning = getString(R.string.violation_warning)
            }
            TYPE_MULTI_RETURNED -> {
                title = R.string.violation_title_multi_returned
                message = R.string.violation_msg_multi_returned
                instruction = getString(R.string.violation_instr_multi_returned)
                warning = getString(R.string.violation_warning_multi_returned)
            }
            TYPE_WRONG_COMPARTMENT -> {
                title = R.string.violation_title_wrong_compartment
                message = R.string.violation_msg_wrong_compartment
                instruction = getString(R.string.violation_instr_wrong_compartment, expectedBox)
                warning = getString(R.string.violation_warning_wrong_compartment)
            }
            TYPE_LOAN_LIMIT -> {
                title = R.string.violation_title_loan_limit
                message = R.string.violation_msg_loan_limit
                instruction = getString(R.string.violation_instr_loan_limit, firstBoxNumber(boxes), expectedBox)
                warning = getString(R.string.violation_warning_loan_limit)
            }
            TYPE_RETURN_NO_BORROW -> {
                title = R.string.violation_title_return_no_borrow
                message = R.string.violation_msg_return_no_borrow
                instruction = getString(R.string.violation_instr_return_no_borrow, formatBoxes(boxes).ifBlank { "?" })
                warning = getString(R.string.violation_warning_return_no_borrow)
            }
            TYPE_RETURN_NOT_ALLOWED -> {
                title = R.string.violation_title_return_not_allowed
                message = R.string.violation_msg_return_not_allowed
                instruction = getString(R.string.violation_instr_return_not_allowed, formatBoxes(boxes).ifBlank { "?" })
                warning = getString(R.string.violation_warning_return_not_allowed)
            }
            else -> {
                title = R.string.violation_title_blocked
                message = R.string.violation_msg_blocked
                instruction = getString(R.string.violation_instr_blocked)
                warning = getString(R.string.violation_warning)
            }
        }
        binding.tvViolationTitle.setText(title)
        binding.tvViolationMessage.setText(message)
        binding.tvViolationInstruction.text = instruction
        binding.tvViolationWarning.text = warning
        binding.ivViolationMark.setImageResource(if (blocked) R.drawable.ic_lock else R.drawable.ic_alert)
        binding.violationHero.setBackgroundResource(
            if (blocked) R.drawable.bg_status_red else R.drawable.bg_status_red
        )
        binding.violationMarkCircle.setBackgroundResource(
            if (blocked) R.drawable.bg_circle_error_solid else R.drawable.bg_halo_red
        )
        binding.ivViolationMark.setColorFilter(getColor(R.color.sd_red))
        binding.tvCountdownHelper.setText(
            if (violationType == TYPE_WRONG_COMPARTMENT) {
                getString(R.string.wrong_box_countdown_helper, expectedBox)
            } else {
                getString(R.string.violation_countdown_helper)
            }
        )

        if (violationType == TYPE_RETURN_NO_BORROW || violationType == TYPE_RETURN_NOT_ALLOWED) {
            binding.tvDetectedBoxesLabel.setText(R.string.violation_placed_in)
            binding.tvDetectedBoxes.text = if (boxes.isNotBlank()) formatBoxes(boxes) else "-"
            binding.tvAdditionalCountLabel.setText(R.string.violation_items_detected)
            binding.tvAdditionalCount.text =
                boxes.split(",").count { it.trim().isNotEmpty() }.toString()
        } else if (violationType == TYPE_LOAN_LIMIT) {
            binding.tvDetectedBoxesLabel.setText(R.string.violation_loan_limit_taken_from)
            binding.tvDetectedBoxes.text = if (boxes.isNotBlank()) formatBoxes(boxes) else "-"
            binding.tvAdditionalCountLabel.setText(R.string.violation_loan_limit_borrowed_item)
            binding.tvAdditionalCount.text = if (expectedBox > 0) getString(R.string.box_label, expectedBox) else "-"
        } else if (violationType == TYPE_WRONG_COMPARTMENT) {
            binding.tvDetectedBoxesLabel.setText(R.string.wrong_compartment_wrong_label)
            binding.tvDetectedBoxes.text = if (boxes.isNotBlank()) formatBoxes(boxes) else "-"
            binding.tvAdditionalCountLabel.setText(R.string.wrong_compartment_correct_label)
            binding.tvAdditionalCount.text = if (expectedBox > 0) getString(R.string.box_label, expectedBox) else "-"
        } else {
            binding.tvDetectedBoxesLabel.setText(R.string.violation_detected_compartments)
            binding.tvDetectedBoxes.text = if (boxes.isNotBlank()) formatBoxes(boxes) else "-"
            val extraCount = boxes.split(",").count { it.trim().isNotEmpty() }
            if (violationType == TYPE_MULTI_REMOVED) {
                // Total taken = the one authorized item + every additional item.
                val total = if (totalTaken > 0) totalTaken else extraCount + 1
                binding.tvAdditionalCountLabel.setText(R.string.violation_total_taken)
                binding.tvAdditionalCount.text = total.toString()
            } else {
                binding.tvAdditionalCountLabel.setText(R.string.violation_items_detected)
                binding.tvAdditionalCount.text = extraCount.toString()
            }
        }
        binding.tvVerificationStatus.text = when {
            blocked -> getString(R.string.blocked_generic_body)
            violationType == TYPE_LOAN_LIMIT -> getString(R.string.violation_status_loan_limit_waiting)
            violationType == TYPE_RETURN_NO_BORROW -> getString(R.string.violation_status_return_no_borrow_waiting)
            violationType == TYPE_RETURN_NOT_ALLOWED -> getString(R.string.violation_status_return_not_allowed_waiting)
            violationType == TYPE_WRONG_COMPARTMENT ->
                getString(R.string.violation_status_wrong_move, firstBoxNumber(boxes), expectedBox)
            else -> getString(R.string.violation_status_waiting)
        }
        if (blocked) {
            binding.tvViolationWarning.visibility = View.GONE
        }
    }

    private fun firstBoxNumber(csv: String): Int =
        csv.split(",").firstNotNullOfOrNull { it.trim().toIntOrNull() } ?: 0

    private fun formatBoxes(csv: String): String =
        csv.split(",").mapNotNull { it.trim().toIntOrNull() }
            .joinToString(", ") { getString(R.string.box_label, it) }

    private fun listenToSession() {
        sessionRegistration?.remove()
        if (violationType == TYPE_BLOCKED) return
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        sessionRegistration = FirebaseFirestore.getInstance()
            .collection("rfidSessions")
            .document(uid)
            .addSnapshotListener { snapshot, _ ->
                val data = snapshot?.data ?: return@addSnapshotListener
                val remoteId = data["violationId"] as? String ?: ""
                if (violationId.isNotBlank() && remoteId.isNotBlank() && remoteId != violationId) return@addSnapshotListener

                val status = data["violationStatus"] as? String ?: ""
                val active = data["violationActive"] == true
                val remoteBoxes = data["violationBoxes"] as? String ?: ""
                val remoteTotal = (data["totalTaken"] as? Number)?.toInt() ?: 0
                val remoteEnds = (data["violationEndsAt"] as? Number)?.toLong() ?: 0L
                val serverUpdatedAt = (data["updatedAt"] as? Number)?.toLong() ?: 0L
                val pendingBox = (data["pendingBorrowBox"] as? Number)?.toInt() ?: 0
                if (remoteEnds > 0L) {
                    endsAt = remoteEnds
                    if (serverUpdatedAt > 0L) setCountdownAnchor(remoteEnds, serverUpdatedAt)
                }
                if (status.isNotBlank()) serverStatus = status
                if (remoteBoxes != boxes || remoteTotal != totalTaken) {
                    boxes = remoteBoxes
                    if (remoteTotal > 0) totalTaken = remoteTotal
                    if (violationType != TYPE_WRONG_COMPARTMENT) {
                        binding.tvDetectedBoxes.text = if (boxes.isNotBlank()) formatBoxes(boxes) else "-"
                        val extraCount = boxes.split(",").count { it.trim().isNotEmpty() }
                        binding.tvAdditionalCount.text = when {
                            violationType == TYPE_MULTI_REMOVED && totalTaken > 0 -> totalTaken.toString()
                            status == "RESET" || status == "RESOLVED" -> "0"
                            else -> extraCount.toString()
                        }
                    }
                }
                // Live guidance while the violation is still active.
                if (active && status == "ACTIVE") {
                    val extraCount = boxes.split(",").count { it.trim().isNotEmpty() }
                    when {
                        violationType == TYPE_MULTI_REMOVED && extraCount == 0 && pendingBox > 0 ->
                            binding.tvVerificationStatus.text =
                                getString(R.string.violation_status_return_first, pendingBox)
                        violationType == TYPE_MULTI_RETURNED ->
                            binding.tvVerificationStatus.setText(R.string.violation_status_take_out_all)
                        violationType == TYPE_WRONG_COMPARTMENT && extraCount == 0 ->
                            binding.tvVerificationStatus.text =
                                getString(R.string.violation_status_wrong_removed, expectedBox)
                    }
                }
                applyStatus(status, active)
            }
    }

    private fun applyStatus(status: String, active: Boolean) {
        when {
            status == "MAINTENANCE" -> {
                // Tower entered maintenance: violation cancelled silently.
                tickerRunning = false
                handler.removeCallbacks(ticker)
                if (!isFinishing) finish()
            }
            status == "RESET" -> {
                // Full reset: nothing recorded; borrower must tap again.
                tickerRunning = false
                handler.removeCallbacks(ticker)
                if (violationType == TYPE_LOAN_LIMIT) {
                    binding.tvViolationTitle.setText(R.string.violation_title_loan_limit_cleared)
                    binding.tvViolationMessage.setText(R.string.violation_msg_loan_limit_cleared)
                    binding.cardViolationCountdown.visibility = View.GONE
                } else {
                    binding.tvViolationTitle.setText(R.string.violation_title_fixed)
                    binding.tvViolationMessage.setText(R.string.violation_status_reset)
                    binding.tvViolationTimeLeft.setText(R.string.violation_time_fixed)
                }
                binding.tvViolationInstruction.visibility = View.GONE
                binding.tvViolationWarning.visibility = View.GONE
                binding.tvVerificationStatus.visibility = View.GONE
                binding.btnViolationBackToDashboard.visibility = View.VISIBLE
            }
            status == "RESOLVED" && violationType == TYPE_WRONG_COMPARTMENT -> {
                // Item was moved into the correct compartment: show the
                // corrected-return thank-you page until "Back to Dashboard".
                tickerRunning = false
                handler.removeCallbacks(ticker)
                binding.tvViolationTitle.setText(R.string.violation_title_wrong_compartment_corrected)
                binding.tvViolationMessage.setText(R.string.violation_msg_wrong_compartment_corrected)
                binding.violationHero.setBackgroundResource(R.drawable.bg_status_mint)
                binding.tvViolationTitle.setTextColor(getColor(R.color.sd_forest))
                binding.tvWaitingLine.visibility = View.GONE
                binding.tvViolationMessage.setTextColor(getColor(R.color.sd_ink))
                binding.ivViolationMark.setImageResource(R.drawable.ic_check_circle)
                binding.cardViolationCountdown.visibility = View.GONE
                binding.tvViolationInstruction.visibility = View.GONE
                binding.tvViolationWarning.visibility = View.GONE
                binding.tvVerificationStatus.visibility = View.GONE
                binding.btnViolationBackToDashboard.visibility = View.VISIBLE
            }
            status == "RESOLVED" && violationType == TYPE_LOAN_LIMIT -> {
                // Extra item put back: the same return session continues so the
                // borrower can return their borrowed item (wrong/correct box).
                tickerRunning = false
                handler.removeCallbacks(ticker)
                binding.tvViolationTitle.setText(R.string.violation_title_loan_limit_cleared)
                binding.tvViolationMessage.text =
                    getString(R.string.violation_msg_loan_limit_continue, expectedBox)
                binding.cardViolationCountdown.visibility = View.GONE
                binding.tvViolationInstruction.visibility = View.GONE
                binding.tvViolationWarning.visibility = View.GONE
                binding.tvVerificationStatus.visibility = View.GONE
                finishAfter(2500L)
            }
            status == "RESOLVED" -> {
                binding.tvVerificationStatus.setText(R.string.violation_status_corrected)
                finishAfter(2500L)
            }
            status == "EXPIRED" -> {
                // Timeout: always continue to the real blocked page (with
                // Back to Login) instead of leaving a frozen violation page.
                tickerRunning = false
                handler.removeCallbacks(ticker)
                val reason = when (violationType) {
                    TYPE_MULTI_REMOVED -> BlockedActivity.REASON_MULTI_REMOVED
                    TYPE_MULTI_RETURNED -> BlockedActivity.REASON_MULTI_RETURNED
                    TYPE_WRONG_COMPARTMENT -> BlockedActivity.REASON_WRONG_COMPARTMENT
                    TYPE_LOAN_LIMIT -> BlockedActivity.REASON_BORROW_LIMIT
                    TYPE_RETURN_NO_BORROW -> BlockedActivity.REASON_RETURN_NO_BORROW
                    TYPE_RETURN_NOT_ALLOWED -> BlockedActivity.REASON_RETURN_NOT_ALLOWED
                    else -> BlockedActivity.REASON_GENERAL
                }
                try {
                    startActivity(BlockedActivity.intent(this, reason, "", boxes))
                    com.google.firebase.auth.FirebaseAuth.getInstance().signOut()
                } catch (_: Exception) {
                }
                finish()
            }
            else -> {
                if (!tickerRunning) startTicker()
            }
        }
    }

    private fun finishAfter(delayMs: Long) {
        if (resolvedAt != 0L) return
        resolvedAt = System.currentTimeMillis()
        tickerRunning = false
        handler.removeCallbacks(ticker)
        handler.postDelayed({
            if (!isFinishing) {
                RfidSessionManager.resumeCountdown()
                finish()
            }
        }, delayMs)
    }

    private fun startTicker() {
        if (violationType == TYPE_BLOCKED) return
        if (tickerRunning) return
        tickerRunning = true
        handler.post(ticker)
    }
}
