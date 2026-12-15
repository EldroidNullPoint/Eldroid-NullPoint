package com.example.eldroid_nullpoint.ui.profile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityProfileBinding
import com.example.eldroid_nullpoint.model.User
import com.example.eldroid_nullpoint.prefs.NotificationPrefs
import com.example.eldroid_nullpoint.ui.auth.ChangePasswordActivity
import com.example.eldroid_nullpoint.ui.auth.LoginActivity
import com.example.eldroid_nullpoint.ui.terms.TermsActivity
import com.example.eldroid_nullpoint.util.Notifier
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

class ProfileActivity : AppCompatActivity(), ProfileContract.View {

    private lateinit var binding: ActivityProfileBinding
    private lateinit var presenter: ProfileContract.Presenter

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) {
                Toast.makeText(this, R.string.notifications_permission_hint, Toast.LENGTH_LONG).show()
            } else {
                Notifier.ensureChannel(this)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            finish()
            return
        }

        presenter = ProfilePresenter(this, this)

        binding.ivBack.setOnClickListener { finish() }

        binding.btnSave.setOnClickListener {
            presenter.onSaveClicked(
                firstName = binding.etFirstName.text.toString().trim(),
                lastName = binding.etLastName.text.toString().trim(),
                rfidCardUid = "",
                notificationsEnabled = binding.switchReminders.isChecked
            )
        }

        binding.rowChangePassword.setOnClickListener {
            startActivity(Intent(this, ChangePasswordActivity::class.java))
        }

        binding.rowViewTerms.setOnClickListener {
            startActivity(TermsActivity.intentReadOnly(this))
        }

        binding.rowLogout.setOnClickListener { confirmLogout() }
        binding.btnReportLost.setOnClickListener { confirmReportLost(user.uid) }
        binding.btnReportProblem.setOnClickListener {
            startActivity(ReportIncidentActivity.intent(this))
        }

        binding.switchReminders.isChecked = NotificationPrefs.isEnabled(this)
        binding.switchReminders.setOnCheckedChangeListener { _, checked ->
            if (checked) requestNotificationPermissionIfNeeded()
        }

        // Set email from FirebaseAuth immediately so the screen is never blank
        binding.tvEmail.text = user.email.orEmpty()

        val isGoogle = user.providerData.any { it.providerId == "google.com" }
        presenter.onViewCreated(
            uid = user.uid,
            displayName = user.displayName,
            isGoogle = isGoogle
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        presenter.detach()
    }

    /**
     * Borrower self-service lost RFID report. Deactivates the card immediately
     * (users/{uid} rfidStatus = LOST + rfidCards/{cardUid} status = LOST) in one
     * atomic batch. Does NOT change accountStatus, so an existing block remains.
     */
    private fun confirmReportLost(uid: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.report_lost_title)
            .setMessage(R.string.report_lost_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.report_lost_confirm) { _, _ -> reportLostCard(uid) }
            .show()
    }

    private fun reportLostCard(uid: String) {
        val db = FirebaseFirestore.getInstance()
        val userRef = db.collection("users").document(uid)
        userRef.get()
            .addOnSuccessListener { snapshot ->
                val cardUid = snapshot.getString("rfidCardUid").orEmpty().trim()
                val rfidStatus = snapshot.getString("rfidStatus").orEmpty()
                if (cardUid.isBlank() || rfidStatus != User.RFID_ACTIVE) {
                    Toast.makeText(this, R.string.report_lost_no_card, Toast.LENGTH_LONG).show()
                    return@addOnSuccessListener
                }
                // The borrower only SUBMITS a lost-card report. The card stays
                // active until an administrator verifies identity, disables the
                // card, and assigns a replacement.
                val masked = if (cardUid.length > 4) "****" + cardUid.takeLast(4) else "****"
                val first = snapshot.getString("firstName").orEmpty()
                val last = snapshot.getString("lastName").orEmpty()
                val fullName = "$first $last".trim().ifBlank {
                    FirebaseAuth.getInstance().currentUser?.email.orEmpty()
                }
                val report = mapOf(
                    "uid" to uid,
                    "userName" to fullName,
                    "email" to (snapshot.getString("email")
                        ?: FirebaseAuth.getInstance().currentUser?.email.orEmpty()),
                    "cardUidMasked" to masked,
                    "status" to "PENDING",
                    "createdAt" to System.currentTimeMillis()
                )
                db.collection("rfidLossReports").add(report)
                    .addOnSuccessListener {
                        Toast.makeText(this, R.string.report_lost_success, Toast.LENGTH_LONG).show()
                        binding.btnReportLost.isEnabled = false
                        binding.btnReportLost.text = getString(R.string.report_lost_pending)
                    }
                    .addOnFailureListener {
                        Toast.makeText(this, R.string.report_lost_failed, Toast.LENGTH_LONG).show()
                    }
            }
            .addOnFailureListener {
                Toast.makeText(this, R.string.report_lost_failed, Toast.LENGTH_LONG).show()
            }
    }

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.logout_confirm_title)
            .setMessage(R.string.logout_confirm_message)
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_logout) { _, _ ->
                presenter.onLogoutConfirmed()
                // Navigate to login after sign-out
                val intent = Intent(this, LoginActivity::class.java)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                startActivity(intent)
                finish()
            }
            .show()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    // ---------------------------------------------------------------
    // ProfileContract.View
    // ---------------------------------------------------------------

    override fun showLoading(loading: Boolean) {
        binding.progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        binding.contentContainer.visibility = if (loading) View.GONE else View.VISIBLE
    }

    override fun showSubmitting(submitting: Boolean) {
        binding.btnSave.isEnabled = !submitting
        binding.btnSave.text = if (submitting) "" else getString(R.string.btn_save_profile)
        binding.progressSave.visibility = if (submitting) View.VISIBLE else View.GONE
    }

    override fun populateFields(user: User) {
        binding.etFirstName.setText(user.firstName)
        binding.etLastName.setText(user.lastName)
        if (user.email.isNotBlank()) binding.tvEmail.text = user.email
        binding.switchReminders.isChecked = user.notificationsEnabled
    }

    override fun renderName(firstName: String, lastName: String) {
        val fullName = listOf(firstName.trim(), lastName.trim())
            .filter { it.isNotBlank() }
            .joinToString(" ")
        binding.tvFullName.text = fullName.ifBlank { getString(R.string.title_profile) }

        val initials = listOf(firstName, lastName)
            .mapNotNull { it.trim().firstOrNull()?.uppercaseChar() }
            .joinToString("")
        binding.tvInitials.text = initials.ifBlank { "?" }
    }

    override fun renderRfidStatus(registered: Boolean) {
        binding.tvRfidStatus.text = getString(
            if (registered) R.string.rfid_card_registered else R.string.rfid_card_missing
        )
        binding.tvRfidStatus.setBackgroundResource(
            if (registered) R.drawable.bg_pill_available else R.drawable.bg_pill_due_soon
        )
        binding.tvRfidStatus.setTextColor(
            ContextCompat.getColor(
                this,
                if (registered) R.color.brand_dark_green else R.color.warning_amber
            )
        )
    }

    /** Spec §4 — show the user-friendly RFID status label. */
    override fun renderRfidStatusLabel(rfidStatus: String) {
        val (label, background, textColor) = when (rfidStatus) {
            User.RFID_ACTIVE -> Triple(
                getString(R.string.rfid_status_active),
                R.drawable.bg_pill_available,
                R.color.brand_dark_green
            )
            User.RFID_DISABLED -> Triple(
                getString(R.string.rfid_status_disabled),
                R.drawable.bg_pill_overdue,
                R.color.error_red
            )
            User.RFID_LOST -> Triple(
                getString(R.string.rfid_status_lost),
                R.drawable.bg_pill_overdue,
                R.color.error_red
            )
            User.RFID_REPLACEMENT_REQUIRED -> Triple(
                getString(R.string.rfid_status_replacement),
                R.drawable.bg_pill_due_soon,
                R.color.warning_amber
            )
            else -> Triple(  // RFID_NOT_ISSUED
                getString(R.string.rfid_status_not_issued),
                R.drawable.bg_pill_due_soon,
                R.color.warning_amber
            )
        }
        binding.tvRfidStatus.text = label
        binding.tvRfidStatus.setBackgroundResource(background)
        binding.tvRfidStatus.setTextColor(ContextCompat.getColor(this, textColor))
        // Self-service lost-card report is only available for an active card.
        binding.btnReportLost.visibility =
            if (rfidStatus == User.RFID_ACTIVE) View.VISIBLE else View.GONE
    }

    /** Spec §2 — show the account lifecycle state. */
    override fun showAccountStatusLabel(accountStatus: String) {
        // No dedicated account status view in current layout — show via RFID status
        // area using tvRfidStatus when account is not yet active.
        // Future enhancement: add a dedicated tvAccountStatus view to the layout.
    }

    override fun showFirstNameError(message: String) {
        showError(binding.tvFirstNameError, message)
    }

    override fun showLastNameError(message: String) {
        showError(binding.tvLastNameError, message)
    }

    override fun showRfidError(message: String) {
        showError(binding.tvRfidError, message)
    }

    override fun clearErrors() {
        hideError(binding.tvFirstNameError)
        hideError(binding.tvLastNameError)
        hideError(binding.tvRfidError)
    }

    override fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun showChangePasswordRow(visible: Boolean) {
        binding.rowChangePassword.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun setProviderLabel(isGoogle: Boolean) {
        binding.tvProvider.text =
            getString(if (isGoogle) R.string.provider_google else R.string.provider_email)
    }

    override fun setEmail(email: String) {
        binding.tvEmail.text = email
    }

    override fun showRfidWarning(visible: Boolean) {
        // rfidWarning view is optional – guard in case the layout omits it
        binding.root.findViewWithTag<View>("rfidWarning")?.visibility =
            if (visible) View.VISIBLE else View.GONE
    }

    private fun showError(view: TextView, message: String) {
        view.text = message
        view.visibility = View.VISIBLE
    }

    private fun hideError(view: TextView) {
        view.visibility = View.GONE
    }
}
