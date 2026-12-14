package com.example.eldroid_nullpoint.model

import com.google.firebase.firestore.Exclude

/**
 * Firestore user profile document stored under the "users" collection,
 * keyed by the Firebase Auth uid.
 *
 * Spec §2: borrower account lifecycle states.
 * Spec §4: RFID card status states.
 */
data class User(
    val uid: String = "",
    val firstName: String = "",
    val lastName: String = "",
    val email: String = "",
    val provider: String = "email",  // "email" or "google.com"

    /**
     * Account lifecycle state, written/updated by the admin dashboard.
     * Spec §2 recommended states.
     */
    val accountStatus: String = ACCOUNT_PENDING,

    /**
     * RFID card status, written/updated by the admin dashboard.
     * Spec §4 RFID status values.
     */
    val rfidStatus: String = RFID_NOT_ISSUED,

    /**
     * Raw UID of the physical RFID card assigned by admin.
     * Empty until admin assigns a card.
     */
    val rfidCardUid: String = "",

    /** Whether due-soon / overdue reminders may be shown on the borrower's phone. */
    val notificationsEnabled: Boolean = true,

    val createdAt: Long = System.currentTimeMillis()
) {
    /** "First Last", or whichever half is present. */
    val fullName: String
        get() = listOf(firstName, lastName)
            .filter { it.isNotBlank() }
            .joinToString(" ")

    /** True when the account is fully active and RFID is assigned and active. */
    // Derived; not stored. firestore.rules rejects a users/{uid} create with extra keys.
    @get:Exclude
    val canBorrow: Boolean
        get() = accountStatus.equals(ACCOUNT_ACTIVE, ignoreCase = true) &&
                rfidStatus.equals(RFID_ACTIVE, ignoreCase = true)

    /** True when the borrower may still return equipment (even if suspended). */
    // Derived; not stored. firestore.rules rejects a users/{uid} create with extra keys.
    @get:Exclude
    val canReturn: Boolean
        get() = !accountStatus.equals(ACCOUNT_REJECTED, ignoreCase = true)

    companion object {
        // Canonical enum values shared with Firestore rules and the Web admin.
        // Keep these UPPERCASE; see DATA_CONTRACT.md.

        // ── Account status constants (spec §2) ────────────────────
        const val ACCOUNT_PENDING  = "REGISTERED_PENDING_VERIFICATION"
        const val ACCOUNT_APPROVED_NO_RFID = "APPROVED_NO_RFID"
        const val ACCOUNT_ACTIVE   = "ACTIVE"
        const val ACCOUNT_REJECTED = "REJECTED"
        const val ACCOUNT_SUSPENDED = "SUSPENDED"
        const val ACCOUNT_OVERDUE_RESTRICTED = "OVERDUE_RESTRICTED"
        const val ACCOUNT_INACTIVE = "INACTIVE"

        // ── RFID status constants (spec §4) ────────────────────────
        const val RFID_NOT_ISSUED  = "NONE"
        const val RFID_ACTIVE      = "ACTIVE"
        const val RFID_DISABLED    = "DISABLED"
        const val RFID_LOST        = "LOST"
        const val RFID_REPLACEMENT_REQUIRED = "REPLACED"
    }
}
