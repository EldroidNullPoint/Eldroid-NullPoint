package com.example.eldroid_nullpoint.ui.equipment

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityEquipmentDetailBinding
import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.ui.extension.ExtensionRequestActivity
import com.example.eldroid_nullpoint.ui.terms.TermsActivity
import com.example.eldroid_nullpoint.util.EquipmentImages
import com.example.eldroid_nullpoint.util.TimeFormat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.auth.FirebaseAuth

class EquipmentDetailActivity : AppCompatActivity(), EquipmentDetailContract.View {

    companion object {
        private const val EXTRA_EQUIPMENT_ID = "extra_equipment_id"

        fun intent(context: Context, equipmentId: String): Intent =
            Intent(context, EquipmentDetailActivity::class.java)
                .putExtra(EXTRA_EQUIPMENT_ID, equipmentId)
    }

    private lateinit var binding: ActivityEquipmentDetailBinding
    private lateinit var presenter: EquipmentDetailPresenter
    private var currentEquipment: Equipment? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEquipmentDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val equipmentId = intent.getStringExtra(EXTRA_EQUIPMENT_ID).orEmpty()
        if (equipmentId.isBlank()) {
            finish()
            return
        }

        val user = FirebaseAuth.getInstance().currentUser
        val currentUid = user?.uid.orEmpty()
        val borrowerName = user?.displayName.orEmpty()

        presenter = EquipmentDetailPresenter(
            view = this,
            context = this,
            equipmentId = equipmentId,
            currentUid = currentUid,
            borrowerName = borrowerName
        )
        presenter.loadBorrowerName()

        binding.ivBack.setOnClickListener { finish() }
        binding.btnBorrow.setOnClickListener { confirmBorrow() }
        binding.btnReturn.setOnClickListener { confirmReturn() }
        binding.btnRequestExtension.setOnClickListener { presenter.onExtensionClicked() }

