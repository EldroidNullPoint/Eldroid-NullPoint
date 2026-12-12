package com.example.eldroid_nullpoint

import com.example.eldroid_nullpoint.model.AppNotification
import com.example.eldroid_nullpoint.model.Equipment
import com.example.eldroid_nullpoint.data.LoanPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Borrower-side checks and reminder helpers. Loan transitions are tower-owned,
 * so the tests no longer pin a client-side duration or write map.
 */
class LoanPolicyTest {

    private val me = "uid-me"
    private val other = "uid-other"
    private val now = 1_800_000_000_000L

    private val available = Equipment(id = "box_01", name = "Epson LCD Projector", boxNumber = 1)
    private val mine = available.copy(
        status = Equipment.STATUS_BORROWED,
        borrowedBy = me,
        borrowedByName = "Me",
        borrowedAt = now - TimeUnit.HOURS.toMillis(1),
        dueAt = now + TimeUnit.HOURS.toMillis(2)   // 1 hour in, 2 hours remaining → 3-hour loan
    )
    private val theirs = mine.copy(borrowedBy = other, borrowedByName = "Someone")

    @Test
    fun `canBorrow only passes for an available box and a signed-in borrower`() {
        assertEquals(LoanPolicy.BorrowCheck.OK, LoanPolicy.canBorrow(available, me))
        assertEquals(LoanPolicy.BorrowCheck.ALREADY_BORROWED, LoanPolicy.canBorrow(theirs, me))
        assertEquals(LoanPolicy.BorrowCheck.ALREADY_BORROWED, LoanPolicy.canBorrow(mine, me))
        assertEquals(LoanPolicy.BorrowCheck.NOT_FOUND, LoanPolicy.canBorrow(null, me))
        assertEquals(LoanPolicy.BorrowCheck.NOT_SIGNED_IN, LoanPolicy.canBorrow(available, ""))
    }

    @Test
    fun `canReturn only passes for the borrower holding the item`() {
        assertEquals(LoanPolicy.ReturnCheck.OK, LoanPolicy.canReturn(mine, me))
        assertEquals(LoanPolicy.ReturnCheck.NOT_YOURS, LoanPolicy.canReturn(theirs, me))
        assertEquals(LoanPolicy.ReturnCheck.NOT_BORROWED, LoanPolicy.canReturn(available, me))
        assertEquals(LoanPolicy.ReturnCheck.NOT_FOUND, LoanPolicy.canReturn(null, me))
        assertEquals(LoanPolicy.ReturnCheck.NOT_SIGNED_IN, LoanPolicy.canReturn(mine, ""))
    }

    @Test
    fun `reminder type follows the due state of the loan`() {
        val dueSoon = mine.copy(dueAt = now + TimeUnit.MINUTES.toMillis(30))
        val overdue = mine.copy(dueAt = now - TimeUnit.MINUTES.toMillis(1))
        val later = mine.copy(dueAt = now + TimeUnit.HOURS.toMillis(5))

        assertEquals(AppNotification.TYPE_DUE_SOON, LoanPolicy.pendingReminderType(dueSoon, now))
        assertEquals(AppNotification.TYPE_OVERDUE, LoanPolicy.pendingReminderType(overdue, now))
        assertNull(LoanPolicy.pendingReminderType(later, now))
        assertNull(LoanPolicy.pendingReminderType(available, now))
        assertNull(LoanPolicy.pendingReminderType(mine.copy(dueAt = 0L), now))
    }

    @Test
    fun `notification ids are deterministic per loan and type`() {
        val a = LoanPolicy.reminderNotification(mine, me, AppNotification.TYPE_DUE_SOON, now)
        val again = LoanPolicy.reminderNotification(mine, me, AppNotification.TYPE_DUE_SOON, now + 1)
        val overdue = LoanPolicy.reminderNotification(mine, me, AppNotification.TYPE_OVERDUE, now)
        val nextLoan = LoanPolicy.reminderNotification(
            mine.copy(borrowedAt = mine.borrowedAt + 1), me, AppNotification.TYPE_DUE_SOON, now
        )

        assertEquals(a.id, again.id)
        assertNotEquals(a.id, overdue.id)
        assertNotEquals(a.id, nextLoan.id)
        assertEquals(AppNotification.docId(me, "box_01", mine.borrowedAt, AppNotification.TYPE_DUE_SOON), a.id)
        assertFalse(a.read)
        assertTrue(a.title.contains("Epson LCD Projector"))
        assertTrue(overdue.title.startsWith("Overdue"))
    }
}
