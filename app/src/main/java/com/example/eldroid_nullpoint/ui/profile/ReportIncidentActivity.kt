package com.example.eldroid_nullpoint.ui.profile

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityReportIncidentBinding
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Borrower "Report a Happening" form: category + date/time + description
 * (+ optional box). Creates userReports/{id} for the admin dashboard, where the
 * administrator can review the report together with the surveillance footage
 * around occurredAt.
 */
class ReportIncidentActivity : AppCompatActivity() {

    companion object {
        private val CATEGORY_CODES = listOf(
            "SNATCHED_ITEM",
            "WRONG_ATTRIBUTION",
            "UNAUTHORIZED_RFID_USE",
            "WRONG_ITEM_IN_BOX",
            "BOX_HARDWARE_ISSUE",
            "OTHER"
        )

        fun intent(context: Context): Intent = Intent(context, ReportIncidentActivity::class.java)
    }

    private lateinit var binding: ActivityReportIncidentBinding
    private val occurredAt: Calendar = Calendar.getInstance()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReportIncidentBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val labels = listOf(
            getString(R.string.report_category_snatched),
            getString(R.string.report_category_wrong_attribution),
            getString(R.string.report_category_rfid_misuse),
            getString(R.string.report_category_wrong_item),
            getString(R.string.report_category_hardware),
            getString(R.string.report_category_other)
        )
        binding.spinnerReportCategory.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_dropdown_item, labels
        )
        updateTimeButtons()

        binding.btnReportDate.setOnClickListener {
            val picker = DatePickerDialog(
                this,
                { _, year, month, day ->
                    occurredAt.set(Calendar.YEAR, year)
                    occurredAt.set(Calendar.MONTH, month)
                    occurredAt.set(Calendar.DAY_OF_MONTH, day)
                    updateTimeButtons()
                },
                occurredAt.get(Calendar.YEAR),
                occurredAt.get(Calendar.MONTH),
                occurredAt.get(Calendar.DAY_OF_MONTH)
            )
            picker.datePicker.maxDate = System.currentTimeMillis()
            picker.show()
        }
        binding.btnReportTime.setOnClickListener {
            TimePickerDialog(
                this,
                { _, hour, minute ->
                    occurredAt.set(Calendar.HOUR_OF_DAY, hour)
                    occurredAt.set(Calendar.MINUTE, minute)
                    occurredAt.set(Calendar.SECOND, 0)
                    updateTimeButtons()
                },
                occurredAt.get(Calendar.HOUR_OF_DAY),
                occurredAt.get(Calendar.MINUTE),
                DateFormat.is24HourFormat(this)
            ).show()
        }
        binding.ivBack.setOnClickListener { finish() }
        binding.btnSubmitReport.setOnClickListener { submit() }
    }

    private fun updateTimeButtons() {
        val fmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        val tf = SimpleDateFormat("h:mm a", Locale.getDefault())
        binding.btnReportDate.text = fmt.format(occurredAt.time)
        binding.btnReportTime.text = tf.format(occurredAt.time)
    }

    private fun submit() {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            finish()
            return
        }
        val description = binding.etReportDescription.text.toString().trim()
        if (description.length < 10) {
            Toast.makeText(this, R.string.report_need_description, Toast.LENGTH_LONG).show()
            return
        }
        val at = occurredAt.timeInMillis
        if (at > System.currentTimeMillis() + 5 * 60_000L) {
            Toast.makeText(this, R.string.report_future_time, Toast.LENGTH_LONG).show()
            return
        }
        val box = binding.etReportBox.text.toString().trim().toIntOrNull()?.coerceIn(0, 4) ?: 0
        val category = CATEGORY_CODES[
            binding.spinnerReportCategory.selectedItemPosition.coerceIn(0, CATEGORY_CODES.size - 1)
        ]

        binding.btnSubmitReport.isEnabled = false
        binding.progressReport.visibility = View.VISIBLE

        val db = FirebaseFirestore.getInstance()
        val userName = listOfNotNull(
            user.displayName,
            user.email
        ).firstOrNull().orEmpty()

        // Prefer the profile's first/last name when available.
        db.collection("users").document(user.uid).get()
            .addOnSuccessListener { snap ->
                val first = snap.getString("firstName").orEmpty()
                val last = snap.getString("lastName").orEmpty()
                val fullName = "$first $last".trim().ifBlank { userName }
                val report = hashMapOf<String, Any>(
                    "uid" to user.uid,
                    "userName" to fullName,
                    "email" to (snap.getString("email") ?: user.email.orEmpty()),
                    "category" to category,
                    "occurredAt" to at,
                    "description" to description,
                    "boxNumber" to box,
                    "status" to "NEW",
                    "createdAt" to System.currentTimeMillis()
                )
                db.collection("userReports").add(report)
                    .addOnSuccessListener {
                        binding.progressReport.visibility = View.GONE
                        Toast.makeText(this, R.string.report_submit_success, Toast.LENGTH_LONG).show()
                        finish()
                    }
                    .addOnFailureListener {
                        binding.progressReport.visibility = View.GONE
                        binding.btnSubmitReport.isEnabled = true
                        Toast.makeText(this, R.string.report_submit_failed, Toast.LENGTH_LONG).show()
                    }
            }
            .addOnFailureListener {
                binding.progressReport.visibility = View.GONE
                binding.btnSubmitReport.isEnabled = true
                Toast.makeText(this, R.string.report_submit_failed, Toast.LENGTH_LONG).show()
            }
    }
}
