package com.example.eldroid_nullpoint.ui.equipment

import android.content.Context
import android.util.Log
import com.example.eldroid_nullpoint.model.Equipment
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

class EquipmentDetailPresenter(
    private var view: EquipmentDetailContract.View?,
    private val context: Context,
    private val equipmentId: String,
    private val currentUid: String,
    private var borrowerName: String,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) : EquipmentDetailContract.Presenter {

    companion object {
        private const val TAG = "EquipDetailPresenter"
    }

    private var listener: ListenerRegistration? = null
    private var currentEquipment: Equipment? = null

    private var currentTransactionId: String = ""

    override fun onStart() {
        if (equipmentId.isBlank()) {
            view?.close()
            return
        }

        // Guard: don't register a second listener if one is already active.
        if (listener != null) return

        listener = firestore.collection(Equipment.COLLECTION).document(equipmentId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e(TAG, "Snapshot error for $equipmentId", error)
                    view?.showToast(context.getString(com.example.eldroid_nullpoint.R.string.error_action_failed))
                    return@addSnapshotListener
                }
                if (snapshot == null || !snapshot.exists()) {
                    view?.showToast(context.getString(com.example.eldroid_nullpoint.R.string.detail_not_found))
                    view?.close()
                    return@addSnapshotListener
                }
                bind(Equipment.from(snapshot))
            }
    }

    /**
     * No phone-side RFID gate: borrowing and returning happen at the tower.
     */
    override fun onStop() {
        // Do NOT remove the listener on stop — dialogs (confirm borrow/return)
        // trigger onStop/onStart on the Activity. Removing the listener here
        // kills the real-time update and causes a white screen after a return.
        // The listener is only cleaned up in detach() when the screen fully closes.
    }

    override fun onBorrowConfirmed(purpose: String) {
        // Tower-owned action: the app never borrows on behalf of the phone.
        view?.showToast("Go to the SmartDock tower and tap your RFID card, then remove the item.")
    }

    override fun onBorrowWithoutRfid() {
        view?.showToast("Borrowing happens at the tower with your registered RFID card.")
    }

    override fun onReturnConfirmed() {
        view?.showToast("Place the item back in its box at the tower and tap your RFID card.")
    }

    fun loadBorrowerName() {
        if (currentUid.isBlank()) return
        firestore.collection("users").document(currentUid).get()
            .addOnSuccessListener { snapshot ->
                val name = listOf(
                    snapshot.getString("firstName").orEmpty().trim(),
                    snapshot.getString("lastName").orEmpty().trim()
                ).filter { it.isNotBlank() }.joinToString(" ")
                if (name.isNotBlank()) borrowerName = name
            }
    }

    private fun bind(equipment: Equipment) {
        currentEquipment = equipment
        view?.renderEquipment(equipment, currentUid)
        renderActions(equipment)
        // Fetch the active transaction ID so the extension screen can reference it
        if (equipment.isBorrowedBy(currentUid) && currentTransactionId.isBlank()) {
            loadActiveTransactionId(equipment.id)
        }
    }

    private fun loadActiveTransactionId(equipmentId: String) {
        firestore.collection(com.example.eldroid_nullpoint.model.Transaction.COLLECTION)
            .whereEqualTo("uid", currentUid)
            .whereEqualTo("equipmentId", equipmentId)
            .whereEqualTo("type", com.example.eldroid_nullpoint.model.Transaction.TYPE_BORROW)
            .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(1)
            .get()
            .addOnSuccessListener { snapshot ->
                currentTransactionId = snapshot.documents.firstOrNull()?.id.orEmpty()
            }
    }

    private fun renderActions(equipment: Equipment) {
        // Borrow/return are tower-owned; the app never opens them from a button.
        val canBorrow = false
        val canReturn = false

        val canRequestExtension = equipment.isBorrowedBy(currentUid) && equipment.isBorrowed

        view?.showBorrowButton(canBorrow)
        view?.showReturnButton(canReturn)
        view?.showExtensionButton(canRequestExtension)

        val hasAction = canRequestExtension
        view?.showActionArea(hasAction)
        if (!hasAction) view?.showRfidGate(false)
    }

    fun onExtensionClicked() {
        val equipment = currentEquipment ?: return
        view?.navigateToExtensionRequest(
            equipmentId   = equipment.id,
            equipmentName = equipment.name,
            transactionId = currentTransactionId,
            currentDueAt  = equipment.dueAt
        )
    }

    override fun detach() {
        listener?.remove()
        listener = null
        view = null
    }
}
