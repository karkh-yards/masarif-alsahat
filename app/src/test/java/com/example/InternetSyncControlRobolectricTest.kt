package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.ExpenseCategory
import com.example.data.local.PasswordHasher
import com.example.data.local.ReceivedSource
import com.example.data.local.SyncActivityLogEntity
import com.example.data.local.SyncStatus
import com.example.data.local.UserEntity
import com.example.data.local.UserRole
import com.example.data.local.YardEntity
import com.example.data.repository.RepoResult
import com.example.data.repository.YardExpenseRepository
import com.example.ui.YardExpensesUiState
import com.example.ui.screens.ManageScreen
import com.example.ui.theme.YardExpensesTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InternetSyncControlRobolectricTest {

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

    private suspend fun insertUser(
        fullName: String,
        username: String,
        role: UserRole,
        yardId: Long? = null,
    ): UserEntity {
        val hashed = PasswordHasher.hashPassword("123456")
        val id = db.userDao().insertUser(
            UserEntity(
                fullName = fullName,
                username = username,
                phone = username,
                passwordHash = hashed.hash,
                passwordSalt = hashed.salt,
                role = role.name,
                assignedYardId = yardId,
                isActive = true,
            ),
        )
        return db.userDao().getUserById(id)!!
    }

    @Test
    fun `manager executive and supervisor can toggle sync without deleting data and log activity`() = runBlocking {
        val yardId = db.yardDao().insertYard(YardEntity(name = "ساحة الدولي"))
        val manager = insertUser("غسان", "ghassan", UserRole.MANAGER)
        val executive = insertUser("عبدالله", "abdullah", UserRole.EXECUTIVE_MANAGER)
        val supervisor = insertUser("علي", "ali_sup", UserRole.SUPERVISOR)

        val repo = YardExpenseRepository(
            database = db,
            firestore = null,
            auth = null,
            requireCloudSync = true,
        )
        try {
            repo.setNetworkAvailable(false)

            // Record an expense and received amount before turning sync OFF
            val expenseRes = repo.recordExpense(manager, yardId, ExpenseCategory.FOOD, 15_000L, "غداء")
            val receivedRes = repo.recordReceivedAmount(manager, yardId, ReceivedSource.MANAGER, 50_000L, "تمويل")
            assertTrue(expenseRes is RepoResult.Success)
            assertTrue(receivedRes is RepoResult.Success)

            // Initially ON and offline -> both saved as PENDING_UPLOAD with unique syncId
            val pendingExpenses = db.expenseDao().getExpensesBySyncStatus(SyncStatus.PENDING_UPLOAD.name)
            val pendingReceipts = db.receivedAmountDao().getReceivedAmountsBySyncStatus(SyncStatus.PENDING_UPLOAD.name)
            assertEquals(1, pendingExpenses.size)
            assertEquals(1, pendingReceipts.size)
            assertTrue(pendingExpenses[0].syncId.isNotBlank())
            assertTrue(pendingReceipts[0].syncId.isNotBlank())

            // Manager turns sync OFF -> existing data preserved, setting persisted, log created
            val offRes = repo.setInternetSyncEnabled(manager, enabled = false, firebaseUser = null)
            assertTrue(offRes is RepoResult.Success)
            assertFalse(repo.isInternetSyncEnabledFlow.value)
            assertFalse(db.syncSettingsDao().getSyncSettings()!!.isInternetSyncEnabled)
            assertEquals(1, db.expenseDao().getExpensesBySyncStatuses(listOf(SyncStatus.PENDING_UPLOAD.name, SyncStatus.LOCAL_ONLY.name, SyncStatus.SYNCED.name)).size)
            assertEquals(1, db.receivedAmountDao().getReceivedAmountsBySyncStatuses(listOf(SyncStatus.PENDING_UPLOAD.name, SyncStatus.LOCAL_ONLY.name, SyncStatus.SYNCED.name)).size)

            // Save while sync is OFF -> saved as LOCAL_ONLY with unique syncId
            val localExpenseRes = repo.recordExpense(manager, yardId, ExpenseCategory.BENZINE, 20_000L, "وقود محلي")
            val localReceiptRes = repo.recordReceivedAmount(manager, yardId, ReceivedSource.EXCHANGE, 75_000L, "قبض محلي")
            assertTrue(localExpenseRes is RepoResult.Success)
            assertTrue(localReceiptRes is RepoResult.Success)

            val localExpenses = db.expenseDao().getExpensesBySyncStatus(SyncStatus.LOCAL_ONLY.name)
            val localReceipts = db.receivedAmountDao().getReceivedAmountsBySyncStatus(SyncStatus.LOCAL_ONLY.name)
            assertEquals(1, localExpenses.size)
            assertEquals(1, localReceipts.size)
            assertTrue(localExpenses[0].syncId.isNotBlank())
            assertNotEquals(pendingExpenses[0].syncId, localExpenses[0].syncId)
            assertTrue(localReceipts[0].syncId.isNotBlank())
            assertNotEquals(pendingReceipts[0].syncId, localReceipts[0].syncId)

            // Supervisor turns sync ON
            val supOnRes = repo.setInternetSyncEnabled(supervisor, enabled = true, firebaseUser = null)
            assertTrue(supOnRes is RepoResult.Success)
            assertTrue(repo.isInternetSyncEnabledFlow.value)
            assertTrue(db.syncSettingsDao().getSyncSettings()!!.isInternetSyncEnabled)

            // Executive turns sync OFF again
            val execOffRes = repo.setInternetSyncEnabled(executive, enabled = false, firebaseUser = null)
            assertTrue(execOffRes is RepoResult.Success)
            assertFalse(repo.isInternetSyncEnabledFlow.value)

            val logs = db.syncActivityLogDao().getAllLogs()
            assertEquals(3, logs.size)

            // Newest first (or verify by matching role/action)
            val managerLog = logs.first { it.changedByRole == "مدير عام" }
            assertFalse(managerLog.enabled)
            assertEquals("إيقاف", managerLog.actionLabel)
            assertEquals(manager.displayNameWithRole, managerLog.changedByName)

            val supervisorLog = logs.first { it.changedByRole == "مشرف" }
            assertTrue(supervisorLog.enabled)
            assertEquals("تشغيل", supervisorLog.actionLabel)
            assertEquals(supervisor.displayNameWithRole, supervisorLog.changedByName)

            val executiveLog = logs.first { it.changedByRole == "مدير تنفيذي" }
            assertFalse(executiveLog.enabled)
            assertEquals("إيقاف", executiveLog.actionLabel)
            assertEquals(executive.displayNameWithRole, executiveLog.changedByName)
        } finally {
            repo.stopListening()
        }
    }

    @Test
    fun `worker is strictly forbidden from toggling internet sync`() = runBlocking {
        val yardId = db.yardDao().insertYard(YardEntity(name = "ساحة الصناعي"))
        val worker = insertUser("ياسر", "yasser", UserRole.WORKER, yardId = yardId)

        val repo = YardExpenseRepository(
            database = db,
            firestore = null,
            auth = null,
            requireCloudSync = true,
        )
        try {
            val result = repo.setInternetSyncEnabled(worker, enabled = false, firebaseUser = null)
            assertTrue(result is RepoResult.Error)
            assertEquals(
                YardExpenseRepository.SYNC_CONTROL_FORBIDDEN_MESSAGE,
                (result as RepoResult.Error).message,
            )
            assertTrue(repo.isInternetSyncEnabledFlow.value)
            assertTrue(db.syncActivityLogDao().getAllLogs().isEmpty())
        } finally {
            repo.stopListening()
        }
    }

    @Test
    fun `manage screen displays sync toggle for supervisor`() {
        val supervisor = UserEntity(
            id = 1L,
            fullName = "علي المشرف",
            username = "ali_sup",
            phone = "ali_sup",
            passwordHash = "h",
            passwordSalt = "s",
            role = UserRole.SUPERVISOR.name,
            assignedYardId = null,
            isActive = true,
        )

        var toggledTo: Boolean? = null

        composeRule.setContent {
            YardExpensesTheme {
                ManageScreen(
                    uiState = YardExpensesUiState(
                        isReady = true,
                        currentUser = supervisor,
                        isInternetSyncEnabled = true,
                        isNetworkAvailable = false,
                        pendingUploadCount = 2,
                        syncActivityLogs = listOf(
                            SyncActivityLogEntity(
                                id = 1L,
                                enabled = true,
                                actionLabel = "تشغيل",
                                changedByName = "علي المشرف (مشرف)",
                                changedByRole = "مشرف",
                            ),
                        ),
                    ),
                    onBack = {},
                    onAddYard = {},
                    onDeleteYard = {},
                    onCreateYardAccount = { _, _, _, _ -> },
                    onAddWorker = { _, _, _, _ -> },
                    onUpdateWorker = { _, _, _, _, _ -> },
                    onToggleWorkerActive = {},
                    onDeleteWorker = {},
                    onToggleInternetSync = { toggledTo = it },
                    onSyncPendingNow = {},
                )
            }
        }

        composeRule.onNodeWithTag("internet_sync_control_card").assertIsDisplayed()
        composeRule.onNodeWithTag("internet_sync_switch").assertIsDisplayed()
        composeRule.onNodeWithText("المزامنة بالإنترنت").assertIsDisplayed()
        composeRule.onNodeWithTag("internet_sync_switch").performClick()
        assertEquals(false, toggledTo)
    }

    @Test
    fun `manage screen hides sync toggle for worker`() {
        val worker = UserEntity(
            id = 2L,
            fullName = "ياسر",
            username = "yasser",
            phone = "yasser",
            passwordHash = "h",
            passwordSalt = "s",
            role = UserRole.WORKER.name,
            assignedYardId = 1L,
            isActive = true,
        )

        composeRule.setContent {
            YardExpensesTheme {
                ManageScreen(
                    uiState = YardExpensesUiState(
                        isReady = true,
                        currentUser = worker,
                        isInternetSyncEnabled = true,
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

        composeRule.onNodeWithTag("internet_sync_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("internet_sync_control_card").assertDoesNotExist()
    }
}
