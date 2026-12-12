package com.example.eldroid_nullpoint.data

import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.model.IoTTransaction
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/**
 * Read-only Firestore access for the borrower's active IoT loans.
 *
 * The Android app never writes box or loan state — that is the tower's job.
 */
object BoxRepository {

    private val db: FirebaseFirestore get() = FirebaseFirestore.getInstance()

    // -------------------------------------------------------------------------
    // "My Items" — active IoT borrows for the signed-in user
    // -------------------------------------------------------------------------

    /**
     * Real-time listener for the current borrower's active loans.
     *
     * Business truth lives in `equipment`, so this reads
     * `equipment` where `borrowedBy == uid` and maps each borrowed box into the
     * IoTTransaction shape the My Items UI renders. This avoids depending on
     * the append-only transaction log and needs no composite index.
     *
     * @param uid      Firebase Auth UID of the signed-in user
     * @param onUpdate called on every snapshot update
     * @param onError  called on Firestore error
     */
    fun listenToMyActiveItems(
        uid: String,
        onUpdate: (List<IoTTransaction>) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration {
        return db.collection(Equipment.COLLECTION)
            .whereEqualTo("borrowedBy", uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    onError(error)
                    return@addSnapshotListener
                }
                val items = snapshot?.documents
                    ?.mapNotNull { doc ->
                        val equipment = Equipment.from(doc)
                        if (!equipment.isBorrowedBy(uid)) return@mapNotNull null
                        IoTTransaction(
                            id          = equipment.id,
                            boxId       = equipment.id,
                            borrowerUid = equipment.borrowedBy,
                            action      = IoTTransaction.ACTION_BORROW,
                            timestamp   = equipment.borrowedAt,
                            dueTime     = equipment.dueAt,
                            status      = IoTTransaction.STATUS_ACTIVE
                        )
                    }
                    ?.sortedByDescending { it.timestamp }
                    .orEmpty()
                onUpdate(items)
            }
    }
}
