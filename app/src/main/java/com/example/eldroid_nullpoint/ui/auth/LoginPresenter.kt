package com.example.eldroid_nullpoint.ui.auth

import com.example.eldroid_nullpoint.model.User
import com.example.eldroid_nullpoint.ui.warning.BlockedActivity
import com.example.eldroid_nullpoint.util.AuthErrors
import com.example.eldroid_nullpoint.util.Validators
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore

class LoginPresenter(
    private var view: LoginContract.View?,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) : LoginContract.Presenter {

    // Guards against a second callback navigating after the first result
    // (e.g. blocked page + late home redirect).
    private var routed = false

    override fun onLoginClicked(email: String, password: String) {
        routed = false
        view?.clearErrors()

        var isValid = true

        val trimmedEmail = email.trim()
        if (trimmedEmail.isBlank()) {
            view?.showEmailError("Email is required")
            isValid = false
        } else if (!Validators.isValidEmail(trimmedEmail)) {
            view?.showEmailError("Enter a valid email address")
            isValid = false
        }

        if (password.isBlank()) {
            view?.showPasswordError("Password is required")
            isValid = false
        }

        if (!isValid) return

        view?.showLoading(true)
        auth.signInWithEmailAndPassword(trimmedEmail, password)
            .addOnCompleteListener { task ->
                view?.showLoading(false)
                if (task.isSuccessful) {
                    val uid = task.result?.user?.uid.orEmpty()
                    routeAfterAuth(uid)
                } else {
                    view?.showPasswordError(resolveSignInError(task.exception))
                }
            }
    }

    /**
     * After credentials succeed, check the borrower profile. A blocked account
     * is signed out and sent to the blocked page instead of Home.
     */
    private fun routeAfterAuth(uid: String) {
        if (routed) return
        if (uid.isBlank()) {
            routed = true
            view?.navigateToHome()
            return
        }
        // Always read the account status from the server (never a stale cache)
        // so a freshly reinstated account can log in immediately.
        firestore.collection("users").document(uid).get(com.google.firebase.firestore.Source.SERVER)
            .addOnSuccessListener { snapshot ->
                if (routed) return@addOnSuccessListener
                routed = true
                val data = snapshot.data.orEmpty()
                val accountStatus = data["accountStatus"] as? String ?: ""
                val blockedReason = data["blockedReason"] as? String ?: ""
                val statusReason = data["accountStatusReason"] as? String ?: ""
                if (snapshot.exists() && BlockedActivity.isBlocked(accountStatus, blockedReason)) {
                    view?.navigateToBlocked(blockedReason.ifBlank { BlockedActivity.REASON_GENERAL }, statusReason)
                } else {
                    view?.navigateToHome()
                }
            }
            .addOnFailureListener {
                // Offline / lookup failure: keep the existing behaviour.
                if (routed) return@addOnFailureListener
                routed = true
                view?.navigateToHome()
            }
    }

    override fun onGoogleTokenReceived(idToken: String) {
        routed = false
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential)
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    val firebaseUser = task.result?.user
                    val nameParts = splitDisplayName(firebaseUser?.displayName)
                    ensureUserDocument(
                        uid = firebaseUser?.uid.orEmpty(),
                        firstName = nameParts.first,
                        lastName = nameParts.second,
                        email = firebaseUser?.email.orEmpty(),
                        provider = "google.com"
                    )
                } else {
                    view?.showLoading(false)
                    view?.showToast(task.exception?.message ?: "Google sign-in failed")
                }
            }
    }

    private fun ensureUserDocument(
        uid: String,
        firstName: String,
        lastName: String,
        email: String,
        provider: String
    ) {
        if (uid.isBlank()) {
            view?.showLoading(false)
            view?.navigateToHome()
            return
        }
        val docRef = firestore.collection("users").document(uid)
        docRef.get()
            .addOnSuccessListener { snapshot ->
                if (!snapshot.exists()) {
                    val user = User(
                        uid = uid,
                        firstName = firstName,
                        lastName = lastName,
                        email = email,
                        provider = provider
                    )
                    docRef.set(user)
                        .addOnSuccessListener {
                            view?.showLoading(false)
                            view?.navigateToHome()
                        }
                        .addOnFailureListener {
                            view?.showLoading(false)
                            view?.navigateToHome()
                        }
                } else {
                    view?.showLoading(false)
                    routeAfterAuth(uid)
                }
            }
            .addOnFailureListener {
                view?.showLoading(false)
                view?.navigateToHome()
            }
    }

    private fun splitDisplayName(displayName: String?): Pair<String, String> {
        if (displayName.isNullOrBlank()) return "" to ""
        val parts = displayName.trim().split(" ", limit = 2)
        return parts.getOrNull(0).orEmpty() to parts.getOrNull(1).orEmpty()
    }

    /**
     * Maps Firebase sign-in exceptions to the same neutral message so the screen
     * cannot be used to probe which emails are registered.
     */
    private fun resolveSignInError(throwable: Throwable?): String {
        return when (throwable) {
            is com.google.firebase.auth.FirebaseAuthInvalidUserException,
            is com.google.firebase.auth.FirebaseAuthInvalidCredentialsException ->
                "Incorrect email or password. Please try again."
            is com.google.firebase.FirebaseNetworkException ->
                "No internet connection. Please check your network."
            is com.google.firebase.FirebaseTooManyRequestsException ->
                "Too many attempts. Please try again later."
            else -> "Login failed. Please try again."
        }
    }

    override fun detach() {
        view = null
    }
}