        // RFID gate overlay — "View Rules & Regulations" tappable link
        binding.tvRulesLink.setOnClickListener {
            startActivity(TermsActivity.intentReadOnly(this))
        }
    }

    override fun onStart() {
        super.onStart()
        presenter.onStart()
    }

    override fun onStop() {
        super.onStop()
        presenter.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        presenter.detach()
    }

    // ---------------------------------------------------------------
    // Confirm dialogs
    // ---------------------------------------------------------------

    /**
     * Borrow: show a bottom sheet that collects the borrower's stated purpose
     * before committing. Spec §11 — borrower should know the 3-hour limit,
     * and the purpose is stored with the transaction so the admin can see it.
     */
    private fun confirmBorrow() {
        // Guard at the Activity level — presenter also checks rfidUnlocked,
        // but stopping here prevents the bottom sheet from opening at all.
        if (binding.rfidGateOverlay.visibility == View.VISIBLE) {
            presenter.onBorrowWithoutRfid()
            return
        }

        val equipment = currentEquipment ?: return

        val sheet = BottomSheetDialog(this)
        val sheetView = layoutInflater.inflate(R.layout.sheet_borrow_purpose, null)
        sheet.setContentView(sheetView)

        val tvEquipmentName = sheetView.findViewById<android.widget.TextView>(R.id.tvSheetEquipmentName)
        val tvBoxDue        = sheetView.findViewById<android.widget.TextView>(R.id.tvSheetBoxDue)
        val tilPurpose      = sheetView.findViewById<TextInputLayout>(R.id.tilPurpose)
        val etPurpose       = sheetView.findViewById<TextInputEditText>(R.id.etPurpose)
        val btnConfirm      = sheetView.findViewById<android.widget.Button>(R.id.btnSheetConfirm)
        val btnCancel       = sheetView.findViewById<android.widget.Button>(R.id.btnSheetCancel)

        tvEquipmentName.text = equipment.name
        tvBoxDue.text = getString(R.string.sheet_borrow_box_due, equipment.boxNumber)

        btnCancel.setOnClickListener { sheet.dismiss() }

        btnConfirm.setOnClickListener {
            val purpose = etPurpose.text?.toString()?.trim().orEmpty()
            if (purpose.isBlank()) {
                tilPurpose.error = getString(R.string.error_purpose_required)
                return@setOnClickListener
            }
            tilPurpose.error = null
            sheet.dismiss()
            presenter.onBorrowConfirmed(purpose)
        }

        sheet.show()
    }

    private fun confirmReturn() {
        // Guard at the Activity level.
        if (binding.rfidGateOverlay.visibility == View.VISIBLE) {
            presenter.onBorrowWithoutRfid()
            return
        }

        val equipment = currentEquipment ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.return_confirm_title, equipment.name))
            .setMessage(getString(R.string.return_confirm_message, equipment.boxNumber))
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.btn_confirm) { _, _ -> presenter.onReturnConfirmed() }
            .show()
    }

    // ---------------------------------------------------------------
    // EquipmentDetailContract.View
    // ---------------------------------------------------------------

    override fun renderEquipment(equipment: Equipment, currentUid: String) {
        currentEquipment = equipment

        val isMine = equipment.isBorrowedBy(currentUid)
        val isOverdue = equipment.isOverdue()

        binding.tvName.text = equipment.name.ifBlank { getString(R.string.title_equipment_detail) }
        EquipmentImages.bindInto(
            binding.ivPhoto, equipment.name, equipment.category,
            equipment.imageData, fallbackPaddingDp = 60
        )
        // Item Details image frame: show the whole photo centred inside the frame.
        binding.ivPhoto.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER

        // ── Status pill ────────────────────────────────────────────
        // Spec §5.1, §16.6: admin-set unavailable states (maintenance, damaged,
        // sensor_fault, lost, etc.) show "Temporarily Unavailable" to borrowers
        // without exposing internal hardware/admin details.
        val (statusLabel, pillBackground, pillTextColor) = when {
            equipment.isUnderMaintenance -> Triple(
                getString(R.string.status_under_maintenance),
                R.drawable.bg_pill_due_soon,
                R.color.warning_amber
            )
            equipment.isUnavailable -> Triple(
                getString(R.string.status_unavailable),
                R.drawable.bg_pill_neutral,
                R.color.text_secondary
            )
            isMine && isOverdue -> Triple(
                getString(R.string.status_overdue),
                R.drawable.bg_pill_overdue,
                R.color.error_red
            )
            isMine -> Triple(
                getString(R.string.status_yours),
                R.drawable.bg_pill_yours,
                R.color.white
            )
            equipment.isBorrowed -> Triple(
                getString(R.string.status_borrowed),
                R.drawable.bg_pill_neutral,
                R.color.text_secondary
            )
            equipment.isEmpty -> Triple(
                getString(R.string.status_empty),
                R.drawable.bg_pill_neutral,
                R.color.text_secondary
            )
            else -> Triple(
                getString(R.string.status_available),
                R.drawable.bg_pill_available,
                R.color.brand_dark_green
            )
        }
        binding.tvStatusPill.text = statusLabel
        binding.tvStatusPill.setBackgroundResource(pillBackground)
        binding.tvStatusPill.setTextColor(ContextCompat.getColor(this, pillTextColor))

        // ── Hint text ──────────────────────────────────────────────
        binding.tvHint.text = when {
            equipment.isUnderMaintenance ->
                getString(R.string.status_under_maintenance)
            equipment.isUnavailable ->
                getString(R.string.detail_hint_unavailable_maintenance)
            isMine && isOverdue ->
                getString(R.string.detail_hint_overdue, equipment.boxNumber)
            isMine ->
                getString(R.string.detail_hint_return, equipment.boxNumber)
            equipment.isBorrowed ->
                getString(R.string.detail_hint_unavailable, equipment.boxNumber)
            equipment.isEmpty ->
                getString(R.string.detail_hint_empty)
            else ->
                getString(R.string.detail_hint_borrow, equipment.boxNumber)
        }

        // ── Detail rows ────────────────────────────────────────────
        binding.rowCategory.visibility = if (equipment.category.isBlank()) View.GONE else View.VISIBLE
        binding.tvCategory.text = equipment.category
        binding.tvBox.text = getString(R.string.box_label, equipment.boxNumber)

        if (equipment.isBorrowed) {
            binding.rowHolder.visibility = View.VISIBLE
            binding.tvHolder.text = if (isMine) {
                getString(R.string.detail_holder_you)
            } else {
                getString(R.string.detail_holder_other)
            }
        } else {
            binding.rowHolder.visibility = View.GONE
        }

        if (isMine && equipment.borrowedAt > 0L) {
            binding.rowBorrowedAt.visibility = View.VISIBLE
            binding.tvBorrowedAt.text = TimeFormat.dateTime(equipment.borrowedAt)
        } else {
            binding.rowBorrowedAt.visibility = View.GONE
        }

        if (isMine && equipment.dueAt > 0L) {
            binding.rowDueAt.visibility = View.VISIBLE
            binding.tvDueAt.text =
                "${TimeFormat.dateTime(equipment.dueAt)}  ·  ${TimeFormat.dueLabel(equipment.dueAt)}"
            binding.tvDueAt.setTextColor(
                ContextCompat.getColor(this, if (isOverdue) R.color.error_red else R.color.text_primary)
            )
        } else {
            binding.rowDueAt.visibility = View.GONE
        }
    }

    override fun showBorrowButton(visible: Boolean) {
        binding.btnBorrow.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun showReturnButton(visible: Boolean) {
        binding.btnReturn.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun showExtensionButton(visible: Boolean) {
        binding.btnRequestExtension.visibility = if (visible) View.VISIBLE else View.GONE
    }

    override fun showActionArea(visible: Boolean) {
        binding.actionArea.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /**
     * Lock or unlock the action area based on RFID tap state.
     *
     * When [locked]:
     *  - The RFID gate card is shown with the tap-required message
     *  - All action buttons are disabled and dimmed so they cannot be tapped
     *
     * When [!locked]:
     *  - The gate card is hidden
     *  - Buttons are re-enabled at full opacity
     */
    override fun showRfidGate(locked: Boolean) {
        binding.rfidGateOverlay.visibility = if (locked) View.VISIBLE else View.GONE

        // Disable / enable every action button so even if a user finds a way
        // to reach them while the overlay is visible they will not respond.
        binding.btnBorrow.isEnabled          = !locked
        binding.btnReturn.isEnabled          = !locked
        binding.btnRequestExtension.isEnabled = !locked

        binding.btnBorrow.alpha           = if (locked) 0.4f else 1f
        binding.btnReturn.alpha           = if (locked) 0.4f else 1f
        binding.btnRequestExtension.alpha = if (locked) 0.4f else 1f
    }

    override fun setSubmitting(submitting: Boolean) {
        binding.progressAction.visibility = if (submitting) View.VISIBLE else View.GONE
        binding.btnBorrow.isEnabled = !submitting
        binding.btnReturn.isEnabled = !submitting
        binding.btnBorrow.alpha = if (submitting) 0.6f else 1f
        binding.btnReturn.alpha = if (submitting) 0.6f else 1f
    }

    override fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun showErrorDialog(message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.title_action_failed)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    override fun navigateToExtensionRequest(
        equipmentId: String,
        equipmentName: String,
        transactionId: String,
        currentDueAt: Long
    ) {
        startActivity(
            ExtensionRequestActivity.intent(
                this, equipmentId, equipmentName, transactionId, currentDueAt
            )
        )
    }

    override fun close() {
        finish()
    }
}
