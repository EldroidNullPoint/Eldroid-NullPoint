package com.example.eldroid_nullpoint.ui.landing

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.example.eldroid_nullpoint.databinding.ActivityLandingBinding
import com.example.eldroid_nullpoint.ui.home.HomeActivity
import com.example.eldroid_nullpoint.ui.onboarding.OnboardingActivity
import com.example.eldroid_nullpoint.ui.warning.BlockedActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

/**
 * First screen of the app for a signed-out borrower: the SmartDock artwork on the
 * brand dark green, with a single "Get Started" button into the onboarding flow.
 */
class LandingActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLandingBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLandingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBarInsets()

        binding.btnGetStarted.setOnClickListener {
            // A borrower with a live session skips the tutorial and login and
            // goes straight to the dashboard; everyone else enters onboarding.
            val user = FirebaseAuth.getInstance().currentUser
            if (user == null) {
                startActivity(Intent(this, OnboardingActivity::class.java))
                return@setOnClickListener
            }
            // Auto-login: a blocked account goes to the blocked page instead
            // of Home. If the status lookup fails, fall through to Home (the
            // offline banner + live listener still handle it).
            FirebaseFirestore.getInstance().collection("users").document(user.uid)
                .get(com.google.firebase.firestore.Source.SERVER)
                .addOnSuccessListener { snapshot ->
                    val data = snapshot.data.orEmpty()
                    val accountStatus = data["accountStatus"] as? String ?: ""
                    val blockedReason = data["blockedReason"] as? String ?: ""
                    val statusReason = data["accountStatusReason"] as? String ?: ""
                    if (snapshot.exists() && BlockedActivity.isBlocked(accountStatus, blockedReason)) {
                        FirebaseAuth.getInstance().signOut()
                        startActivity(
                            BlockedActivity.intent(
                                context = this,
                                blockedReason = blockedReason.ifBlank { BlockedActivity.REASON_GENERAL },
                                accountStatusReason = statusReason
                            )
                        )
                    } else {
                        startActivity(Intent(this, HomeActivity::class.java))
                    }
                    finish()
                }
                .addOnFailureListener {
                    startActivity(Intent(this, HomeActivity::class.java))
                    finish()
                }
        }
    }

    /**
     * Keeps the artwork and the button clear of the status bar and the
     * gesture/navigation area, on top of the padding already set in the layout.
     */
    private fun applySystemBarInsets() {
        val root = binding.landingRoot
        val basePaddingTop = root.paddingTop
        val basePaddingBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                top = basePaddingTop + bars.top,
                bottom = basePaddingBottom + bars.bottom
            )
            insets
        }
    }
}
