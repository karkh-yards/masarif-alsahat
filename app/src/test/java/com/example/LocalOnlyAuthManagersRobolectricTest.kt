package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.ExpenseCategory
import com.example.data.local.PasswordHasher
import com.example.data.local.UserEntity
import com.example.data.local.UserRole
import com.example.data.local.YardEntity
import com.example.data.repository.RepoResult
import com.example.data.repository.YardExpenseRepository
import com.example.ui.screens.YardLoginScreen
import com.example.ui.theme.YardExpensesTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalOnlyAuthManagersRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var db: AppDatabase
    private lateinit var repo: YardExpenseRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = YardExpenseRepository(database = db, firestore = null, auth = null)
    }

    @After
    fun tearDown() {
        repo.stopListening(clearData = true)
        db.close()
    }

    @Test
    fun `fresh seed creates Ghassan and Abdullah requiring code setup for Abdullah`() = runBlocking {
        repo.ensureSeeded(null)

        val ghassan = db.userDao().getFirstByRole(UserRole.MANAGER.name)
        val abdullah = db.userDao().getFirstByRole(UserRole.EXECUTIVE_MANAGER.name)

        assertNotNull(ghassan)
        assertNotNull(abdullah)
        assertEquals("غسان", ghassan!!.fullName)
        assertEquals("مدير عام", ghassan.roleArabicLabel)
        assertEquals("غسان (مدير عام)", ghassan.displayNameWithRole)
        assertFalse(ghassan.needsPasswordSetup)

        assertEquals("عبدالله", abdullah!!.fullName)
        assertEquals("مدير تنفيذي", abdullah.roleArabicLabel)
        assertEquals("عبدالله (مدير تنفيذي)", abdullah.displayNameWithRole)
        assertTrue(abdullah.needsPasswordSetup)

        // Login fails for Abdullah until General Manager sets his code
        val blocked = repo.loginWithCredentials("عبدالله", "1234", null)
        assertTrue(blocked is RepoResult.Error)
        assertEquals(YardExpenseRepository.PASSWORD_NOT_SET_MESSAGE, (blocked as RepoResult.Error).message)

        // General Manager logs in without Google Sign-In and sets Abdullah's code
        val ghassanLogin = repo.loginWithCredentials("غسان", YardExpenseRepository.DEFAULT_INITIAL_PASSWORD, null)
        assertTrue(ghassanLogin is RepoResult.Success)

        val setCodeResult = repo.updateManagerPassword((ghassanLogin as RepoResult.Success).value, abdullah, "9876")
        assertTrue(setCodeResult is RepoResult.Success)

        val abdullahLogin = repo.loginWithCredentials("عبدالله", "9876", null)
        assertTrue(abdullahLogin is RepoResult.Success)
        val activeAbdullah = (abdullahLogin as RepoResult.Success).value
        assertEquals("عبدالله (مدير تنفيذي)", activeAbdullah.displayNameWithRole)

        // Recording & auditing works purely locally with manager name + title
        val yardId = db.yardDao().getAllYards().first().id
        val recordRes = repo.recordExpense(activeAbdullah, yardId, ExpenseCategory.RECEIPTS, 75_000L, "وصولات")
        assertTrue(recordRes is RepoResult.Success)
        val expenseId = (recordRes as RepoResult.Success).value

        val auditRes = repo.setExpenseAudit(activeAbdullah, expenseId, true)
        assertTrue(auditRes is RepoResult.Success)

        val saved = db.expenseDao().getExpenseById(expenseId)!!
        assertEquals("عبدالله (مدير تنفيذي)", saved.userNameSnapshot)
        assertEquals("عبدالله (مدير تنفيذي)", saved.auditedByName)
        assertTrue(saved.isAudited)
    }

    @Test
    fun `existing database preserves both manager codes unchanged while updating names`() = runBlocking {
        db.yardDao().insertYard(YardEntity(name = "ساحة الدولي"))
        val generalHash = PasswordHasher.hashPassword("4455")
        val execHash = PasswordHasher.hashPassword("7788")

        val oldGeneralId = db.userDao().insertUser(
            UserEntity(
                fullName = "خضير",
                username = "old_gm",
                phone = "old_gm",
                passwordHash = generalHash.hash,
                passwordSalt = generalHash.salt,
                role = UserRole.MANAGER.name,
                assignedYardId = null,
            ),
        )
        val oldExecId = db.userDao().insertUser(
            UserEntity(
                fullName = "المدير التنفيذي",
                username = "executive",
                phone = "executive",
                passwordHash = execHash.hash,
                passwordSalt = execHash.salt,
                role = UserRole.EXECUTIVE_MANAGER.name,
                assignedYardId = null,
            ),
        )

        repo.ensureSeeded(null)

        val migratedGeneral = db.userDao().getUserById(oldGeneralId)!!
        val migratedExec = db.userDao().getUserById(oldExecId)!!

        assertEquals("غسان", migratedGeneral.fullName)
        assertEquals(generalHash.hash, migratedGeneral.passwordHash)
        assertEquals(generalHash.salt, migratedGeneral.passwordSalt)
        assertEquals("old_gm", migratedGeneral.username)

        assertEquals("عبدالله", migratedExec.fullName)
        assertEquals(execHash.hash, migratedExec.passwordHash)
        assertEquals(execHash.salt, migratedExec.passwordSalt)
        assertEquals("executive", migratedExec.username)

        // Login works with both new Arabic names and existing usernames using original codes
        assertTrue(repo.loginWithCredentials("غسان", "4455", null) is RepoResult.Success)
        assertTrue(repo.loginWithCredentials("old_gm", "4455", null) is RepoResult.Success)
        assertTrue(repo.loginWithCredentials("عبدالله", "7788", null) is RepoResult.Success)
        assertTrue(repo.loginWithCredentials("executive", "7788", null) is RepoResult.Success)
    }

    @Test
    fun `login screen displays only username code and submit button without google sign in`() {
        composeRule.setContent {
            YardExpensesTheme {
                YardLoginScreen(
                    isBusy = false,
                    errorMessage = null,
                    onLogin = { _, _ -> },
                    onClearError = {},
                )
            }
        }

        composeRule.onNodeWithTag("username_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("password_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("yard_login_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("اسم المستخدم").assertIsDisplayed()
        composeRule.onNodeWithText("الرمز").assertIsDisplayed()
        composeRule.onNodeWithText("تسجيل الدخول بحساب Google").assertDoesNotExist()
        composeRule.onNodeWithTag("google_sign_in_button").assertDoesNotExist()
        composeRule.onNodeWithTag("switch_google_account_button").assertDoesNotExist()
    }
}
