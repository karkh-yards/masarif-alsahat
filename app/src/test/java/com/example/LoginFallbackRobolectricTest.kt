package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.ui.screens.LoginScreen
import com.example.ui.theme.YardExpensesTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoginFallbackRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `login screen renders with clear error banner and retry button when firebase fails`() {
        var retried = false
        val expectedError = "تعذر الاتصال بخدمة Firebase حالياً"

        composeRule.setContent {
            YardExpensesTheme {
                LoginScreen(
                    initialErrorMessage = expectedError,
                    onRetryConnection = { retried = true },
                )
            }
        }

        composeRule.onNodeWithTag("login_error_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(expectedError).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("retry_firebase_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("google_sign_in_button").performScrollTo().assertIsDisplayed()
        assertTrue("Expected retry callback to be invoked", retried)
    }
}
