package com.example.eldroid_nullpoint.ui.warning

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityBlockedBinding
import com.example.eldroid_nullpoint.ui.auth.LoginActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/**
 * Full-screen restriction page for a blocked account.
 *
 * Shown live when the tower blocks the account on a violation timeout, and on
 * every login / auto-login attempt while the account remains blocked. The
 * account is signed out; "Back to Login" (or system back) returns to the login
 * screen so another account can sign in. Only an administrator reinstating the
 * account clears the block.
 */
class BlockedActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_REASON = "extra_blocked_reason"
        private const val EXTRA_STATUS_REASON = "extra_blocked_status_reason"
        private const val EXTRA_BOXES = "extra_blocked_boxes"

        const val REASON_MULTI_REMOVED = "MULTIPLE_ITEMS_REMOVED"
        const val REASON_MULTI_RETURNED = "MULTIPLE_ITEMS_RETURNED"
        const val REASON_WRONG_COMPARTMENT = "WRONG_COMPARTMENT_RETURN"
        const val REASON_WRONG_BOX_WARNINGS = "WRONG_BOX_WARNINGS"
        const val REASON_BORROW_LIMIT = "BORROW_LIMIT_REACHED"
        const val REASON_RETURN_NO_BORROW = "RETURN_WITHOUT_BORROW"
        const val REASON_RETURN_NOT_ALLOWED = "RETURN_NOT_ALLOWED"
        const val REASON_OVERDUE = "OVERDUE_RESTRICTED"
        const val REASON_ALREADY_BLOCKED = "ALREADY_BLOCKED"
        const val REASON_GENERAL = "GENERAL"

        fun intent(
            context: Context,
            blockedReason: String,
            accountStatusReason: String = "",
            boxes: String = ""
        ): Intent = Intent(context, BlockedActivity::class.java)
            .putExtra(EXTRA_REASON, blockedReason.ifBlank { REASON_GENERAL })
            .putExtra(EXTRA_STATUS_REASON, accountStatusReason)
            .putExtra(EXTRA_BOXES, boxes)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        /**
         * True when the account must be sent to the blocked page instead of Home.
         * Only SUSPENDED blocks login; blockedReason is informational so a
         * leftover reason on a reinstated (ACTIVE) account never traps the user.
         */
        fun isBlocked(accountStatus: String, @Suppress("UNUSED_PARAMETER") blockedReason: String): Boolean =
            accountStatus == "SUSPENDED"
    }

    private lateinit var binding: ActivityBlockedBinding
    private var unblockRegistration: ListenerRegistration? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBlockedBinding.inflate(layoutInflater)
        setContentView(binding.root)

        render()
        binding.btnBackToLogin.setOnClickListener { goToLogin() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goToLogin()
        })
        watchForUnblock()
    }

    /** Closes this page automatically once an administrator reinstates the account. */
    private fun watchForUnblock() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        unblockRegistration = FirebaseFirestore.getInstance()
            .collection("users")
            .document(uid)
            .addSnapshotListener { snapshot, _ ->
                if (snapshot == null || !snapshot.exists() || snapshot.metadata.isFromCache) return@addSnapshotListener
                val status = snapshot.getString("accountStatus") ?: ""
                if (status != "SUSPENDED" && !isFinishing) {
                    android.widget.Toast.makeText(
                        this,
                        "Your account has been unblocked. Please log in again.",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                    goToLogin()
                }
            }
    }

    override fun onDestroy() {
        unblockRegistration?.remove()
        unblockRegistration = null
        super.onDestroy()
    }

    private fun render() {
        val reason = intent.getStringExtra(EXTRA_REASON) ?: REASON_GENERAL
        val statusReason = intent.getStringExtra(EXTRA_STATUS_REASON).orEmpty()
        val boxes = intent.getStringExtra(EXTRA_BOXES).orEmpty()

        val title: Int
        val message: Int
        val unblock: Int
        var showTowerNote = false

        when (reason) {
            REASON_MULTI_REMOVED -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_multi_removed
                unblock = R.string.blocked_unblock_multi_removed
                showTowerNote = true
            }
            REASON_MULTI_RETURNED -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_multi_returned
                unblock = R.string.blocked_unblock_multi_returned
                showTowerNote = true
            }
            REASON_WRONG_COMPARTMENT -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_wrong_compartment
                unblock = R.string.blocked_unblock_wrong_compartment
                showTowerNote = true
            }
            REASON_WRONG_BOX_WARNINGS -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_wrong_box_warnings
                unblock = R.string.blocked_unblock_wrong_box_warnings
                showTowerNote = true
            }
            REASON_BORROW_LIMIT -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_borrow_limit
                unblock = R.string.blocked_unblock_borrow_limit
                showTowerNote = true
            }
            REASON_RETURN_NO_BORROW -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_return_no_borrow
                unblock = R.string.blocked_unblock_return_no_borrow
                showTowerNote = true
            }
            REASON_RETURN_NOT_ALLOWED -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_return_not_allowed
                unblock = R.string.blocked_unblock_return_not_allowed
                showTowerNote = true
            }
            REASON_ALREADY_BLOCKED -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_already_blocked
                unblock = R.string.blocked_unblock_already_blocked
                showTowerNote = true
            }
            REASON_OVERDUE -> {
                title = R.string.blocked_restricted_title
                message = R.string.blocked_msg_overdue
                unblock = R.string.blocked_unblock_overdue
            }
            else -> {
                title = R.string.blocked_account_title
                message = R.string.blocked_msg_general
                unblock = R.string.blocked_unblock_general
            }
        }

        binding.tvBlockedTitle.setText(title)
        binding.tvBlockedMessage.setText(message)
        binding.tvBlockedToUnblock.setText(unblock)
        // The generic sentence was removed; still show a tower note or the admin's custom block reason.
        when {
            showTowerNote -> {
                binding.tvBlockedNote.setText(R.string.blocked_do_not_use_tower)
                binding.tvBlockedNote.visibility = android.view.View.VISIBLE
            }
            statusReason.isNotBlank() && statusReason.length <= 220 -> {
                binding.tvBlockedNote.text = statusReason
                binding.tvBlockedNote.visibility = android.view.View.VISIBLE
            }
            else -> binding.tvBlockedNote.visibility = android.view.View.GONE
        }
        if (boxes.isNotBlank()) {
            val formatted = boxes.split(",")
                .mapNotNull { it.trim().toIntOrNull() }
                .joinToString(", ") { getString(R.string.box_label, it) }
            if (formatted.isNotBlank()) {
                binding.tvBlockedDetails.text = getString(R.string.blocked_details_compartments, formatted)
                binding.tvBlockedDetails.visibility = android.view.View.VISIBLE
            }
        }
    }

    private fun goToLogin() {
        // Sign out first so the blocked session cannot be reused.
        try {
            FirebaseAuth.getInstance().signOut()
        } catch (_: Exception) {
        }
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }
}
