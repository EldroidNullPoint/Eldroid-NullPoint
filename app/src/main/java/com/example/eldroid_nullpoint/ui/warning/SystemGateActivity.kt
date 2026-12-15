package com.example.eldroid_nullpoint.ui.warning

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.example.eldroid_nullpoint.R
import com.example.eldroid_nullpoint.databinding.ActivitySystemGateBinding
import com.example.eldroid_nullpoint.util.SystemGateManager

/**
 * Full-screen status gate:
 *  - TOWER_OFFLINE: SmartDock tower powered off / offline
 *  - PHONE_OFFLINE: borrower device has no internet
 *  - TX_BORROW / TX_RETURN / TX_GENERIC: connection lost mid-transaction
 *
 * Cannot be dismissed by the borrower; it closes automatically when the
 * condition clears (SystemGateManager finishes it).
 */
class SystemGateActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_MODE = "extra_gate_mode"
        private const val EXTRA_CAUSE = "extra_gate_cause"
        const val MODE_TOWER_OFFLINE = "TOWER_OFFLINE"
        const val MODE_PHONE_OFFLINE = "PHONE_OFFLINE"
        const val MODE_TX_BORROW = "TX_BORROW"
        const val MODE_TX_RETURN = "TX_RETURN"
        const val MODE_TX_ACTIVE_LOAN = "TX_ACTIVE_LOAN"
        const val MODE_TX_GENERIC = "TX_GENERIC"
        const val CAUSE_PHONE = "PHONE"
        const val CAUSE_TOWER = "TOWER"

        fun intent(context: Context, mode: String, cause: String = CAUSE_TOWER): Intent =
            Intent(context, SystemGateActivity::class.java)
                .putExtra(EXTRA_MODE, mode)
                .putExtra(EXTRA_CAUSE, cause)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    private lateinit var binding: ActivitySystemGateBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySystemGateBinding.inflate(layoutInflater)
        setContentView(binding.root)
        renderIntent()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        renderIntent()
    }

    private fun renderIntent() {
        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_TX_GENERIC
        val cause = intent.getStringExtra(EXTRA_CAUSE) ?: CAUSE_TOWER
        val fromPhone = cause == CAUSE_PHONE
        val (title, message) = when (mode) {
            MODE_TOWER_OFFLINE -> R.string.gate_title_tower_offline to R.string.gate_msg_tower_offline
            MODE_PHONE_OFFLINE -> R.string.gate_title_phone_offline to R.string.gate_msg_phone_offline
            MODE_TX_BORROW -> R.string.gate_title_tx_offline to
                if (fromPhone) R.string.gate_msg_tx_borrow else R.string.gate_msg_tower_tx_borrow
            MODE_TX_RETURN -> R.string.gate_title_tx_offline to
                if (fromPhone) R.string.gate_msg_tx_return else R.string.gate_msg_tower_tx_return
            MODE_TX_ACTIVE_LOAN -> R.string.gate_title_tx_offline to
                if (fromPhone) R.string.gate_msg_tx_active_loan else R.string.gate_msg_tower_tx_active_loan
            else -> R.string.gate_title_tx_offline to
                if (fromPhone) R.string.gate_msg_tx_generic else R.string.gate_msg_tower_tx_generic
        }
        binding.tvGateTitle.setText(title)
        binding.tvGateMessage.setText(message)
    }

    override fun onDestroy() {
        SystemGateManager.onGateDestroyed(this)
        super.onDestroy()
    }
}
