package com.example.eldroid_nullpoint.model

import com.google.firebase.firestore.DocumentSnapshot

/**
 * A transaction document written by the ESP32 firmware to `transactions/`.
 *
 * Canonical schema (see DATA_CONTRACT.md):
 *   uid          : String  — Firebase Auth UID of the borrower ("" for anonymous alerts)
 *   equipmentId  : String  — "box_01".."box_10"
 *   boxNumber    : Number
 *   type         : String  — "borrow" | "return" | "alert" | "overdue" | "unauthorized"
 *   timestamp    : Long    — epoch ms
 *   currentDueAt : Long    — epoch ms (0 for return / alert rows)
 *   status       : String  — "ACTIVE" | "COMPLETED" | "ALERT"
 *
 * `from()` also tolerates the legacy tower schema (boxId / borrowerUid / action /
 * dueTime) so old documents keep rendering during migration.
 */
data class IoTTransaction(
    val id: String = "",
    val boxId: String = "",
    val borrowerUid: String = "",
    val action: String = "",
    val timestamp: Long = 0L,
    val dueTime: Long = 0L,
    val status: String = STATUS_ACTIVE
) {
    val isActive: Boolean get() = status == STATUS_ACTIVE
    val isBorrow: Boolean get() = action == ACTION_BORROW
    val isReturn: Boolean get() = action == ACTION_RETURN
    val isAlert: Boolean  get() = status == STATUS_ALERT

    companion object {
        const val COLLECTION = "transactions"

        const val ACTION_BORROW  = "BORROW"
        const val ACTION_RETURN  = "RETURN"
        const val ACTION_ALERT   = "ALERT"

        const val STATUS_ACTIVE    = "ACTIVE"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_ALERT     = "ALERT"

        fun from(doc: DocumentSnapshot): IoTTransaction {
            val equipmentId = doc.getString("equipmentId")
                ?: doc.getString("boxId")
                ?: ""
            val boxNumber = (doc.get("boxNumber") as? Number)?.toInt()
                ?: equipmentId.removePrefix("box_").removePrefix("box").toIntOrNull()
                ?: 0
            val boxId = equipmentId.ifBlank {
                if (boxNumber > 0) String.format("box_%02d", boxNumber) else ""
            }

            val uid = doc.getString("uid")
                ?: doc.getString("borrowerUid")
                ?: ""

            val rawType = doc.getString("type")
                ?: doc.getString("action")
                ?: ""
            val action = when (rawType.lowercase()) {
                "borrow" -> ACTION_BORROW
                "return" -> ACTION_RETURN
                "alert", "overdue", "unauthorized" -> ACTION_ALERT
                else -> rawType.uppercase()
            }

            val status = doc.getString("status") ?: when (action) {
                ACTION_RETURN -> STATUS_COMPLETED
                ACTION_ALERT -> STATUS_ALERT
                else -> STATUS_ACTIVE
            }

            val dueTime = (doc.get("currentDueAt") as? Number)?.toLong()
                ?: (doc.get("dueTime") as? Number)?.toLong()
                ?: (doc.get("dueAt") as? Number)?.toLong()
                ?: (doc.get("originalDueAt") as? Number)?.toLong()
                ?: 0L

            return IoTTransaction(
                id          = doc.id,
                boxId       = boxId,
                borrowerUid = uid,
                action      = action,
                timestamp   = (doc.get("timestamp") as? Number)?.toLong() ?: 0L,
                dueTime     = dueTime,
                status      = status
            )
        }
    }
}
