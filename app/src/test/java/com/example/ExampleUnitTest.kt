package com.example

import com.example.data.firebase.FirebaseService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun testSafeNumericIdParsing() {
        assertEquals(42L, FirebaseService.safeNumericIdFromDocId("42"))
        val hashed = FirebaseService.safeNumericIdFromDocId("abc_doc_1")
        assert(hashed > 0L)
    }

    @Test
    fun testManagerYardResolution() {
        assertNull(FirebaseService.resolveYardIdForUser("غسان"))
        assertNull(FirebaseService.resolveYardIdForUser("عبدالله"))
        assertNull(FirebaseService.resolveYardIdForUser("خضير"))
        assertEquals(1L, FirebaseService.resolveYardIdForUser("أبو حيدر"))
        assertEquals(2L, FirebaseService.resolveYardIdForUser("كاظم"))
    }
}
