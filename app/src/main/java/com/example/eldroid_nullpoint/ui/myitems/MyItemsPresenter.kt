package com.example.eldroid_nullpoint.ui.myitems

import com.example.eldroid_nullpoint.data.BoxRepository
import com.google.firebase.firestore.ListenerRegistration

class MyItemsPresenter(
    private var view: MyItemsContract.View?
) : MyItemsContract.Presenter {

    private var listener: ListenerRegistration? = null
    private var currentUid: String = ""

    override fun onStart(uid: String) {
        currentUid = uid
        if (listener != null) return
        startListening()
    }

    override fun onStop() {
        // Keep listener to avoid flicker on brief pauses (e.g. dialog shown over activity).
    }

    override fun onRetry() {
        stopListening()
        startListening()
    }

    private fun startListening() {
        if (currentUid.isBlank()) return
        view?.showLoading()

        listener = BoxRepository.listenToMyActiveItems(
            uid = currentUid,
            onUpdate = { items ->
                view?.renderItems(items)
                view?.showContent(items.isEmpty())
            },
            onError = { error ->
                view?.showError(error.message ?: "Failed to load your items.")
            }
        )
    }

    private fun stopListening() {
        listener?.remove()
        listener = null
    }

    override fun detach() {
        stopListening()
        view = null
    }
}
