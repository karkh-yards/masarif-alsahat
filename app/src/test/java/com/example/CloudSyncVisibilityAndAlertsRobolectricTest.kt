package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.firebase.FirebaseService
import com.example.data.local.AppDatabase
import com.example.data.local.ExpenseCategory
import com.example.data.local.NotificationEntity
import com.example.data.local.UserRole
import com.example.data.repository.CloudSyncStatus
import com.example.data.repository.RepoResult
import com.example.data.repository.YardExpenseRepository
import com.example.ui.MainViewModel
import com.example.util.NotificationAlertPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudSyncVisibilityAndAlertsRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `yasir expense in industrial yard appears immediately for ghassan updates total from zero and triggers bell alert`() = runBlocking {
        val alertedNotifications = mutableListOf<NotificationEntity>()
        val repo = YardExpenseRepository(
            database = db,
            firestore = null,
            auth = null,
            requireCloudSync = false,
            onNewNotificationAlert = { notification ->
                alertedNotifications.add(notification)
                NotificationAlertPlayer.playNewExpenseSound(context)
            },
        )

        repo.ensureSeeded(null)
        val ghassan = (repo.loginWithCredentials("غسان", YardExpenseRepository.DEFAULT_INITIAL_PASSWORD, null) as RepoResult.Success).value
        val industrialYard = db.yardDao().getYardByName("ساحة الصناعي")
        assertNotNull("Expected ساحة الصناعي seeded", industrialYard)
        industrialYard!!

        // Confirm Ghassan starts with 0 total and 0 unread notifications
        val initialExpenses = repo.expensesFlow.first()
        assertEquals(0, initialExpenses.size)
        assertEquals(0L, initialExpenses.sumOf { it.amountIqd })
        assertEquals(0, repo.unreadNotificationCountFlow.first())

        // Create Yasir assigned to ساحة الصناعي using exact numeric yardId (Long)
        val createYasirRes = repo.createYardAccount(
            actor = ghassan,
            yardNameRaw = "ساحة الصناعي",
            usernameRaw = "yasir",
            passwordRaw = "5678",
            existingYardId = industrialYard.id,
        )
        assertTrue(createYasirRes is RepoResult.Success)
        val yasir = db.userDao().getUserById((createYasirRes as RepoResult.Success).value)!!
        assertEquals(industrialYard.id, yasir.assignedYardId)

        // Yasir records an expense of 125,000 IQD in ساحة الصناعي
        val recordRes = repo.recordExpense(
            actor = yasir,
            selectedYardId = industrialYard.id,
            category = ExpenseCategory.REPAIR,
            amountIqd = 125_000L,
            noteRaw = "تصليح رافعة",
        )
        assertTrue(recordRes is RepoResult.Success)

        // Alert sound callback fired for new unread notification
        assertEquals(1, alertedNotifications.size)
        assertEquals(industrialYard.id, alertedNotifications.first().yardId)
        assertEquals("ساحة الصناعي", alertedNotifications.first().yardName)
        assertEquals(125_000L, alertedNotifications.first().amountIqd)
        assertEquals(false, alertedNotifications.first().isRead)

        // Switch back to Manager Ghassan and confirm MainViewModel shows Yasir's expense & non-zero total
        repo.activateSessionForUser(ghassan, null)
        val expensesSeenByGhassan = withTimeout(5_000L) {
            repo.expensesFlow.first { it.isNotEmpty() }
        }
        assertEquals(1, expensesSeenByGhassan.size)
        assertEquals(industrialYard.id, expensesSeenByGhassan.first().yardId)
        assertEquals("ساحة الصناعي", expensesSeenByGhassan.first().yardNameSnapshot)
        assertEquals(125_000L, expensesSeenByGhassan.first().amountIqd)

        val unreadCount = withTimeout(5_000L) {
            repo.unreadNotificationCountFlow.first { it > 0 }
        }
        assertEquals(1, unreadCount)

        // Verify MainViewModel computes todayGrandTotal == 125,000 (changed from 0!)
        val viewModel = MainViewModel(repo)
        val collectJob = launch(Dispatchers.Default) {
            viewModel.uiState.collect {}
        }
        val deadline = System.currentTimeMillis() + 5_000L
        var state = viewModel.uiState.value
        while ((state.currentUser == null || state.allExpenses.isEmpty()) && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            delay(25L)
            state = viewModel.uiState.value
        }
        collectJob.cancel()
        assertEquals(125_000L, state.todayGrandTotal)
        assertEquals(125_000L, state.todayTotalsByYard[industrialYard.id])
        assertEquals(1, state.unreadNotificationsCount)
        assertEquals(UserRole.MANAGER.name, state.currentUser?.role)
        repo.stopListening(clearData = true)
    }

    @Test
    fun `cloud mode queues expense locally as pending upload when cloud auth is disconnected`() = runBlocking {
        val strictRepo = YardExpenseRepository(
            database = db,
            firestore = null,
            auth = null,
            requireCloudSync = true,
        )
        try {
            strictRepo.ensureSeeded(null)
            val ghassan = (strictRepo.loginWithCredentials("غسان", YardExpenseRepository.DEFAULT_INITIAL_PASSWORD, null) as RepoResult.Success).value
            val industrialYard = db.yardDao().getYardByName("ساحة الصناعي")!!

            // Cloud status honestly reports DISCONNECTED when cloud auth is unavailable
            assertEquals(CloudSyncStatus.DISCONNECTED, strictRepo.cloudSyncStateFlow.value.status)

            // With Internet Sync ON, recording without cloud connection queues locally as PENDING_UPLOAD
            val result = strictRepo.recordExpense(
                actor = ghassan,
                selectedYardId = industrialYard.id,
                category = ExpenseCategory.FOOD,
                amountIqd = 25_000L,
                noteRaw = "غداء",
            )
            assertTrue(result is RepoResult.Success)
            val pending = db.expenseDao().getExpensesBySyncStatus(com.example.data.local.SyncStatus.PENDING_UPLOAD.name)
            assertEquals(1, pending.size)
            assertTrue(pending[0].syncId.isNotBlank())
            assertEquals(1, strictRepo.pendingUploadCountFlow.value)
        } finally {
            strictRepo.stopListening()
        }
    }

    @Test
    fun `safeNumericIdFromDocId produces distinct positive ids for different firestore document ids`() {
        val idA = FirebaseService.safeNumericIdFromDocId("abc123YasirExpenseDoc")
        val idB = FirebaseService.safeNumericIdFromDocId("xyz789GhassanExpenseDoc")
        val idAAgain = FirebaseService.safeNumericIdFromDocId("abc123YasirExpenseDoc")

        assertTrue(idA > 0L)
        assertTrue(idB > 0L)
        assertEquals(idA, idAAgain)
        assertNotEquals(idA, idB)
    }
}
