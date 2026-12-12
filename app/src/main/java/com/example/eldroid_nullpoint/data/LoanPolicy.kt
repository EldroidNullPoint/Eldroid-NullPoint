package com.example.eldroid_nullpoint.data

import com.example.eldroid_nullpoint.model.AppNotification
import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.util.TimeFormat

/**
 * Borrower-side policy checks and reminder helpers.
 *
 * Loan duration, due times and the borrow/return transition itself are owned by
 * the SmartDock tower and `appConfig/borrowingPolicy`; this file must not define
 * a loan duration.
 */
object LoanPolicy {

    enum class BorrowCheck { OK, NOT_SIGNED_IN, NOT_FOUND, ALREADY_BORROWED, UNAVAILABLE }
    enum class ReturnCheck { OK, NOT_SIGNED_IN, NOT_FOUND, NOT_BORROWED, NOT_YOURS }

    fun canBorrow(equipment: Equipment?, uid: String): BorrowCheck = when {
        uid.isBlank() -> BorrowCheck.NOT_SIGNED_IN
        equipment == null -> BorrowCheck.NOT_FOUND
        equipment.isUnavailable -> BorrowCheck.UNAVAILABLE
        equipment.isBorrowed -> BorrowCheck.ALREADY_BORROWED
        else -> BorrowCheck.OK
    }

    fun canReturn(equipment: Equipment?, uid: String): ReturnCheck = when {
        uid.isBlank() -> ReturnCheck.NOT_SIGNED_IN
        equipment == null -> ReturnCheck.NOT_FOUND
        !equipment.isBorrowed -> ReturnCheck.NOT_BORROWED
        !equipment.isBorrowedBy(uid) -> ReturnCheck.NOT_YOURS
        else -> ReturnCheck.OK
    }

    /**
     * Which FR-06 reminder a loan currently warrants, or null when none is due yet.
     * Only the signed-in borrower's own active loans should be passed in.
     */
    fun pendingReminderType(equipment: Equipment, now: Long): String? {
        if (!equipment.isBorrowed || equipment.dueAt <= 0L) return null
        return when (TimeFormat.dueState(equipment.dueAt, now)) {
            TimeFormat.DueState.OVERDUE -> AppNotification.TYPE_OVERDUE
            TimeFormat.DueState.DUE_SOON -> AppNotification.TYPE_DUE_SOON
            else -> null
        }
    }

    /** Inbox entry (and system notification content) for a due-soon / overdue reminder. */
    fun reminderNotification(
        equipment: Equipment,
        uid: String,
        type: String,
        now: Long
    ): AppNotification {
        val name = equipment.name.ifBlank { "Equipment" }
        val title: String
        val body: String
        if (type == AppNotification.TYPE_OVERDUE) {
            title = "Overdue: $name"
            body = "${TimeFormat.dueLabel(equipment.dueAt, now)}. Return it to Box " +
                    "${equipment.boxNumber} as soon as possible."
        } else {
            title = "Due soon: $name"
            body = "Due at ${TimeFormat.dateTime(equipment.dueAt)}. Please return it to Box " +
                    "${equipment.boxNumber}."
        }
        return AppNotification(
            id = AppNotification.docId(uid, equipment.id, equipment.borrowedAt, type),
            uid = uid,
            type = type,
            title = title,
            body = body,
            equipmentId = equipment.id,
            equipmentName = equipment.name,
            boxNumber = equipment.boxNumber,
            read = false,
            createdAt = now
        )
    }
}
