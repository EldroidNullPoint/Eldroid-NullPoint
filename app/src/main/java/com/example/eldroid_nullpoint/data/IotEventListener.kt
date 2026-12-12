package com.example.eldroid_nullpoint.data

import android.util.Log
import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.model.IoTTransaction
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/**
 * Listens for firmware-written BORROW and RETURN transactions in real time.
 *
 * When the ESP32 detects an RFID tap followed by an IR state change it writes
 * a new document to `transactions/` with the IoT schema (borrowerUid, action,
 * status).  This listener watches for those documents and fires callbacks so
 * the app can show automatic confirmation screens without the user pressing
 * any button.
 *
 * Gate: only events whose [IoTTransaction.timestamp] >= [sessionStartMs] are
 * processed — this prevents old transactions from firing on app launch.
 *
 * Usage:
 *   IotEventListener.start(uid, sessionStartMs, onBorrow, onReturn)
 *   IotEventListener.stop()
 */
object IotEventListener {

    private const val TAG = "IotEventListener"

    private var listenerReg: ListenerRegistration? = null
    private var activeUid: String = ""
    private val processedIds = mutableSetOf<String>()

    /**
     * Start listening for IoT borrow/return events for [uid].
     *
     * @param uid           Firebase Auth UID of the signed-in user.
     * @param sessionStartMs Epoch ms — only transactions after this time are acted on.
     * @param onBorrow      Called with the IoTTransaction when firmware confirms a borrow.
     *                      Also receives the matching Equipment if found, else null.
     * @param onReturn      Called with the IoTTransaction when firmware confirms a return.
     *                      Also receives the matching Equipment if found, else null.
     */
    fun start(
        uid: String,
        sessionStartMs: Long,
        onBorrow: (IoTTransaction, Equipment?) -> Unit,
        onReturn: (IoTTransaction, Equipment?) -> Unit
    ) {
        if (uid.isBlank()) return
        if (listenerReg != null && activeUid == uid) return  // already running for this user

        stop()  // tear down any existing listener for a different user
        activeUid = uid

        val db = FirebaseFirestore.getInstance()
        Log.d(TAG, "Starting IoT event listener for uid=$uid after ts=$sessionStartMs")

        listenerReg = db.collection(IoTTransaction.COLLECTION)
            .whereEqualTo("uid", uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e(TAG, "IoT listener error: ${error.message}")
                    return@addSnapshotListener
                }
                snapshot?.documentChanges?.forEach { change ->
                    val txn = IoTTransaction.from(change.document)

                    // Only process new documents written after session start.
                    if (txn.timestamp < sessionStartMs) return@forEach
                    if (txn.id in processedIds) return@forEach

                    Log.d(TAG, "IoT event: action=${txn.action} status=${txn.status} " +
                            "boxId=${txn.boxId} ts=${txn.timestamp}")

                    when {
                        // The tower writes completed borrows as status=COMPLETED.
                        txn.isBorrow && !txn.isAlert -> {
                            processedIds.add(txn.id)
                            Log.d(TAG, "IoT BORROW detected — fetching equipment for ${txn.boxId}")
                            fetchEquipmentForBox(txn.boxId) { equipment ->
                                onBorrow(txn, equipment)
                            }
                        }
                        txn.isReturn -> {
                            processedIds.add(txn.id)
                            Log.d(TAG, "IoT RETURN detected — fetching equipment for ${txn.boxId}")
                            fetchEquipmentForBox(txn.boxId) { equipment ->
                                onReturn(txn, equipment)
                            }
                        }
                    }
                }
            }
    }

    /** Stop listening and release resources. */
    fun stop() {
        listenerReg?.remove()
        listenerReg = null
        activeUid = ""
        Log.d(TAG, "IoT event listener stopped")
    }

    /**
     * Looks up the equipment document that belongs to a given box.
     * Equipment docs have a `boxNumber` field matching the numeric suffix of boxId.
     * Delivers the first matching Equipment to [onResult], or null if not found.
     */
    private fun fetchEquipmentForBox(
        boxId: String,
        onResult: (Equipment?) -> Unit
    ) {
        val boxNumber = boxId.removePrefix("box_").removePrefix("box").toIntOrNull() ?: run {
            onResult(null)
            return
        }
        FirebaseFirestore.getInstance()
            .collection(Equipment.COLLECTION)
            .whereEqualTo("boxNumber", boxNumber)
            .limit(1)
            .get()
            .addOnSuccessListener { snapshot ->
                val equipment = snapshot.documents.firstOrNull()?.let { Equipment.from(it) }
                Log.d(TAG, "Equipment for $boxId: ${equipment?.name ?: "not found"}")
                onResult(equipment)
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Equipment lookup failed for $boxId: ${e.message}")
                onResult(null)
            }
    }
}
