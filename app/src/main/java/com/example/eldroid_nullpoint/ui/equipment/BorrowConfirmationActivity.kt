package com.example.eldroid_nullpoint.ui.equipment

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityBorrowConfirmationBinding
import com.example.eldroid_nullpoint.ui.extension.ExtensionRequestActivity
import com.example.eldroid_nullpoint.ui.home.HomeActivity
import com.example.eldroid_nullpoint.util.EquipmentImages
import com.example.eldroid_nullpoint.util.TimeFormat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * FR-05 borrow confirmation receipt. Purely a View — the borrow has already been
 * committed by EquipmentDetailPresenter. This screen only renders the extras.
 */
class BorrowConfirmationActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_EQUIPMENT_ID = "extra_equipment_id"
        private const val EXTRA_NAME = "extra_name"
        private const val EXTRA_CATEGORY = "extra_category"
        private const val EXTRA_BOX = "extra_box"
        private const val EXTRA_BORROWED_AT = "extra_borrowed_at"
        private const val EXTRA_DUE_AT = "extra_due_at"
        private const val EXTRA_IMAGE_DATA = "extra_image_data"
        private const val EXTRA_PURPOSE = "extra_purpose"

        fun intentFromIot(
            context: Context,
            equipment: com.example.eldroid_nullpoint.model.Equipment?,
            boxNumber: Int,
            itemName: String,
            borrowedAt: Long,
            dueAt: Long
        ): Intent = Intent(context, BorrowConfirmationActivity::class.java)
            .putExtra(EXTRA_EQUIPMENT_ID, equipment?.id.orEmpty())
            .putExtra(EXTRA_NAME,         equipment?.name ?: itemName)
            .putExtra(EXTRA_CATEGORY,     equipment?.category.orEmpty())
            .putExtra(EXTRA_BOX,          equipment?.boxNumber ?: boxNumber)
            .putExtra(EXTRA_BORROWED_AT,  borrowedAt)
            .putExtra(EXTRA_DUE_AT,       dueAt)
            .putExtra(EXTRA_IMAGE_DATA,   equipment?.imageData.orEmpty())
            .putExtra(EXTRA_PURPOSE,      "")
    }

    private lateinit var binding: ActivityBorrowConfirmationBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityBorrowConfirmationBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val equipmentId = intent.getStringExtra(EXTRA_EQUIPMENT_ID).orEmpty()
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val category = intent.getStringExtra(EXTRA_CATEGORY).orEmpty()
        val boxNumber = intent.getIntExtra(EXTRA_BOX, 0)
        val borrowedAt = intent.getLongExtra(EXTRA_BORROWED_AT, 0L)
        val dueAt = intent.getLongExtra(EXTRA_DUE_AT, 0L)
        val imageData = intent.getStringExtra(EXTRA_IMAGE_DATA).orEmpty()
        val purpose = intent.getStringExtra(EXTRA_PURPOSE).orEmpty()

        EquipmentImages.bindInto(binding.ivPhoto, name, category, imageData, fallbackPaddingDp = 40)
        binding.tvItemName.text = name.ifBlank { getString(R.string.label_item) }
        binding.tvBox.text = getString(R.string.box_label, boxNumber)
        binding.tvBorrowedAt.text = TimeFormat.dateTime(borrowedAt)
        binding.tvDueAt.text = TimeFormat.dateTime(dueAt)

        // Show borrower's stated purpose
        if (purpose.isNotBlank()) {
            binding.rowPurpose.visibility = android.view.View.VISIBLE
            binding.tvPurpose.text = purpose
        } else {
            binding.rowPurpose.visibility = android.view.View.GONE
        }

        binding.btnConfirmBorrow.setOnClickListener {
            val purpose = binding.etBorrowPurpose.text?.toString()?.trim().orEmpty()
            if (purpose.isBlank()) {
                android.widget.Toast.makeText(
                    this, R.string.error_purpose_required, android.widget.Toast.LENGTH_LONG
                ).show()
                binding.etBorrowPurpose.requestFocus()
                return@setOnClickListener
            }
            acknowledgeBorrowConfirmation(purpose)
            goHome()
        }

        binding.btnExtendTime.setOnClickListener {
            if (equipmentId.isNotBlank()) {
                startActivity(
                    ExtensionRequestActivity.intent(
                        context = this,
                        equipmentId = equipmentId,
                        equipmentName = name,
                        transactionId = "",
                        currentDueAt = dueAt
                    )
                )
            }
        }
    }

    /**
     * Tells the tower that the borrower has confirmed this borrow. While the
     * confirmation is pending the tower keeps monitoring the boxes for
     * additional items removed in the same RFID tap.
     */
    private fun acknowledgeBorrowConfirmation(purpose: String) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        val update = mapOf(
            "borrowConfirmedAt" to System.currentTimeMillis(),
            "borrowPurpose" to purpose.take(200)
        )
        FirebaseFirestore.getInstance()
            .collection("rfidSessions")
            .document(uid)
            .update(update)
            .addOnFailureListener { /* best-effort; tower monitor times out on its own */ }
    }

    private fun goHome() {
        val intent = Intent(this, HomeActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(intent)
        finish()
    }
}
