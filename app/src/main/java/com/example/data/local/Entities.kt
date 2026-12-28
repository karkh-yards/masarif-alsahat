package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class UserRole {
    MANAGER,
    EXECUTIVE_MANAGER,
    SUPERVISOR,
    WORKER,
}

enum class ExpenseCategory(val arabicLabel: String) {
    FOOD("طعام وشراب"),
    REPAIR("تصليح"),
    BENZINE("بانزين"),
    GAS_OIL("كاز"),
    RECEIPTS("وصولات");

    companion object {
        fun fromKey(key: String): ExpenseCategory {
            return entries.firstOrNull { it.name == key } ?: FOOD
        }
    }
}

enum class DateFilter(val arabicLabel: String) {
    TODAY("اليوم"),
    MONTH("هذا الشهر"),
    ALL("الكل"),
}

enum class ReceivedSource(val arabicLabel: String) {
    EXCHANGE("البورصة"),
    MANAGER("المدير"),
    OTHER("أخرى");

    companion object {
        fun fromKey(key: String): ReceivedSource {
            return entries.firstOrNull { it.name == key } ?: EXCHANGE
        }
    }
}

enum class AuditFilter(val arabicLabel: String) {
    ALL("الكل"),
    AUDITED("المدقق فقط"),
    PENDING("غير المدقق فقط"),
}

enum class SyncStatus(val arabicLabel: String) {
    SYNCED("مرفوع"),
    PENDING_UPLOAD("بانتظار الرفع"),
    LOCAL_ONLY("محلي فقط");

    companion object {
        fun fromKey(key: String): SyncStatus {
            return entries.firstOrNull { it.name == key } ?: SYNCED
        }
    }
}

@Entity(
    tableName = "yards",
    indices = [Index(value = ["name"], unique = true)],
)
data class YardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val currentEmployeeName: String = "",
    val createdAt: Long = System.currentTimeMillis(),
) {
    val shortArabicName: String
        get() = name.removePrefix("ساحة ").trim().ifBlank { name }
}

@Entity(
    tableName = "users",
    indices = [
        Index(value = ["username"], unique = true),
        Index(value = ["phone"], unique = true),
    ],
)
data class UserEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val fullName: String,
    val username: String,
    val phone: String,
    val email: String = "",
    val passwordHash: String,
    val passwordSalt: String,
    val role: String,
    val assignedYardId: Long?,
    val isActive: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val isGeneralManager: Boolean
        get() = role == UserRole.MANAGER.name || fullName.trim().contains("غسان") || fullName.trim().contains("خضير")

    val isExecutiveManager: Boolean
        get() = role == UserRole.EXECUTIVE_MANAGER.name

    val isSupervisor: Boolean
        get() = role == UserRole.SUPERVISOR.name

    val isAdminManager: Boolean
        get() = isGeneralManager || isExecutiveManager

    val isManager: Boolean
        get() = isGeneralManager || isExecutiveManager || isSupervisor

    val needsPasswordSetup: Boolean
        get() = passwordHash.isBlank() || passwordSalt.isBlank()

    val roleArabicLabel: String
        get() = when {
            isGeneralManager -> "مدير عام"
            isExecutiveManager -> "مدير تنفيذي"
            isSupervisor -> "مشرف"
            else -> "حساب ساحة"
        }

    val displayNameWithRole: String
        get() = if (isManager) "$fullName ($roleArabicLabel)" else fullName
}

@Entity(
    tableName = "expenses",
    indices = [
        Index(value = ["yardId"]),
        Index(value = ["userId"]),
        Index(value = ["createdAt"]),
    ],
)
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val yardId: Long,
    val userId: Long,
    val yardNameSnapshot: String,
    val userNameSnapshot: String,
    val category: String,
    val amountIqd: Long,
    val note: String,
    val isAudited: Boolean = false,
    val auditedByName: String? = null,
    val auditedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncId: String = "",
    val syncStatus: String = SyncStatus.SYNCED.name,
)

@Entity(
    tableName = "received_amounts",
    indices = [
        Index(value = ["yardId"]),
        Index(value = ["source"]),
        Index(value = ["createdAt"]),
        Index(value = ["isAudited"]),
    ],
)
data class ReceivedAmountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val yardId: Long,
    val userId: Long,
    val yardNameSnapshot: String,
    val userNameSnapshot: String,
    val source: String,
    val customSourceTitle: String = "",
    val amountIqd: Long,
    val note: String,
    val isAudited: Boolean = false,
    val auditedByName: String? = null,
    val auditedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val syncId: String = "",
    val syncStatus: String = SyncStatus.SYNCED.name,
) {
    val effectiveSourceLabel: String
        get() {
            val parsed = ReceivedSource.fromKey(source)
            return if (parsed == ReceivedSource.OTHER && customSourceTitle.isNotBlank()) {
                customSourceTitle.trim()
            } else {
                parsed.arabicLabel
            }
        }
}

@Entity(
    tableName = "notifications",
    indices = [
        Index(value = ["yardId"]),
        Index(value = ["createdAt"]),
        Index(value = ["isRead"]),
    ],
)
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val yardId: Long,
    val yardName: String,
    val userName: String,
    val category: String,
    val amountIqd: Long,
    val note: String,
    val isRead: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "employee_change_logs",
    indices = [
        Index(value = ["yardId"]),
        Index(value = ["createdAt"]),
    ],
)
data class EmployeeChangeLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val yardId: Long,
    val yardName: String,
    val oldName: String,
    val newName: String,
    val changedByName: String,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "app_session")
data class SessionEntity(
    @PrimaryKey val id: Int = 1,
    val loggedInUserId: Long,
    val loginTimestamp: Long = System.currentTimeMillis(),
)

@Entity(tableName = "sync_settings")
data class SyncSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val isInternetSyncEnabled: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis(),
    val updatedByName: String = "",
)

@Entity(
    tableName = "sync_activity_logs",
    indices = [
        Index(value = ["createdAt"]),
    ],
)
data class SyncActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val enabled: Boolean,
    val actionLabel: String,
    val changedByName: String,
    val changedByRole: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

