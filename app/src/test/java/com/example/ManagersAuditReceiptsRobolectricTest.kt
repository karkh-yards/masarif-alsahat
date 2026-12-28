package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.AuditFilter
import com.example.data.local.DateFilter
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.PasswordHasher
import com.example.data.local.ReceivedSource
import com.example.data.local.UserEntity
import com.example.data.local.UserRole
import com.example.data.local.YardEntity
import com.example.data.repository.RepoResult
import com.example.data.repository.YardExpenseRepository
import com.example.ui.ExpenseFilterState
import com.example.ui.YardExpensesUiState
import com.example.ui.components.AuditStatusChip
import com.example.ui.components.CategorySelectorGrid
import com.example.ui.theme.YardExpensesTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ManagersAuditReceiptsRobolectricTest {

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
    fun `both general and executive managers have full manager role and distinct arabic labels`() = runBlocking {
        val hashed = PasswordHasher.hashPassword("1234")
        val generalManager = UserEntity(
            fullName = "المدير العام",
            username = "admin",
            phone = "admin",
            passwordHash = hashed.hash,
            passwordSalt = hashed.salt,
            role = UserRole.MANAGER.name,
            assignedYardId = null,
            isActive = true,
        )
        val executiveManager = UserEntity(
            fullName = "المدير التنفيذي",
            username = "executive",
            phone = "executive",
            passwordHash = hashed.hash,
            passwordSalt = hashed.salt,
            role = UserRole.EXECUTIVE_MANAGER.name,
            assignedYardId = null,
            isActive = true,
        )
        val yardAccount = UserEntity(
            fullName = "ساحة الدولي",
            username = "yard_intl",
            phone = "yard_intl",
            passwordHash = hashed.hash,
            passwordSalt = hashed.salt,
            role = UserRole.WORKER.name,
            assignedYardId = 1L,
            isActive = true,
        )

        assertTrue(generalManager.isManager)
        assertTrue(generalManager.isGeneralManager)
        assertFalse(generalManager.isExecutiveManager)
        assertEquals("مدير عام", generalManager.roleArabicLabel)

        assertTrue(executiveManager.isManager)
        assertTrue(executiveManager.isExecutiveManager)
        assertFalse(executiveManager.isGeneralManager)
        assertEquals("مدير تنفيذي", executiveManager.roleArabicLabel)

        assertFalse(yardAccount.isManager)
        assertEquals("حساب ساحة", yardAccount.roleArabicLabel)

        assertEquals(0, db.userDao().countByRole(UserRole.EXECUTIVE_MANAGER.name))
        db.userDao().insertUser(executiveManager)
        assertEquals(1, db.userDao().countByRole(UserRole.EXECUTIVE_MANAGER.name))
    }

    @Test
    fun `editing or reassigning audited expense automatically clears audit metadata`() = runBlocking {
        val yardAId = db.yardDao().insertYard(YardEntity(name = "ساحة أ"))
        val yardBId = db.yardDao().insertYard(YardEntity(name = "ساحة ب"))
        val auditTime = 1_760_000_000_000L

        val expenseId = db.expenseDao().insertExpense(
            ExpenseEntity(
                yardId = yardAId,
                userId = 10L,
                yardNameSnapshot = "ساحة أ",
                userNameSnapshot = "ساحة أ",
                category = ExpenseCategory.RECEIPTS.name,
                amountIqd = 50_000L,
                note = "وصولات قديمة",
                isAudited = true,
                auditedByName = "المدير التنفيذي",
                auditedAt = auditTime,
            ),
        )

        val beforeEdit = db.expenseDao().getExpenseById(expenseId)!!
        assertTrue(beforeEdit.isAudited)
        assertEquals("المدير التنفيذي", beforeEdit.auditedByName)
        assertEquals(auditTime, beforeEdit.auditedAt)

        // Editing an audited expense MUST clear audit status
        val updatedRows = db.expenseDao().updateExpenseForYard(
            id = expenseId,
            yardId = yardAId,
            category = ExpenseCategory.RECEIPTS.name,
            amountIqd = 60_000L,
            note = "وصولات معدلة",
            updatedAt = auditTime + 5_000L,
        )
        assertEquals(1, updatedRows)
        val afterEdit = db.expenseDao().getExpenseById(expenseId)!!
        assertFalse(afterEdit.isAudited)
        assertNull(afterEdit.auditedByName)
        assertNull(afterEdit.auditedAt)
        assertEquals(60_000L, afterEdit.amountIqd)

        // Re-audit and verify reassigning to another yard ALSO clears audit status
        db.expenseDao().setAuditStatus(
            id = expenseId,
            audited = true,
            auditorName = "المدير العام",
            auditedAt = auditTime + 10_000L,
        )
        assertTrue(db.expenseDao().getExpenseById(expenseId)!!.isAudited)

        val reassignedRows = db.expenseDao().assignExpenseToYard(
            id = expenseId,
            yardId = yardBId,
            yardNameSnapshot = "ساحة ب",
            updatedAt = auditTime + 20_000L,
        )
        assertEquals(1, reassignedRows)
        val afterReassign = db.expenseDao().getExpenseById(expenseId)!!
        assertFalse(afterReassign.isAudited)
        assertNull(afterReassign.auditedByName)
        assertNull(afterReassign.auditedAt)
        assertEquals(yardBId, afterReassign.yardId)
    }

    @Test
    fun `receipts category is strictly independent and counted once in grand total`() {
        val now = System.currentTimeMillis()
        val yard = YardEntity(id = 1L, name = "ساحة الدولي")
        val executive = UserEntity(
            id = 2L,
            fullName = "المدير التنفيذي",
            username = "executive",
            phone = "executive",
            passwordHash = "h",
            passwordSalt = "s",
            role = UserRole.EXECUTIVE_MANAGER.name,
            assignedYardId = null,
        )
        val expenses = listOf(
            ExpenseEntity(
                id = 1L, yardId = 1L, userId = 3L,
                yardNameSnapshot = "ساحة الدولي", userNameSnapshot = "ساحة الدولي",
                category = ExpenseCategory.FOOD.name, amountIqd = 10_000L, note = "",
                isAudited = true, auditedByName = "المدير التنفيذي", auditedAt = now, createdAt = now,
            ),
            ExpenseEntity(
                id = 2L, yardId = 1L, userId = 3L,
                yardNameSnapshot = "ساحة الدولي", userNameSnapshot = "ساحة الدولي",
                category = ExpenseCategory.REPAIR.name, amountIqd = 20_000L, note = "",
                isAudited = false, createdAt = now,
            ),
            ExpenseEntity(
                id = 3L, yardId = 1L, userId = 3L,
                yardNameSnapshot = "ساحة الدولي", userNameSnapshot = "ساحة الدولي",
                category = ExpenseCategory.BENZINE.name, amountIqd = 15_000L, note = "",
                isAudited = false, createdAt = now,
            ),
            ExpenseEntity(
                id = 4L, yardId = 1L, userId = 3L,
                yardNameSnapshot = "ساحة الدولي", userNameSnapshot = "ساحة الدولي",
                category = ExpenseCategory.GAS_OIL.name, amountIqd = 25_000L, note = "",
                isAudited = true, auditedByName = "المدير العام", auditedAt = now, createdAt = now,
            ),
            ExpenseEntity(
                id = 5L, yardId = 1L, userId = 3L,
                yardNameSnapshot = "ساحة الدولي", userNameSnapshot = "ساحة الدولي",
                category = ExpenseCategory.RECEIPTS.name, amountIqd = 100_000L, note = "وصولات حديد وعتيك",
                isAudited = false, createdAt = now,
            ),
        )

        val stateAll = YardExpensesUiState(
            isReady = true,
            currentUser = executive,
            yards = listOf(yard),
            allExpenses = expenses,
            expenseFilters = ExpenseFilterState(dateFilter = DateFilter.ALL, auditFilter = AuditFilter.ALL),
        )

        assertTrue(stateAll.isManager)
        assertEquals(10_000L, stateAll.totalsByCategory[ExpenseCategory.FOOD])
        assertEquals(20_000L, stateAll.totalsByCategory[ExpenseCategory.REPAIR])
        assertEquals(15_000L, stateAll.totalsByCategory[ExpenseCategory.BENZINE])
        assertEquals(25_000L, stateAll.totalsByCategory[ExpenseCategory.GAS_OIL])
        assertEquals(100_000L, stateAll.totalsByCategory[ExpenseCategory.RECEIPTS])
        assertEquals(170_000L, stateAll.totalExpensesAll)

        val summary = stateAll.unifiedYardSummaries.firstOrNull()
        assertNotNull(summary)
        summary!!
        assertEquals(10_000L, summary.foodTotal)
        assertEquals(20_000L, summary.repairTotal)
        assertEquals(15_000L, summary.benzineTotal)
        assertEquals(25_000L, summary.gasOilTotal)
        assertEquals(100_000L, summary.receiptsTotal)
        // Counted once only: 10 + 20 + 15 + 25 + 100 = 170
        assertEquals(170_000L, summary.grandTotal)

        // Audit filter labels and exact filtering
        assertEquals("الكل", AuditFilter.ALL.arabicLabel)
        assertEquals("المدقق فقط", AuditFilter.AUDITED.arabicLabel)
        assertEquals("غير المدقق فقط", AuditFilter.PENDING.arabicLabel)

        val auditedState = stateAll.copy(
            expenseFilters = ExpenseFilterState(dateFilter = DateFilter.ALL, auditFilter = AuditFilter.AUDITED),
        )
        assertEquals(2, auditedState.filteredExpenses.size)
        assertTrue(auditedState.filteredExpenses.all { it.isAudited })

        val pendingState = stateAll.copy(
            expenseFilters = ExpenseFilterState(dateFilter = DateFilter.ALL, auditFilter = AuditFilter.PENDING),
        )
        assertEquals(3, pendingState.filteredExpenses.size)
        assertTrue(pendingState.filteredExpenses.none { it.isAudited })
    }

    @Test
    fun `audit status chip shows auditor name and date time and enforces read-only for yard accounts`() {
        var toggleCalls = 0
        val auditedAtMillis = 1_760_000_000_000L

        composeRule.setContent {
            YardExpensesTheme {
                AuditStatusChip(
                    isAudited = true,
                    auditedByName = "المدير التنفيذي",
                    auditedAt = auditedAtMillis,
                    canToggle = false,
                    onToggle = { toggleCalls++ },
                )
            }
        }

        composeRule.onNode(hasText("مدقق", substring = true)).assertIsDisplayed()
        composeRule.onNode(hasText("المدير التنفيذي", substring = true)).assertIsDisplayed()
        // Yard account cannot toggle
        composeRule.onNode(hasText("مدقق", substring = true)).performClick()
        assertEquals(0, toggleCalls)
    }

    @Test
    fun `category selector grid includes independent receipts button`() {
        var selected = ExpenseCategory.FOOD
        composeRule.setContent {
            YardExpensesTheme {
                CategorySelectorGrid(
                    selectedCategory = selected,
                    onCategorySelected = { selected = it },
                    onCategoryIconClick = {},
                )
            }
        }

        composeRule.onNodeWithText("مجموع وصولات").assertIsDisplayed()
        composeRule.onNodeWithTag("category_receipts").performClick()
        assertEquals(ExpenseCategory.RECEIPTS, selected)
    }

    @Test
    fun `supervisor has full executive manager permissions and displays مشرف label`() = runBlocking {
        val repo = YardExpenseRepository(database = db, firestore = null, auth = null, requireCloudSync = false)
        repo.ensureSeeded()

        val loginAdmin = repo.loginWithCredentials("غسان", "1234")
        assertTrue(loginAdmin is RepoResult.Success)
        val admin = (loginAdmin as RepoResult.Success).value

        // Add supervisor
        val addRes = repo.addSupervisor(admin, "علي", "ali_sup", "4321")
        assertTrue(addRes is RepoResult.Success)

        // Login as supervisor using username
        val loginSup = repo.loginWithCredentials("ali_sup", "4321")
        assertTrue(loginSup is RepoResult.Success)
        val sup = (loginSup as RepoResult.Success).value

        assertTrue(sup.isManager)
        assertTrue(sup.isSupervisor)
        assertFalse(sup.isExecutiveManager)
        assertFalse(sup.isGeneralManager)
        assertEquals("مشرف", sup.roleArabicLabel)
        assertEquals("علي (مشرف)", sup.displayNameWithRole)

        // Supervisor can record expense and received amount and audit/delete received amount
        val yards = db.yardDao().getAllYards()
        val firstYard = yards.first()
        val expIdRes = repo.recordExpense(sup, firstYard.id, ExpenseCategory.FOOD, 25_000L, "اختبار مشرف")
        assertTrue(expIdRes is RepoResult.Success)
        val exp = db.expenseDao().getExpenseById((expIdRes as RepoResult.Success).value)!!
        assertEquals("علي (مشرف)", exp.userNameSnapshot)

        val auditRes = repo.setExpenseAudit(sup, exp.id, true)
        assertTrue(auditRes is RepoResult.Success)
        val auditedExp = db.expenseDao().getExpenseById(exp.id)!!
        assertTrue(auditedExp.isAudited)
        assertEquals("علي (مشرف)", auditedExp.auditedByName)

        val recRes = repo.recordReceivedAmount(sup, firstYard.id, ReceivedSource.EXCHANGE, 100_000L, "وارد")
        assertTrue(recRes is RepoResult.Success)
        val rec = db.receivedAmountDao().getReceivedAmountById((recRes as RepoResult.Success).value)!!
        val delRecRes = repo.deleteReceivedAmount(sup, rec)
        assertTrue(delRecRes is RepoResult.Success)

        // Supervisor can promote an existing worker to supervisor via updateWorker
        val worker = db.userDao().findByLoginIdentifier("intl")!!
        val promoteRes = repo.updateWorker(sup, worker, worker.fullName, worker.username, "", worker.assignedYardId ?: firstYard.id, UserRole.SUPERVISOR)
        assertTrue(promoteRes is RepoResult.Success)
        val promoted = db.userDao().getUserById(worker.id)!!
        assertTrue(promoted.isSupervisor)
        assertEquals("مشرف", promoted.roleArabicLabel)
        assertNull(promoted.assignedYardId)
    }
}
