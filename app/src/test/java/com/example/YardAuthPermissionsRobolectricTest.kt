package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.PasswordHasher
import com.example.data.local.UserEntity
import com.example.data.local.UserRole
import com.example.data.local.YardEntity
import com.example.data.repository.YardExpenseRepository
import com.example.ui.screens.YardLoginScreen
import com.example.ui.theme.YardExpensesTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YardAuthPermissionsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var db: AppDatabase

    @Before
    fun setupDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDownDb() {
        db.close()
    }

    @Test
    fun `password hasher stores salted pbkdf2 hash and rejects wrong password`() {
        val plain = "Secret#2026"
        val first = PasswordHasher.hashPassword(plain)
        val second = PasswordHasher.hashPassword(plain)

        assertNotEquals(plain, first.hash)
        assertNotEquals(first.salt, second.salt)
        assertNotEquals(first.hash, second.hash)
        assertTrue(PasswordHasher.verifyPassword(plain, first.hash, first.salt))
        assertFalse(PasswordHasher.verifyPassword("WrongPass", first.hash, first.salt))
    }

    @Test
    fun `room dao enforces yard isolation active status case-insensitive username and manager reassign`() = runBlocking {
        val yardAId = db.yardDao().insertYard(YardEntity(name = "ساحة الدولي"))
        val yardBId = db.yardDao().insertYard(YardEntity(name = "ساحة الداخلي"))

        val hashed = PasswordHasher.hashPassword("yard1234")
        val userAId = db.userDao().insertUser(
            UserEntity(
                fullName = "ساحة الدولي",
                username = "Yard_Intl",
                phone = "Yard_Intl",
                passwordHash = hashed.hash,
                passwordSalt = hashed.salt,
                role = UserRole.WORKER.name,
                assignedYardId = yardAId,
                isActive = true,
            ),
        )

        // Case-insensitive username lookup blocks duplicate usernames
        assertNotNull(db.userDao().findByUsernameIgnoreCase("yard_intl"))
        assertNotNull(db.userDao().findByUsernameIgnoreCase("  YARD_INTL  "))

        // Deactivate and re-enable account
        db.userDao().setUserActive(userAId, false)
        assertFalse(db.userDao().getUserById(userAId)!!.isActive)
        db.userDao().setUserActive(userAId, true)
        assertTrue(db.userDao().getUserById(userAId)!!.isActive)

        // Insert expenses in two yards
        val expAId = db.expenseDao().insertExpense(
            ExpenseEntity(
                yardId = yardAId,
                userId = userAId,
                yardNameSnapshot = "ساحة الدولي",
                userNameSnapshot = "ساحة الدولي",
                category = ExpenseCategory.FOOD.name,
                amountIqd = 10_000L,
                note = "مصروف الدولي",
            ),
        )
        val expBId = db.expenseDao().insertExpense(
            ExpenseEntity(
                yardId = yardBId,
                userId = 99L,
                yardNameSnapshot = "ساحة الداخلي",
                userNameSnapshot = "ساحة الداخلي",
                category = ExpenseCategory.BENZINE.name,
                amountIqd = 25_000L,
                note = "مصروف الداخلي",
            ),
        )

        // Yard A sees strictly only Yard A expense
        val yardAExpenses = db.expenseDao().observeExpensesForYard(yardAId).first()
        assertEquals(1, yardAExpenses.size)
        assertEquals(expAId, yardAExpenses.first().id)

        // Yard A cannot fetch, update, or delete Yard B's expense by ID
        assertNull(db.expenseDao().getExpenseByIdAndYard(expBId, yardAId))
        val updatedRows = db.expenseDao().updateExpenseForYard(
            id = expBId,
            yardId = yardAId,
            category = ExpenseCategory.REPAIR.name,
            amountIqd = 1L,
            note = "tampered",
            updatedAt = System.currentTimeMillis(),
        )
        assertEquals(0, updatedRows)
        val deletedOtherRows = db.expenseDao().deleteExpenseByIdAndYard(expBId, yardAId)
        assertEquals(0, deletedOtherRows)
        assertNotNull(db.expenseDao().getExpenseById(expBId))

        // Yard A CAN delete its own expense
        val deletedOwnRows = db.expenseDao().deleteExpenseByIdAndYard(expAId, yardAId)
        assertEquals(1, deletedOwnRows)
        assertNull(db.expenseDao().getExpenseById(expAId))

        // Manager can reassign legacy/existing expense to another yard
        val reassigned = db.expenseDao().assignExpenseToYard(
            id = expBId,
            yardId = yardAId,
            yardNameSnapshot = "ساحة الدولي",
            updatedAt = System.currentTimeMillis(),
        )
        assertEquals(1, reassigned)
        assertEquals(yardAId, db.expenseDao().getExpenseById(expBId)?.yardId)
        assertEquals("ساحة الدولي", db.expenseDao().getExpenseById(expBId)?.yardNameSnapshot)
    }

    @Test
    fun `yard login screen submits credentials and shows exact invalid credentials message`() {
        var submittedUser = ""
        var submittedPass = ""

        composeRule.setContent {
            YardExpensesTheme {
                YardLoginScreen(
                    isBusy = false,
                    errorMessage = YardExpenseRepository.INVALID_CREDENTIALS_MESSAGE,
                    onLogin = { u, p ->
                        submittedUser = u
                        submittedPass = p
                    },
                    onClearError = {},
                )
            }
        }

        composeRule.onNodeWithText("اسم المستخدم أو الرمز غير صحيح").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("switch_google_account_button").assertDoesNotExist()
        composeRule.onNodeWithTag("username_input").performScrollTo().performTextReplacement("yard_intl")
        composeRule.onNodeWithTag("password_input").performScrollTo().performTextReplacement("1234")
        composeRule.onNodeWithTag("yard_login_button").performScrollTo().performClick()

        assertEquals("yard_intl", submittedUser)
        assertEquals("1234", submittedPass)
    }
}
