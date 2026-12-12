package com.example.eldroid_nullpoint.ui.myitems

import com.example.eldroid_nullpoint.model.IoTTransaction

interface MyItemsContract {

    interface View {
        fun showLoading()
        fun showContent(isEmpty: Boolean)
        fun showError(message: String)
        fun renderItems(items: List<IoTTransaction>)
        fun showOfflineBanner(offline: Boolean)
    }

    interface Presenter {
        fun onStart(uid: String)
        fun onStop()
        fun onRetry()
        fun detach()
    }
}
