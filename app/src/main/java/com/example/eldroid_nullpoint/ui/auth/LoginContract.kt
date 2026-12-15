package com.example.eldroid_nullpoint.ui.auth

interface LoginContract {

    interface View {
        fun showLoading(loading: Boolean)
        fun showEmailError(message: String)
        fun showPasswordError(message: String)
        fun clearErrors()
        fun navigateToHome()
        fun navigateToBlocked(blockedReason: String, statusReason: String)
        fun navigateToTerms()
        fun showToast(message: String)
    }

    interface Presenter {
        fun onLoginClicked(email: String, password: String)
        fun onGoogleTokenReceived(idToken: String)
        fun detach()
    }
}
