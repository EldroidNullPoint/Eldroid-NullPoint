package com.example.eldroid_nullpoint.data

import com.example.eldroid_nullpoint.model.AppNotification
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/**
 * Every Firestore write the borrower app performs, in one place.
 *
 * Physical borrowing and returning are owned by the SmartDock tower. The app
 * only reads live equipment state and never writes loan transitions.
 */
object SmartDockRepository {

    private val firestore: FirebaseFirestore get() = FirebaseFirestore.getInstance()

    fun isPermissionDenied(error: Throwable?): Boolean =
        (error as? FirebaseFirestoreException)?.code ==
                FirebaseFirestoreException.Code.PERMISSION_DENIED

    // ---------------------------------------------------------------
    // Profile
    // ---------------------------------------------------------------

    fun updateProfile(
        uid: String,
        firstName: String,
        lastName: String,
        @Suppress("UNUSED_PARAMETER") rfidCardUid: String,
        notificationsEnabled: Boolean
    ): Task<Void> = firestore.collection("users").document(uid).update(
        mapOf(
            "firstName" to firstName,
            "lastName" to lastName,
            "notificationsEnabled" to notificationsEnabled
        )
    )

    // ---------------------------------------------------------------
    // Extension Requests  (spec §15)
    // ---------------------------------------------------------------

    /**
     * Submits an extension request for an active loan.
     * Android must never directly edit `dueAt` — it only creates this document
     * and the admin approves/rejects via Web Admin.
     */
    fun submitExtensionRequest(
        request: com.example.eldroid_nullpoint.model.ExtensionRequest
    ): Task<Void> = firestore
        .collection(com.example.eldroid_nullpoint.model.ExtensionRequest.COLLECTION)
        .document(request.id)
        .set(request.toMap())

    /** Live stream of this borrower's extension requests. */
    fun extensionRequestsForUser(
        uid: String
    ) = firestore
        .collection(com.example.eldroid_nullpoint.model.ExtensionRequest.COLLECTION)
        .whereEqualTo("uid", uid)

    // ---------------------------------------------------------------
    // Notifications
    // ---------------------------------------------------------------

    fun saveNotification(notification: AppNotification): Task<Void> =
        firestore.collection(AppNotification.COLLECTION)
            .document(notification.id)
            .set(notification.toMap())

    fun markNotificationRead(id: String): Task<Void> =
        firestore.collection(AppNotification.COLLECTION).document(id).update("read", true)

    fun markNotificationsRead(ids: List<String>): Task<Void> {
        val db = firestore
        val batch = db.batch()
        ids.forEach { id ->
            batch.update(db.collection(AppNotification.COLLECTION).document(id), "read", true)
        }
        return batch.commit()
    }

    fun deleteNotification(id: String): Task<Void> =
        firestore.collection(AppNotification.COLLECTION).document(id).delete()
}
