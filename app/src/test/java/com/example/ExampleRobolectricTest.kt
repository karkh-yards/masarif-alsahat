package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.firebase.FirebaseService
import com.google.firebase.FirebaseApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `firebase config strings are present and valid`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val status = FirebaseService.readConfigStatus(context)
        assertTrue("Expected non-blank app_name", context.getString(R.string.app_name).isNotBlank())
        assertTrue("Expected Firebase config complete: ${status.errorMessage}", status.isConfigured)
        assertTrue("Expected FirebaseApp initialized", status.isInitialized)
        assertEquals("gen-lang-client-0314656960", status.projectId)
        assertTrue("Expected non-blank apiKey", status.apiKey.isNotBlank())
        assertTrue("Expected non-blank appId", status.appId.isNotBlank())
        assertEquals("gen-lang-client-0314656960.firebaseapp.com", status.authDomain)
        assertTrue("Expected non-blank webClientId", status.webClientId.isNotBlank())
        assertEquals(
            "ai-studio-android-da9a7a98-7baa-44a6-a26c-542bfd9a5a6e",
            status.firestoreDatabaseId,
        )
        assertNotNull("Expected FirebaseApp initialized", FirebaseApp.getInstance())
    }

    @Test
    fun `app opens directly to username and code login screen without google sign in`() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("username_input"))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("username_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("password_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("yard_login_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("google_sign_in_button").assertDoesNotExist()
        composeRule.onNodeWithTag("switch_google_account_button").assertDoesNotExist()
    }
}
