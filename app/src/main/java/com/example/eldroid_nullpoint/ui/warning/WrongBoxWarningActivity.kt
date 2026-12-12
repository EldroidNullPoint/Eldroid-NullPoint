package com.example.eldroid_nullpoint.ui.warning

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivityWrongBoxWarningBinding
import com.example.eldroid_nullpoint.util.RfidSessionManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/**
 * Full-page wrong-box warning. Shows the misplaced box, the correct box, the
 * warnings remaining before the account is blocked, and the live correction
 * time left.
 *
 * The page closes by itself as soon as the expected box document shows the
 * item returned there. The same screen is used for the blocked state with a
 * large red lock mark.
 */
class WrongBoxWarningActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_ACTUAL_BOX = "extra_actual_box"
        private const val EXTRA_EXPECTED_BOX = "extra_expected_box"
        private const val EXTRA_WARNINGS = "extra_warnings"

        const val MODE_WARNING = "warning"
        const val MODE_BLOCKED = "blocked"

        fun intent(
            context: Context,
            mode: String,
            actualBox: Int,
            expectedBox: Int,
            warnings: Int
        ): Intent = Intent(context, WrongBoxWarningActivity::class.java)
            .putExtra(EXTRA_MODE, mode)
            .putExtra(EXTRA_ACTUAL_BOX, actualBox)
            .putExtra(EXTRA_EXPECTED_BOX, expectedBox)
            .putExtra(EXTRA_WARNINGS, warnings)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private lateinit var binding: ActivityWrongBoxWarningBinding
    private val handler = Handler(Looper.getMainLooper())
    private var tickerRunning = false
    private var equipmentRegistration: ListenerRegistration? = null
    private var finishedByCorrection = false

    private val ticker = object : Runnable {
        override fun run() {
            val seconds = RfidSessionManager.remainingSeconds()
            binding.tvTimeLeft.text = if (seconds > 0) {
                getString(R.string.wrong_box_time_left_value, seconds)
            } else {
                getString(R.string.wrong_box_time_left_ended)
            }
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWrongBoxWarningBinding.inflate(layoutInflater)
        setContentView(binding.root)
        render()
        startTicker()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render()
        startTicker()
    }

    override fun onDestroy() {
        stopTicker()
        equipmentRegistration?.remove()
        equipmentRegistration = null
        if (!finishedByCorrection) {
            // Let the RFID countdown banner show the remaining correction time.
            RfidSessionManager.resumeCountdown()
        }
        super.onDestroy()
    }

    private fun render() {
        val blocked = intent.getStringExtra(EXTRA_MODE) == MODE_BLOCKED
        val actualBox = intent.getIntExtra(EXTRA_ACTUAL_BOX, 0)
        val expectedBox = intent.getIntExtra(EXTRA_EXPECTED_BOX, 0)
        val warnings = intent.getIntExtra(EXTRA_WARNINGS, 0)

        binding.tvWarningTitle.setText(
            if (blocked) R.string.blocked_page_title else R.string.wrong_box_page_title
        )
        binding.tvWarningSubtitle.setText(
            if (blocked) R.string.blocked_page_subtitle else R.string.wrong_box_page_subtitle
        )
        binding.ivWarningMark.setImageResource(
            if (blocked) R.drawable.ic_lock else R.drawable.ic_alert
        )
        binding.warningMarkCircle.setBackgroundResource(
            if (blocked) R.drawable.bg_circle_error_solid else R.drawable.bg_circle_overdue
        )
        binding.ivWarningMark.setColorFilter(
            if (blocked) android.graphics.Color.WHITE else getColor(R.color.error_red)
        )

        val hasBoxes = actualBox > 0 && expectedBox > 0
        binding.cardWarningDetails.visibility = if (hasBoxes) View.VISIBLE else View.GONE

        if (hasBoxes) {
            binding.tvActualBox.text = getString(R.string.box_label, actualBox)
            binding.tvCorrectBox.text = getString(R.string.box_label, expectedBox)
            val remainingWarnings = (3 - warnings).coerceIn(0, 3)
            binding.tvWarningsLeft.text = getString(
                R.string.wrong_box_warnings_left_value,
                remainingWarnings
            )
            binding.tvWarningInstruction.text = if (blocked) {
                getString(R.string.blocked_page_instruction, actualBox, expectedBox)
            } else {
                getString(R.string.wrong_box_instruction, actualBox, expectedBox)
            }
            watchExpectedBox(expectedBox)
        } else {
            binding.tvWarningInstruction.setText(R.string.blocked_generic_body)
        }
    }

    /**
     * Watches the box where the item belongs. When the tower records the
     * return there, the page closes without any button press.
     */
    private fun watchExpectedBox(expectedBox: Int) {
        equipmentRegistration?.remove()
        if (expectedBox <= 0) return

        val boxId = "box_" + expectedBox.toString().padStart(2, '0')
        equipmentRegistration = FirebaseFirestore.getInstance()
            .collection("equipment")
            .document(boxId)
            .addSnapshotListener { snapshot, _ ->
                if (snapshot == null || !snapshot.exists()) return@addSnapshotListener
                val status = snapshot.getString("status").orEmpty()
                val occupied = snapshot.getBoolean("occupied") == true
                val borrowedBy = snapshot.getString("borrowedBy").orEmpty()

                if (!finishedByCorrection &&
                    status == "available" &&
                    occupied &&
                    borrowedBy.isBlank()
                ) {
                    finishedByCorrection = true
                    finish()
                }
            }
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        handler.post(ticker)
    }

    private fun stopTicker() {
        tickerRunning = false
        handler.removeCallbacks(ticker)
    }
}
