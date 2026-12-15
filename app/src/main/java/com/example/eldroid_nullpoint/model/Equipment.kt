package com.example.eldroid_nullpoint.model

/**
 * One SmartDock box and the equipment inside it: `equipment/{boxId}`.
 *
 * Created by the administrator side and moved between "available" and
 * "borrowed" by the SmartDock tower. The phone only reads the result.
 */
data class Equipment(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val boxNumber: Int = 0,
    /**
     * Primary lifecycle state written by the admin dashboard or IoT tower.
     * Values: "available", "borrowed", "maintenance", "missing", "inactive",
     *         "damaged", "retired", "lost", "sensor_fault", "status_unknown",
     *         "unconfigured".
     * The app treats any value other than "available"/"borrowed" as unavailable.
     */
    val status: String = STATUS_AVAILABLE,
    val borrowedBy: String = "",
    val borrowedByName: String = "",
    /** Unix epoch millis, or 0 when not borrowed. */
    val borrowedAt: Long = 0L,
    /** Unix epoch millis, or 0 when not borrowed. */
    val dueAt: Long = 0L,
    /**
     * Optional data-URL image uploaded via the admin dashboard, e.g.
     * "data:image/webp;base64,AAAA...". Empty string means no admin photo.
     */
    val imageData: String = "",
    /** Optional unique item identifier (ITEM-0001). */
    val itemId: String = "",
    /** Optional per-item RFID/QR payload when item-level identification is enabled. */
    val itemTagUid: String = "",
    /** Epoch ms of the last tower/box update; 0 when never reported. */
    val lastUpdatedAt: Long = 0L,
    /** True when the tower last reported the item present; null when unknown. */
    val occupied: Boolean? = null,
    /** Per-box hardware health mirrored by the tower heartbeat; null when unknown. */
    val sensorOk: Boolean? = null,
    val ledOk: Boolean? = null,
    val hardwareFault: Boolean? = null
) {
    val isBorrowed: Boolean get() = status == STATUS_BORROWED

    /** True when the box must be greyed out as "Under Maintenance". */
    val isUnderMaintenance: Boolean
        get() = status == STATUS_MAINTENANCE || hardwareFault == true ||
                sensorOk == false || ledOk == false

    /** True when the box reading is too old to trust. */
    fun isStale(now: Long = System.currentTimeMillis()): Boolean =
        lastUpdatedAt > 0L && now - lastUpdatedAt > STALE_AFTER_MS

    /** True only when the item is available, physically present, and fresh. */
    fun isBorrowable(now: Long = System.currentTimeMillis()): Boolean =
        status == STATUS_AVAILABLE && occupied != false && !isStale(now) && !isUnderMaintenance

    /** True when the tower reports the box as physically empty. */
    val isEmpty: Boolean get() = occupied == false

    /** True when the equipment is in any state that prevents borrowing. */
    val isUnavailable: Boolean
        get() = status in setOf(
            STATUS_MAINTENANCE, STATUS_MISSING, STATUS_INACTIVE,
            STATUS_DAMAGED, STATUS_RETIRED, STATUS_LOST, STATUS_SENSOR_FAULT,
            STATUS_UNKNOWN, STATUS_UNCONFIGURED
        )

    fun isBorrowedBy(uid: String): Boolean = uid.isNotBlank() && borrowedBy == uid

    /** True once the due time has passed while the item is still out. */
    fun isOverdue(now: Long = System.currentTimeMillis()): Boolean =
        isBorrowed && dueAt > 0L && now > dueAt

    companion object {
        const val COLLECTION = "equipment"
        const val STATUS_AVAILABLE = "available"
        const val STATUS_BORROWED = "borrowed"
        // Admin / IoT-written states — borrower app treats these as unavailable
        const val STATUS_MAINTENANCE = "maintenance"
        const val STATUS_MISSING = "missing"
        const val STATUS_INACTIVE = "inactive"
        const val STATUS_DAMAGED = "damaged"
        const val STATUS_RETIRED = "retired"
        const val STATUS_LOST = "lost"
        const val STATUS_SENSOR_FAULT = "sensor_fault"
        const val STATUS_UNKNOWN = "status_unknown"
        const val STATUS_UNCONFIGURED = "unconfigured"

        /** A box reading older than this is not trusted (doc 04 §4). */
        const val STALE_AFTER_MS = 15 * 60 * 1000L

        /**
         * Reads a document defensively: the tower may write numeric fields as Long
         * or Double, and older documents may be missing fields entirely.
         */
        fun from(doc: com.google.firebase.firestore.DocumentSnapshot): Equipment = Equipment(
            id = doc.id,
            name = doc.getString("name").orEmpty(),
            category = doc.getString("category").orEmpty(),
            boxNumber = (doc.get("boxNumber") as? Number)?.toInt() ?: 0,
            status = doc.getString("status") ?: STATUS_AVAILABLE,
            borrowedBy = doc.getString("borrowedBy").orEmpty(),
            borrowedByName = doc.getString("borrowedByName").orEmpty(),
            borrowedAt = (doc.get("borrowedAt") as? Number)?.toLong() ?: 0L,
            dueAt = (doc.get("dueAt") as? Number)?.toLong() ?: 0L,
            imageData = doc.getString("imageData").orEmpty(),
            itemId = doc.getString("itemId").orEmpty(),
            itemTagUid = doc.getString("itemTagUid").orEmpty(),
            lastUpdatedAt = (doc.get("lastUpdatedAt") as? Number)?.toLong() ?: 0L,
            occupied = doc.getBoolean("occupied"),
            sensorOk = doc.getBoolean("sensorOk"),
            ledOk = doc.getBoolean("ledOk"),
            hardwareFault = doc.getBoolean("hardwareFault")
        )
    }
}
