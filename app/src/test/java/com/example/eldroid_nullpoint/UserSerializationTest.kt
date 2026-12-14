package com.example.eldroid_nullpoint

import com.example.eldroid_nullpoint.model.User
import com.google.firebase.firestore.util.CustomClassMapper
import org.junit.Assert.assertTrue
import org.junit.Test

class UserSerializationTest {

    // Mirrors the hasOnly([...]) list in firestore.rules `match /users/{userId}` → `allow create`.
    private val allowedOnCreate = setOf(
        "uid", "firstName", "lastName", "fullName", "email", "provider",
        "rfidCardUid", "notificationsEnabled", "createdAt", "accountStatus", "rfidStatus"
    )

    @Test
    fun `signup profile only writes fields the create rule allows`() {
        val user = User(uid = "u1", firstName = "Ana", lastName = "Cruz", email = "a@b.c", provider = "email")
            .copy(accountStatus = User.ACCOUNT_PENDING, rfidStatus = User.RFID_NOT_ISSUED)
        @Suppress("UNCHECKED_CAST")
        val keys = (CustomClassMapper.convertToPlainJavaTypes(user) as Map<String, Any?>).keys
        assertTrue("Fields not allowed by firestore.rules: ${keys - allowedOnCreate}", allowedOnCreate.containsAll(keys))
        assertTrue(keys.containsAll(listOf("firstName", "lastName")))
    }
}
