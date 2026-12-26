package com.example

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.example.ui.components.ReceiptsTotalsSection
import com.example.ui.theme.YardExpensesTheme
import com.example.util.FormatUtils
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptsTotalsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `iron scrap and grand total update live as user enters amounts`() {
        composeRule.setContent {
            YardExpensesTheme {
                var ironInput by remember { mutableStateOf("") }
                var scrapInput by remember { mutableStateOf("") }
                val ironTotal = FormatUtils.parseNonNegativeIqd(ironInput)
                val scrapTotal = FormatUtils.parseNonNegativeIqd(scrapInput)

                ReceiptsTotalsSection(
                    ironAmountInput = ironInput,
                    scrapAmountInput = scrapInput,
                    ironTotalIqd = ironTotal,
                    scrapTotalIqd = scrapTotal,
                    grandTotalIqd = ironTotal + scrapTotal,
                    onIronAmountChange = { ironInput = FormatUtils.convertArabicDigitsToLatin(it).filter { c -> c in '0'..'9' } },
                    onScrapAmountChange = { scrapInput = FormatUtils.convertArabicDigitsToLatin(it).filter { c -> c in '0'..'9' } },
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        // Initial zeros
        composeRule.onNodeWithTag("iron_total_text").assertTextEquals("مجموع الحديد: 0 د.ع")
        composeRule.onNodeWithTag("scrap_total_text").assertTextEquals("مجموع العتيك: 0 د.ع")
        composeRule.onNodeWithText("مجموع وصولات الكلي: 0 د.ع").assertIsDisplayed()

        // Enter screenshot example values: 1,250,000 + 750,000 = 2,000,000
        composeRule.onNodeWithTag("iron_amount_input").performTextReplacement("1250000")
        composeRule.onNodeWithTag("iron_total_text").assertTextEquals("مجموع الحديد: 1,250,000 د.ع")
        composeRule.onNodeWithText("مجموع وصولات الكلي: 1,250,000 د.ع").assertIsDisplayed()

        composeRule.onNodeWithTag("scrap_amount_input").performTextReplacement("750000")
        composeRule.onNodeWithTag("scrap_total_text").assertTextEquals("مجموع العتيك: 750,000 د.ع")
        composeRule.onNodeWithText("مجموع وصولات الكلي: 2,000,000 د.ع").assertIsDisplayed()

        // Verify live update when changing iron amount
        composeRule.onNodeWithTag("iron_amount_input").performTextReplacement("500000")
        composeRule.onNodeWithTag("iron_total_text").assertTextEquals("مجموع الحديد: 500,000 د.ع")
        composeRule.onNodeWithTag("scrap_total_text").assertTextEquals("مجموع العتيك: 750,000 د.ع")
        composeRule.onNodeWithText("مجموع وصولات الكلي: 1,250,000 د.ع").assertIsDisplayed()
    }
}
