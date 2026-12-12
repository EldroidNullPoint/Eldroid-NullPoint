package com.example.eldroid_nullpoint.ui.equipment

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityReturnConfirmationBinding
import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.ui.home.HomeActivity
import com.example.eldroid_nullpoint.util.EquipmentImages
import com.example.eldroid_nullpoint.util.TimeFormat

/**
 * Return confirmation receipt shown automatically when the ESP32 firmware
 * detects the user has placed their item back in the box (RFID tap + IR present).
 *
 * No user button press needed — this screen is launched by HomeActivity's
 * IotEventListener when a RETURN transaction is written to Firestore.
 */
class ReturnConfirmationActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_EQUIPMENT_ID = "extra_equipment_id"
        private const val EXTRA_NAME         = "extra_name"
        private const val EXTRA_CATEGORY     = "extra_category"
        private const val EXTRA_BOX          = "extra_box"
        private const val EXTRA_RETURNED_AT  = "extra_returned_at"
        private const val EXTRA_BORROWED_AT  = "extra_borrowed_at"
        private const val EXTRA_IMAGE_DATA   = "extra_image_data"

        fun intent(context: Context, equipment: Equipment, returnedAt: Long, borrowedAt: Long = 0L): Intent =
            Intent(context, ReturnConfirmationActivity::class.java)
                .putExtra(EXTRA_EQUIPMENT_ID, equipment.id)
                .putExtra(EXTRA_NAME,         equipment.name)
                .putExtra(EXTRA_CATEGORY,     equipment.category)
                .putExtra(EXTRA_BOX,          equipment.boxNumber)
                .putExtra(EXTRA_RETURNED_AT,  returnedAt)
                .putExtra(EXTRA_BORROWED_AT,  borrowedAt)
                .putExtra(EXTRA_IMAGE_DATA,   equipment.imageData)

        fun intentFromIot(context: Context, boxNumber: Int, itemName: String, returnedAt: Long, borrowedAt: Long = 0L): Intent =
            Intent(context, ReturnConfirmationActivity::class.java)
                .putExtra(EXTRA_EQUIPMENT_ID, "")
                .putExtra(EXTRA_NAME,         itemName)
                .putExtra(EXTRA_CATEGORY,     "")
                .putExtra(EXTRA_BOX,          boxNumber)
                .putExtra(EXTRA_RETURNED_AT,  returnedAt)
                .putExtra(EXTRA_BORROWED_AT,  borrowedAt)
                .putExtra(EXTRA_IMAGE_DATA,   "")
    }

    private lateinit var binding: ActivityReturnConfirmationBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReturnConfirmationBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val name       = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val category   = intent.getStringExtra(EXTRA_CATEGORY).orEmpty()
        val boxNumber  = intent.getIntExtra(EXTRA_BOX, 0)
        val returnedAt = intent.getLongExtra(EXTRA_RETURNED_AT, 0L)
        val borrowedAt = intent.getLongExtra(EXTRA_BORROWED_AT, 0L)
        val imageData  = intent.getStringExtra(EXTRA_IMAGE_DATA).orEmpty()

        EquipmentImages.bindInto(binding.ivPhoto, name, category, imageData, fallbackPaddingDp = 40)
        binding.tvItemName.text   = name.ifBlank { getString(R.string.label_item) }
        binding.tvBox.text        = getString(R.string.box_label, boxNumber)
        binding.tvReturnedAt.text = TimeFormat.dateTime(returnedAt)

        // Compute and display loan duration if borrowedAt is available
        if (borrowedAt > 0L && returnedAt > borrowedAt) {
            val durationMs = returnedAt - borrowedAt
            binding.tvDuration.text = formatDuration(durationMs)
        } else {
            binding.tvDuration.text = "—"
        }

        binding.btnBackToDashboard.setOnClickListener { goHome() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
    }

    private fun formatDuration(ms: Long): String {
        val totalMinutes = ms / 60_000
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0                -> "${hours}h"
            else                     -> "${minutes}m"
        }
    }

    private fun goHome() {
        val intent = Intent(this, HomeActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        startActivity(intent)
        finish()
    }
}
