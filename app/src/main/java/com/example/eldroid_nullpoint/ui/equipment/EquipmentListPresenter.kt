package com.example.eldroid_nullpoint.ui.equipment

import com.example.eldroid_nullpoint.model.Equipment
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

class EquipmentListPresenter(
    private var view: EquipmentListContract.View?,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) : EquipmentListContract.Presenter {

    private var listener: ListenerRegistration? = null
    private var currentUid: String = ""

    override fun onStart(uid: String) {
        currentUid = uid
        startListening()
    }

    override fun onStop() {
        stopListening()
    }

    override fun onRetry() {
        stopListening()
        startListening()
    }

    private fun startListening() {
        if (listener != null) return
        view?.showLoading()

        listener = firestore.collection(Equipment.COLLECTION)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    view?.showError()
                    return@addSnapshotListener
                }
                val equipment = snapshot?.documents
                    ?.map { Equipment.from(it) }
                    ?.sortedBy { it.boxNumber }
                    .orEmpty()

                render(equipment)
            }
    }

    private fun render(equipment: List<Equipment>) {
        view?.renderEquipment(equipment, false)
        view?.showContent(equipment.isEmpty())

        val subtitle = if (equipment.isEmpty()) {
            "All SmartDock boxes"
        } else {
            "${equipment.count { it.isBorrowable() }} of ${equipment.size} available"
        }
        view?.updateSubtitle(subtitle)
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
