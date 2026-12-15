package com.example.eldroid_nullpoint.ui.home

import com.example.eldroid_nullpoint.model.AppNotification
import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.model.Transaction
import com.example.eldroid_nullpoint.util.TimeFormat
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

class HomePresenter(
    private var view: HomeContract.View?,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) : HomeContract.Presenter {

    companion object {
        private const val RECENT_ACTIVITY_LIMIT = 4
        private const val EQUIPMENT_PREVIEW_LIMIT = 4
    }

    private var equipmentListener: ListenerRegistration? = null
    private var transactionListener: ListenerRegistration? = null
    private var notificationListener: ListenerRegistration? = null

    private var equipmentLoaded = false
    private var transactionsLoaded = false

    private var currentUid: String = ""

    override fun onStart(uid: String) {
        currentUid = uid

        // If listeners are already active (e.g. resumed from EquipmentDetail after a
        // borrow), just reload the greeting — the existing listeners keep the data live
        // and we must not flash the loading spinner unnecessarily.
        if (equipmentListener != null) {
            loadGreeting()
            return
        }

        equipmentLoaded = false
        transactionsLoaded = false
        view?.showLoading()
        loadGreeting()
        startListening()
    }

    override fun onStop() {
        stopListening()
    }

    override fun onRefresh() {
        stopListening()
        equipmentLoaded = false
        transactionsLoaded = false
        view?.showLoading()
        startListening()
    }

    // ---------------------------------------------------------------
    // Firestore listeners
    // ---------------------------------------------------------------

    private fun startListening() {
        listenToEquipment()
        listenToTransactions()
        listenToNotifications()
    }

    private fun listenToEquipment() {
        equipmentListener = firestore.collection(Equipment.COLLECTION)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    view?.showError()
                    return@addSnapshotListener
                }
                val equipment = snapshot?.documents
                    ?.map { Equipment.from(it) }
                    ?.sortedBy { it.boxNumber }
                    .orEmpty()

                equipmentLoaded = true
                renderEquipment(equipment)
                maybeShowContent()
            }
    }

    private fun listenToTransactions() {
        transactionListener = firestore.collection(Transaction.COLLECTION)
            .whereEqualTo("uid", currentUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    view?.showError()
                    return@addSnapshotListener
                }
                val transactions = snapshot?.documents
                    ?.map { Transaction.from(it) }
                    // Recent Activity on Home shows only real borrow/return/overdue
                    // events; incident alert rows (e.g. TRANSACTION_TIMEOUT with no
                    // box) are excluded here and remain in My Activity and admin.
                    ?.filter { it.uid.isNotBlank() && it.type != Transaction.TYPE_ALERT }
                    ?.sortedByDescending { it.timestamp }
                    .orEmpty()

                transactionsLoaded = true
                renderActivity(transactions)
                maybeShowContent()
            }
    }

    private fun listenToNotifications() {
        notificationListener = firestore.collection(AppNotification.COLLECTION)
            .whereEqualTo("uid", currentUid)
            .addSnapshotListener { snapshot, _ ->
                val unread = snapshot?.documents
                    ?.map { AppNotification.from(it) }
                    ?.count { !it.read } ?: 0
                view?.updateUnreadBadge(unread)
            }
    }

    private fun stopListening() {
        equipmentListener?.remove(); equipmentListener = null
        transactionListener?.remove(); transactionListener = null
        notificationListener?.remove(); notificationListener = null
    }

    // ---------------------------------------------------------------
    // Rendering helpers
    // ---------------------------------------------------------------

    private fun loadGreeting() {
        firestore.collection("users").document(currentUid).get()
            .addOnSuccessListener { snapshot ->
                val profile = snapshot.toObject(com.example.eldroid_nullpoint.model.User::class.java)
                    ?: com.example.eldroid_nullpoint.model.User(uid = currentUid)

                val firstName = profile.firstName.trim()
                val prefix = greetingPrefix()
                view?.updateGreeting(
                    if (firstName.isBlank()) prefix else "$prefix, $firstName"
                )

                // Spec §3, §35 — show account/RFID status warnings
                view?.showAccountStatusBanner(profile.accountStatus, profile.rfidStatus)

                // Legacy RFID warning (kept for layout compatibility)
                view?.showRfidWarning(
                    profile.accountStatus == com.example.eldroid_nullpoint.model.User.ACCOUNT_ACTIVE &&
                    profile.rfidCardUid.isBlank()
                )
            }
    }

    private fun greetingPrefix(): String {
        return when (TimeFormat.greetingHour()) {
            TimeFormat.Greeting.MORNING -> "Good morning"
            TimeFormat.Greeting.AFTERNOON -> "Good afternoon"
            TimeFormat.Greeting.EVENING -> "Good evening"
        }
    }

    private fun renderEquipment(equipment: List<Equipment>) {
        val preview = equipment.take(EQUIPMENT_PREVIEW_LIMIT)
        // "Actually available": status available, physically present and not under
        // maintenance/fault. Counted over the WHOLE collection (not the 4-item
        // preview) and WITHOUT the 15-minute lastUpdatedAt stale check, which is
        // event-driven now and wrongly dropped the count to 0 on quiet boxes.
        val availableCount = equipment.count { e ->
            e.status == Equipment.STATUS_AVAILABLE && !e.isUnderMaintenance && e.occupied != false
        }
        view?.renderEquipmentList(
            preview,
            hasMore = equipment.size > EQUIPMENT_PREVIEW_LIMIT,
            availableCount = availableCount,
            totalCount = equipment.size
        )

        val myItems = equipment
            .filter { it.isBorrowedBy(currentUid) }
            .sortedWith(compareBy { if (it.dueAt > 0L) it.dueAt else Long.MAX_VALUE })

        view?.renderCurrentItem(myItems.firstOrNull())

        if (myItems.size > 1) {
            view?.renderMyItems(myItems)
        } else {
            view?.renderMyItems(emptyList())
        }
    }

    private fun renderActivity(transactions: List<Transaction>) {
        val preview = transactions.take(RECENT_ACTIVITY_LIMIT)
        view?.renderActivity(preview, hasMore = transactions.size > RECENT_ACTIVITY_LIMIT)
    }

    private fun maybeShowContent() {
        if (equipmentLoaded && transactionsLoaded) view?.showContent()
    }

    override fun detach() {
        stopListening()
        view = null
    }
}
