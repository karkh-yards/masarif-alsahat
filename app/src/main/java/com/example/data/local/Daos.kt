package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface YardDao {
    @Query("SELECT * FROM yards ORDER BY id ASC")
    fun observeAllYards(): Flow<List<YardEntity>>

    @Query("SELECT * FROM yards ORDER BY id ASC")
    suspend fun getAllYards(): List<YardEntity>

    @Query("SELECT * FROM yards WHERE id = :id LIMIT 1")
    suspend fun getYardById(id: Long): YardEntity?

    @Query("SELECT * FROM yards WHERE name = :name LIMIT 1")
    suspend fun getYardByName(name: String): YardEntity?

    @Query("SELECT COUNT(*) FROM yards")
    suspend fun countYards(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertYard(yard: YardEntity): Long

    @Update
    suspend fun updateYard(yard: YardEntity)

    @Query("UPDATE yards SET currentEmployeeName = :employeeName WHERE id = :yardId")
    suspend fun updateCurrentEmployeeName(yardId: Long, employeeName: String)

    @Delete
    suspend fun deleteYard(yard: YardEntity)
}

@Dao
interface UserDao {
    @Query("SELECT * FROM users ORDER BY id ASC")
    fun observeAllUsers(): Flow<List<UserEntity>>

    @Query("SELECT * FROM users WHERE role = 'WORKER' ORDER BY id ASC")
    fun observeWorkers(): Flow<List<UserEntity>>

    @Query("SELECT * FROM users WHERE role = 'SUPERVISOR' ORDER BY id ASC")
    fun observeSupervisors(): Flow<List<UserEntity>>

    @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
    suspend fun getUserById(id: Long): UserEntity?

    @Query("SELECT * FROM users WHERE id = :id LIMIT 1")
    fun observeUserById(id: Long): Flow<UserEntity?>

    @Query("SELECT * FROM users WHERE LOWER(TRIM(username)) = LOWER(TRIM(:identifier)) OR LOWER(TRIM(phone)) = LOWER(TRIM(:identifier)) LIMIT 1")
    suspend fun findByUsernameOrPhone(identifier: String): UserEntity?

    @Query(
        "SELECT * FROM users WHERE LOWER(TRIM(username)) = LOWER(TRIM(:identifier)) " +
            "OR LOWER(TRIM(phone)) = LOWER(TRIM(:identifier)) " +
            "OR (TRIM(email) != '' AND LOWER(TRIM(email)) = LOWER(TRIM(:identifier))) " +
            "OR (role IN ('MANAGER', 'EXECUTIVE_MANAGER', 'SUPERVISOR') AND LOWER(TRIM(fullName)) = LOWER(TRIM(:identifier))) " +
            "LIMIT 1",
    )
    suspend fun findByLoginIdentifier(identifier: String): UserEntity?

    @Query("SELECT * FROM users WHERE LOWER(TRIM(username)) = LOWER(TRIM(:username)) LIMIT 1")
    suspend fun findByUsernameIgnoreCase(username: String): UserEntity?

    @Query("SELECT * FROM users WHERE TRIM(email) != '' AND LOWER(TRIM(email)) = LOWER(TRIM(:email)) LIMIT 1")
    suspend fun findByEmailIgnoreCase(email: String): UserEntity?

    @Query("SELECT * FROM users WHERE TRIM(phone) != '' AND LOWER(TRIM(phone)) = LOWER(TRIM(:phone)) LIMIT 1")
    suspend fun findByPhoneIgnoreCase(phone: String): UserEntity?

    @Query("SELECT * FROM users WHERE role = :role ORDER BY id ASC LIMIT 1")
    suspend fun getFirstByRole(role: String): UserEntity?

    @Query("SELECT COUNT(*) FROM users")
    suspend fun countUsers(): Int

    @Query("SELECT COUNT(*) FROM users WHERE role = :role")
    suspend fun countByRole(role: String): Int

    @Query("SELECT COUNT(*) FROM users WHERE assignedYardId = :yardId AND role = 'WORKER'")
    suspend fun countWorkersInYard(yardId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertUser(user: UserEntity): Long

    @Update
    suspend fun updateUser(user: UserEntity)

    @Query("UPDATE users SET isActive = :isActive WHERE id = :id")
    suspend fun setUserActive(id: Long, isActive: Boolean)

    @Delete
    suspend fun deleteUser(user: UserEntity)

    @Query("UPDATE users SET assignedYardId = NULL WHERE assignedYardId = :yardId")
    suspend fun unassignWorkersFromYard(yardId: Long)
}

@Dao
interface ExpenseDao {
    @Query("SELECT * FROM expenses ORDER BY createdAt DESC")
    fun observeAllExpenses(): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE yardId = :yardId ORDER BY createdAt DESC")
    fun observeExpensesForYard(yardId: Long): Flow<List<ExpenseEntity>>

    @Query("SELECT * FROM expenses WHERE id = :id LIMIT 1")
    suspend fun getExpenseById(id: Long): ExpenseEntity?

    @Query("SELECT * FROM expenses WHERE id = :id AND yardId = :yardId LIMIT 1")
    suspend fun getExpenseByIdAndYard(id: Long, yardId: Long): ExpenseEntity?

    @Query("SELECT COUNT(*) FROM expenses WHERE yardId = :yardId")
    suspend fun countExpensesForYard(yardId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertExpense(expense: ExpenseEntity): Long

    @Update
    suspend fun updateExpense(expense: ExpenseEntity)

    @Query("UPDATE expenses SET category = :category, amountIqd = :amountIqd, note = :note, isAudited = 0, auditedByName = NULL, auditedAt = NULL, updatedAt = :updatedAt WHERE id = :id AND yardId = :yardId")
    suspend fun updateExpenseForYard(
        id: Long,
        yardId: Long,
        category: String,
        amountIqd: Long,
        note: String,
        updatedAt: Long,
    ): Int

    @Query("UPDATE expenses SET yardId = :yardId, yardNameSnapshot = :yardNameSnapshot, isAudited = 0, auditedByName = NULL, auditedAt = NULL, updatedAt = :updatedAt WHERE id = :id")
    suspend fun assignExpenseToYard(id: Long, yardId: Long, yardNameSnapshot: String, updatedAt: Long): Int

    @Delete
    suspend fun deleteExpense(expense: ExpenseEntity)

    @Query("DELETE FROM expenses WHERE id = :id AND yardId = :yardId")
    suspend fun deleteExpenseByIdAndYard(id: Long, yardId: Long): Int

    @Query("DELETE FROM expenses WHERE yardId = :yardId")
    suspend fun deleteExpensesForYard(yardId: Long)

    @Query(
        "UPDATE expenses SET isAudited = :audited, auditedByName = :auditorName, auditedAt = :auditedAt WHERE id = :id",
    )
    suspend fun setAuditStatus(id: Long, audited: Boolean, auditorName: String?, auditedAt: Long?)

    @Query("SELECT * FROM expenses WHERE syncId = :syncId LIMIT 1")
    suspend fun getExpenseBySyncId(syncId: String): ExpenseEntity?

    @Query("SELECT * FROM expenses WHERE syncStatus = :status ORDER BY createdAt ASC")
    suspend fun getExpensesBySyncStatus(status: String): List<ExpenseEntity>

    @Query("SELECT * FROM expenses WHERE syncStatus IN (:statuses) ORDER BY createdAt ASC")
    suspend fun getExpensesBySyncStatuses(statuses: List<String>): List<ExpenseEntity>

    @Query("UPDATE expenses SET syncStatus = :status WHERE id = :id")
    suspend fun updateExpenseSyncStatus(id: Long, status: String)

    @Query("UPDATE expenses SET syncStatus = :status, syncId = :syncId WHERE id = :id")
    suspend fun updateExpenseSyncInfo(id: Long, syncId: String, status: String)

    @Query("SELECT COUNT(*) FROM expenses WHERE syncStatus = 'PENDING_UPLOAD'")
    fun observePendingUploadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM expenses WHERE syncStatus IN ('PENDING_UPLOAD', 'LOCAL_ONLY')")
    fun observeUnsyncedCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExpense(expense: ExpenseEntity): Long
}


@Dao
interface ReceivedAmountDao {
    @Query("SELECT * FROM received_amounts ORDER BY createdAt DESC")
    fun observeAllReceivedAmounts(): Flow<List<ReceivedAmountEntity>>

    @Query("SELECT * FROM received_amounts WHERE yardId = :yardId ORDER BY createdAt DESC")
    fun observeReceivedAmountsForYard(yardId: Long): Flow<List<ReceivedAmountEntity>>

    @Query("SELECT * FROM received_amounts WHERE id = :id LIMIT 1")
    suspend fun getReceivedAmountById(id: Long): ReceivedAmountEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReceivedAmount(entity: ReceivedAmountEntity): Long

    @Update
    suspend fun updateReceivedAmount(entity: ReceivedAmountEntity): Int

    @Query(
        "UPDATE received_amounts SET source = :source, customSourceTitle = :customSourceTitle, " +
            "amountIqd = :amountIqd, note = :note, isAudited = 0, auditedByName = NULL, auditedAt = NULL " +
            "WHERE id = :id AND yardId = :yardId AND userId = :userId",
    )
    suspend fun updateReceivedAmountForOwner(
        id: Long,
        yardId: Long,
        userId: Long,
        source: String,
        customSourceTitle: String,
        amountIqd: Long,
        note: String,
    ): Int

    @Delete
    suspend fun deleteReceivedAmount(entity: ReceivedAmountEntity)

    @Query("DELETE FROM received_amounts WHERE id = :id AND yardId = :yardId AND userId = :userId")
    suspend fun deleteReceivedAmountByOwner(id: Long, yardId: Long, userId: Long): Int

    @Query(
        "UPDATE received_amounts SET isAudited = :audited, auditedByName = :auditorName, auditedAt = :auditedAt WHERE id = :id",
    )
    suspend fun setReceivedAuditStatus(id: Long, audited: Boolean, auditorName: String?, auditedAt: Long?)

    @Query("SELECT * FROM received_amounts WHERE syncId = :syncId LIMIT 1")
    suspend fun getReceivedAmountBySyncId(syncId: String): ReceivedAmountEntity?

    @Query("SELECT * FROM received_amounts WHERE syncStatus = :status ORDER BY createdAt ASC")
    suspend fun getReceivedAmountsBySyncStatus(status: String): List<ReceivedAmountEntity>

    @Query("SELECT * FROM received_amounts WHERE syncStatus IN (:statuses) ORDER BY createdAt ASC")
    suspend fun getReceivedAmountsBySyncStatuses(statuses: List<String>): List<ReceivedAmountEntity>

    @Query("UPDATE received_amounts SET syncStatus = :status WHERE id = :id")
    suspend fun updateReceivedSyncStatus(id: Long, status: String)

    @Query("UPDATE received_amounts SET syncStatus = :status, syncId = :syncId WHERE id = :id")
    suspend fun updateReceivedSyncInfo(id: Long, syncId: String, status: String)

    @Query("SELECT COUNT(*) FROM received_amounts WHERE syncStatus = 'PENDING_UPLOAD'")
    fun observePendingUploadCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM received_amounts WHERE syncStatus IN ('PENDING_UPLOAD', 'LOCAL_ONLY')")
    fun observeUnsyncedCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReceivedAmount(entity: ReceivedAmountEntity): Long
}


@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAt DESC")
    fun observeAllNotifications(): Flow<List<NotificationEntity>>

    @Query("SELECT COUNT(*) FROM notifications WHERE isRead = 0")
    fun observeUnreadCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertNotification(notification: NotificationEntity): Long

    @Query("UPDATE notifications SET isRead = 1 WHERE id = :id")
    suspend fun markAsRead(id: Long)

    @Query("UPDATE notifications SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllAsRead()

    @Query("DELETE FROM notifications WHERE yardId = :yardId")
    suspend fun deleteNotificationsForYard(yardId: Long)
}

@Dao
interface EmployeeChangeLogDao {
    @Query("SELECT * FROM employee_change_logs ORDER BY createdAt DESC")
    fun observeAllLogs(): Flow<List<EmployeeChangeLogEntity>>

    @Query("SELECT * FROM employee_change_logs ORDER BY createdAt DESC")
    suspend fun getAllLogs(): List<EmployeeChangeLogEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLog(log: EmployeeChangeLogEntity): Long
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM app_session WHERE id = 1 LIMIT 1")
    fun observeSession(): Flow<SessionEntity?>

    @Query("SELECT * FROM app_session WHERE id = 1 LIMIT 1")
    suspend fun getSession(): SessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSession(session: SessionEntity)

    @Query("DELETE FROM app_session")
    suspend fun clearSession()
}

@Dao
interface SyncSettingsDao {
    @Query("SELECT * FROM sync_settings WHERE id = 1 LIMIT 1")
    fun observeSyncSettings(): Flow<SyncSettingsEntity?>

    @Query("SELECT * FROM sync_settings WHERE id = 1 LIMIT 1")
    suspend fun getSyncSettings(): SyncSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveSyncSettings(settings: SyncSettingsEntity)
}

@Dao
interface SyncActivityLogDao {
    @Query("SELECT * FROM sync_activity_logs ORDER BY createdAt DESC")
    fun observeAllLogs(): Flow<List<SyncActivityLogEntity>>

    @Query("SELECT * FROM sync_activity_logs ORDER BY createdAt DESC")
    suspend fun getAllLogs(): List<SyncActivityLogEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLog(log: SyncActivityLogEntity): Long
}

