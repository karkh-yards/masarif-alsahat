package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.NotificationEntity
import com.example.data.local.UserEntity
import com.example.data.local.UserRole
import com.example.data.local.YardEntity
import com.example.data.repository.RepoResult
import com.example.data.repository.YardExpenseRepository
import com.example.ui.AppScreen
import com.example.ui.MainViewModel
import com.example.ui.YardExpensesUiState
import com.example.ui.screens.ExpenseLogScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ManageScreen
import com.example.ui.screens.NotificationsScreen
import com.example.ui.theme.YardExpensesTheme
import com.example.util.PushNotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmployeeManagementAndYardTotalsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: YardExpenseRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = YardExpenseRepository(
            database = db,
            firestore = null,
            auth = null,
            requireCloudSync = false,
        )
    }

    @After
    fun tearDown() {
        repo.stopListening(clearData = true)
        db.close()
    }

    @Test
    fun `seeded four yards carry expected default employee names`() = runBlocking {
        repo.ensureSeeded(null)
        val yards = repo.yardsFlow.first { it.size == 4 }
        val byName = yards.associateBy { it.name }

        assertEquals("حسنين", byName["ساحة الدولي"]?.currentEmployeeName)
        assertEquals("مزهر", byName["ساحة الإسكندرية"]?.currentEmployeeName)
        assertEquals("ياسر", byName["ساحة الصناعي"]?.currentEmployeeName)
        assertEquals("أحمد لعيبي", byName["ساحة الداخلي"]?.currentEmployeeName)
    }

    @Test
    fun `employee replacement updates future records preserves old history logs change and keeps login intact`() = runBlocking {
        repo.ensureSeeded(null)
        val ghassan = (repo.loginWithCredentials("غسان", YardExpenseRepository.DEFAULT_INITIAL_PASSWORD, null) as RepoResult.Success).value
        val yards = repo.yardsFlow.first { it.size == 4 }
        val intlYard = yards.first { it.name == "ساحة الدولي" }

        val intlAccountId = (repo.createYardAccount(
            actor = ghassan,
            yardNameRaw = "ساحة الدولي",
            usernameRaw = "intl_yard",
            passwordRaw = "1234",
            existingYardId = intlYard.id,
        ) as RepoResult.Success).value
        val intlAccount = db.userDao().getUserById(intlAccountId)!!

        // Step 1: Old employee (حسنين) records an expense
        val firstExpenseId = (repo.recordExpense(
            actor = intlAccount,
            selectedYardId = intlYard.id,
            category = ExpenseCategory.FOOD,
            amountIqd = 25_000L,
            noteRaw = "غداء",
        ) as RepoResult.Success).value

        val oldExpense = db.expenseDao().getExpenseById(firstExpenseId)!!
        assertEquals("حسنين", oldExpense.userNameSnapshot)
        val oldNotif = db.notificationDao().observeAllNotifications().first().first()
        assertEquals("حسنين", oldNotif.userName)

        // Step 2: Yard employee cannot rename employee
        val workerAttempt = repo.updateYardEmployeeName(intlAccount, intlYard.id, "محاولة مرفوضة")
        assertTrue(workerAttempt is RepoResult.Error)

        // Step 3: Manager Ghassan replaces employee name to علي البديل
        val renameRes = repo.updateYardEmployeeName(ghassan, intlYard.id, "علي البديل")
        assertTrue(renameRes is RepoResult.Success)
        assertEquals("علي البديل", db.yardDao().getYardById(intlYard.id)?.currentEmployeeName)

        // Audit change log recorded accurately
        val logs = db.employeeChangeLogDao().observeAllLogs().first()
        assertEquals(1, logs.size)
        assertEquals(intlYard.id, logs.first().yardId)
        assertEquals("ساحة الدولي", logs.first().yardName)
        assertEquals("حسنين", logs.first().oldName)
        assertEquals("علي البديل", logs.first().newName)
        assertEquals("غسان (مدير عام)", logs.first().changedByName)

        // Step 4: New expense & notification use علي البديل while old expense & old notification stay حسنين
        val secondExpenseId = (repo.recordExpense(
            actor = intlAccount,
            selectedYardId = intlYard.id,
            category = ExpenseCategory.BENZINE,
            amountIqd = 40_000L,
            noteRaw = "بنزين",
        ) as RepoResult.Success).value

        val updatedOldExpense = db.expenseDao().getExpenseById(firstExpenseId)!!
        val newExpense = db.expenseDao().getExpenseById(secondExpenseId)!!
        assertEquals("حسنين", updatedOldExpense.userNameSnapshot)
        assertEquals("علي البديل", newExpense.userNameSnapshot)

        val notifications = db.notificationDao().observeAllNotifications().first()
        assertEquals(2, notifications.size)
        assertTrue(notifications.any { it.amountIqd == 25_000L && it.userName == "حسنين" })
        assertTrue(notifications.any { it.amountIqd == 40_000L && it.userName == "علي البديل" })

        // Step 5: Login username and password still work unchanged
        val reLogin = repo.loginWithCredentials("intl_yard", "1234", null)
        assertTrue(reLogin is RepoResult.Success)
    }

    @Test
    fun `worker sees strictly own userId expenses and manager defaults to all 4 yards`() = runBlocking {
        repo.ensureSeeded(null)
        val ghassan = (repo.loginWithCredentials("غسان", YardExpenseRepository.DEFAULT_INITIAL_PASSWORD, null) as RepoResult.Success).value
        val yards = repo.yardsFlow.first { it.size == 4 }
        val industrial = yards.first { it.name == "ساحة الصناعي" }
        val intl = yards.first { it.name == "ساحة الدولي" }

        val yasirId = (repo.createYardAccount(ghassan, "ساحة الصناعي", "yasir_u", "1111", industrial.id) as RepoResult.Success).value
        val yasir = db.userDao().getUserById(yasirId)!!

        // Yasir records 30,000 IQD; Manager records 50,000 IQD on the SAME industrial yard + 20,000 IQD on intl yard
        repo.recordExpense(yasir, industrial.id, ExpenseCategory.GAS_OIL, 30_000L, "")
        repo.recordExpense(ghassan, industrial.id, ExpenseCategory.REPAIR, 50_000L, "")
        repo.recordExpense(ghassan, intl.id, ExpenseCategory.FOOD, 20_000L, "")

        val allExpenses = db.expenseDao().observeAllExpenses().first { it.size == 3 }
        val managerState = YardExpensesUiState(
            isReady = true,
            currentUser = ghassan,
            yards = yards,
            allExpenses = allExpenses,
        )
        assertNull(managerState.expenseFilters.selectedYardId)
        assertEquals(100_000L, managerState.todayGrandTotal)
        assertEquals(80_000L, managerState.todayTotalsByYard[industrial.id])
        assertEquals(20_000L, managerState.todayTotalsByYard[intl.id])

        val workerState = YardExpensesUiState(
            isReady = true,
            currentUser = yasir,
            yards = yards,
            allExpenses = allExpenses,
        )
        assertEquals(1, workerState.visibleExpensesForRole.size)
        assertEquals(yasir.id, workerState.visibleExpensesForRole.first().userId)
        assertEquals(30_000L, workerState.todayGrandTotal)

        // Verify ExpenseFilterState defaults to selectedYardId == null ("كل الساحات") for Managers
        assertNull(managerState.expenseFilters.selectedYardId)
        repo.stopListening(clearData = true)
    }

    @Test
    fun `pending intent targets expense log and home shows banner plus 4 yard totals for manager`() {
        val manager = UserEntity(
            id = 1L,
            fullName = "غسان",
            username = "غسان",
            phone = "غسان",
            passwordHash = "h",
            passwordSalt = "s",
            role = UserRole.MANAGER.name,
            assignedYardId = null,
            isActive = true,
        )
        val yards = listOf(
            YardEntity(id = 1L, name = "ساحة الدولي", currentEmployeeName = "حسنين"),
            YardEntity(id = 2L, name = "ساحة الصناعي", currentEmployeeName = "ياسر"),
            YardEntity(id = 3L, name = "ساحة الإسكندرية", currentEmployeeName = "مزهر"),
            YardEntity(id = 4L, name = "ساحة الداخلي", currentEmployeeName = "أحمد لعيبي"),
        )
        val now = System.currentTimeMillis()
        val expenses = listOf(
            ExpenseEntity(id = 10L, yardId = 1L, userId = 10L, yardNameSnapshot = "ساحة الدولي", userNameSnapshot = "حسنين", category = ExpenseCategory.FOOD.name, amountIqd = 10_000L, note = "", createdAt = now, updatedAt = now),
            ExpenseEntity(id = 11L, yardId = 2L, userId = 2L, yardNameSnapshot = "ساحة الصناعي", userNameSnapshot = "ياسر", category = ExpenseCategory.REPAIR.name, amountIqd = 25_000L, note = "صيانة", createdAt = now, updatedAt = now),
            ExpenseEntity(id = 12L, yardId = 3L, userId = 11L, yardNameSnapshot = "ساحة الإسكندرية", userNameSnapshot = "مزهر", category = ExpenseCategory.BENZINE.name, amountIqd = 15_000L, note = "", createdAt = now, updatedAt = now),
            ExpenseEntity(id = 13L, yardId = 4L, userId = 12L, yardNameSnapshot = "ساحة الداخلي", userNameSnapshot = "أحمد لعيبي", category = ExpenseCategory.GAS_OIL.name, amountIqd = 30_000L, note = "", createdAt = now, updatedAt = now),
        )

        val pendingIntent = PushNotificationHelper.buildOpenExpenseLogPendingIntent(context, 42)
        val savedIntent: Intent = shadowOf(pendingIntent).savedIntent
        assertEquals(AppScreen.LOG.name, savedIntent.getStringExtra(PushNotificationHelper.EXTRA_OPEN_SCREEN))

        composeRule.setContent {
            YardExpensesTheme {
                HomeScreen(
                    uiState = YardExpensesUiState(
                        isReady = true,
                        currentUser = manager,
                        yards = yards,
                        allExpenses = expenses,
                    ),
                    darkTheme = false,
                    onToggleTheme = {},
                    onOpenLog = {},
                    onOpenReceived = {},
                    onOpenUnifiedYards = {},
                    onOpenNotifications = {},
                    onOpenManage = {},
                    onLogout = {},
                    onSelectYard = {},
                    onSelectCategory = {},
                    onOpenCategoryTable = {},
                    onAmountChange = {},
                    onIronAmountChange = {},
                    onScrapAmountChange = {},
                    onNoteChange = {},
                    onSaveExpense = {},
                    showNotificationDisabledBanner = true,
                    onEnableNotifications = {},
                )
            }
        }
        composeRule.onNodeWithTag("notification_disabled_banner").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("enable_notifications_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("home_per_yard_totals_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("الدولي:").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("الصناعي:").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("الإسكندرية:").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("الداخلي:").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `notifications screen always displays yard employee amount and category even with note`() {
        val manager = UserEntity(
            id = 1L,
            fullName = "غسان",
            username = "غسان",
            phone = "غسان",
            passwordHash = "h",
            passwordSalt = "s",
            role = UserRole.MANAGER.name,
            assignedYardId = null,
            isActive = true,
        )
        val yards = listOf(
            YardEntity(id = 2L, name = "ساحة الصناعي", currentEmployeeName = "ياسر"),
        )
        val now = System.currentTimeMillis()
        val notification = NotificationEntity(
            id = 5L,
            yardId = 2L,
            yardName = "ساحة الصناعي",
            userName = "ياسر",
            category = ExpenseCategory.REPAIR.name,
            amountIqd = 25_000L,
            note = "تبديل إطار",
            isRead = false,
            createdAt = now,
        )

        composeRule.setContent {
            YardExpensesTheme {
                NotificationsScreen(
                    uiState = YardExpensesUiState(
                        isReady = true,
                        currentUser = manager,
                        yards = yards,
                        notifications = listOf(notification),
                    ),
                    onBack = {},
                    onFilterYard = {},
                    onMarkRead = {},
                    onMarkAllRead = {},
                )
            }
        }
        composeRule.onNodeWithText("تم صرف 25,000 د.ع من ساحة الصناعي").assertIsDisplayed()
        composeRule.onNodeWithText("بواسطة ياسر • تصليح • الآن").assertIsDisplayed()
        composeRule.onNodeWithText("تبديل إطار").assertIsDisplayed()
    }

    @Test
    fun `expense log screen renders per yard totals and employee snapshot under grand total`() {
        val manager = UserEntity(
            id = 1L,
            fullName = "غسان",
            username = "غسان",
            phone = "غسان",
            passwordHash = "h",
            passwordSalt = "s",
            role = UserRole.MANAGER.name,
            assignedYardId = null,
            isActive = true,
        )
        val yards = listOf(
            YardEntity(id = 1L, name = "ساحة الدولي", currentEmployeeName = "حسنين"),
            YardEntity(id = 2L, name = "ساحة الصناعي", currentEmployeeName = "ياسر"),
            YardEntity(id = 3L, name = "ساحة الإسكندرية", currentEmployeeName = "مزهر"),
            YardEntity(id = 4L, name = "ساحة الداخلي", currentEmployeeName = "أحمد لعيبي"),
        )
        val now = System.currentTimeMillis()
        val expenses = listOf(
            ExpenseEntity(id = 10L, yardId = 1L, userId = 10L, yardNameSnapshot = "ساحة الدولي", userNameSnapshot = "حسنين", category = ExpenseCategory.FOOD.name, amountIqd = 10_000L, note = "", createdAt = now, updatedAt = now),
            ExpenseEntity(id = 11L, yardId = 2L, userId = 2L, yardNameSnapshot = "ساحة الصناعي", userNameSnapshot = "ياسر", category = ExpenseCategory.REPAIR.name, amountIqd = 25_000L, note = "صيانة", createdAt = now, updatedAt = now),
        )

        composeRule.setContent {
            YardExpensesTheme {
                ExpenseLogScreen(
                    uiState = YardExpensesUiState(
                        isReady = true,
                        currentUser = manager,
                        yards = yards,
                        allExpenses = expenses,
                    ),
                    onBack = {},
                    onSearchChange = {},
                    onYardFilterChange = {},
                    onCategoryFilterChange = {},
                    onWorkerFilterChange = {},
                    onDateFilterChange = {},
                    onAuditFilterChange = {},
                    onToggleAudit = {},
                    onOpenReceived = {},
                    onOpenUnifiedYards = {},
                    onEditExpense = { _, _, _, _ -> },
                    onDeleteExpense = {},
                )
            }
        }
        composeRule.onNodeWithTag("log_per_yard_totals_card").assertIsDisplayed()
        composeRule.onNodeWithText("الدولي:").assertIsDisplayed()
        composeRule.onNodeWithText("الصناعي:").assertIsDisplayed()
    }

    @Test
    fun `manage screen hides all edit buttons from worker accounts`() {
        val worker = UserEntity(
            id = 2L,
            fullName = "ياسر",
            username = "yasir",
            phone = "yasir",
            passwordHash = "h",
            passwordSalt = "s",
            role = UserRole.WORKER.name,
            assignedYardId = 2L,
            isActive = true,
        )
        val yards = listOf(
            YardEntity(id = 1L, name = "ساحة الدولي", currentEmployeeName = "حسنين"),
            YardEntity(id = 2L, name = "ساحة الصناعي", currentEmployeeName = "ياسر"),
        )

        composeRule.setContent {
            YardExpensesTheme {
                ManageScreen(
                    uiState = YardExpensesUiState(
                        isReady = true,
                        currentUser = worker,
                        yards = yards,
                    ),
                    onBack = {},
                    onAddYard = {},
                    onDeleteYard = {},
                    onCreateYardAccount = { _, _, _, _ -> },
                    onAddWorker = { _, _, _, _ -> },
                    onUpdateWorker = { _, _, _, _, _ -> },
                    onToggleWorkerActive = {},
                    onDeleteWorker = {},
                )
            }
        }
        composeRule.onAllNodesWithTag("edit_yard_employee_1").assertCountEquals(0)
        composeRule.onAllNodesWithTag("edit_yard_employee_2").assertCountEquals(0)
    }
}
