package com.example.eldroid_nullpoint.ui.equipment

import com.example.eldroid_nullpoint.model.Equipment

interface EquipmentDetailContract {

    interface View {
        fun renderEquipment(equipment: Equipment, currentUid: String)
        fun showBorrowButton(visible: Boolean)
        fun showReturnButton(visible: Boolean)
        /** Show/hide the Request Extension button. Spec §15. */
        fun showExtensionButton(visible: Boolean)
        fun showActionArea(visible: Boolean)
        fun setSubmitting(submitting: Boolean)
        fun showToast(message: String)
        fun showErrorDialog(message: String)
        fun navigateToExtensionRequest(equipmentId: String, equipmentName: String, transactionId: String, currentDueAt: Long)
        /**
         * Show or hide the RFID gate overlay that blurs the action area.
         *
         * When [locked] is true the user hasn't tapped their RFID card yet and
         * the Borrow / Return buttons should be visually obscured and unreachable.
         * When [locked] is false the RFID tap has been confirmed and the action
         * area becomes fully interactive.
         */
        fun showRfidGate(locked: Boolean)
        fun close()
    }

    interface Presenter {
        fun onStart()
        fun onStop()
        fun onBorrowConfirmed(purpose: String)
        fun onReturnConfirmed()
        /** Called when the user tries to borrow/return without an active RFID tap. */
        fun onBorrowWithoutRfid()
        fun detach()
    }
}
