package com.example.eldroid_nullpoint.ui.maintenance

import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.example.eldroid_nullpoint.databinding.ActivityMaintenanceBinding
import com.example.eldroid_nullpoint.util.MaintenanceManager

/** Full-screen gate shown to borrowers while the system is under maintenance. */
class MaintenanceActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMaintenanceBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMaintenanceBinding.inflate(layoutInflater)
        setContentView(binding.root)
        renderMessage()

        // Maintenance blocks the borrower app until the admin disables it.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit
        })
    }

    override fun onResume() {
        super.onResume()
        MaintenanceManager.attach(this)
        if (!MaintenanceManager.enabled) {
            finish()
        }
    }

    override fun onDestroy() {
        MaintenanceManager.detach(this)
        super.onDestroy()
    }

    fun renderMessage() {
        binding.tvMaintenanceMessage.text = MaintenanceManager.message
    }
}
