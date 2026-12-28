package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        YardEntity::class,
        UserEntity::class,
        ExpenseEntity::class,
        ReceivedAmountEntity::class,
        NotificationEntity::class,
        EmployeeChangeLogEntity::class,
        SessionEntity::class,
        SyncSettingsEntity::class,
        SyncActivityLogEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun yardDao(): YardDao
    abstract fun userDao(): UserDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun receivedAmountDao(): ReceivedAmountDao
    abstract fun notificationDao(): NotificationDao
    abstract fun employeeChangeLogDao(): EmployeeChangeLogDao
    abstract fun sessionDao(): SessionDao
    abstract fun syncSettingsDao(): SyncSettingsDao
    abstract fun syncActivityLogDao(): SyncActivityLogDao


    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE expenses ADD COLUMN isAudited INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE expenses ADD COLUMN auditedByName TEXT")
                db.execSQL("ALTER TABLE expenses ADD COLUMN auditedAt INTEGER")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `received_amounts` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `yardId` INTEGER NOT NULL,
                        `userId` INTEGER NOT NULL,
                        `yardNameSnapshot` TEXT NOT NULL,
                        `userNameSnapshot` TEXT NOT NULL,
                        `source` TEXT NOT NULL,
                        `amountIqd` INTEGER NOT NULL,
                        `note` TEXT NOT NULL,
                        `isAudited` INTEGER NOT NULL,
                        `auditedByName` TEXT,
                        `auditedAt` INTEGER,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_received_amounts_yardId` ON `received_amounts` (`yardId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_received_amounts_source` ON `received_amounts` (`source`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_received_amounts_createdAt` ON `received_amounts` (`createdAt`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_received_amounts_isAudited` ON `received_amounts` (`isAudited`)",
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE users ADD COLUMN isActive INTEGER NOT NULL DEFAULT 1")
                db.execSQL("UPDATE users SET isActive = 1")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE yards ADD COLUMN currentEmployeeName TEXT NOT NULL DEFAULT ''")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `employee_change_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `yardId` INTEGER NOT NULL,
                        `yardName` TEXT NOT NULL,
                        `oldName` TEXT NOT NULL,
                        `newName` TEXT NOT NULL,
                        `changedByName` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_employee_change_logs_yardId` ON `employee_change_logs` (`yardId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_employee_change_logs_createdAt` ON `employee_change_logs` (`createdAt`)",
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE users ADD COLUMN email TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE received_amounts ADD COLUMN customSourceTitle TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE expenses ADD COLUMN syncId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE expenses ADD COLUMN syncStatus TEXT NOT NULL DEFAULT 'SYNCED'")
                db.execSQL("ALTER TABLE received_amounts ADD COLUMN syncId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE received_amounts ADD COLUMN syncStatus TEXT NOT NULL DEFAULT 'SYNCED'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_settings` (
                        `id` INTEGER NOT NULL PRIMARY KEY,
                        `isInternetSyncEnabled` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `updatedByName` TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_activity_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `actionLabel` TEXT NOT NULL,
                        `changedByName` TEXT NOT NULL,
                        `changedByRole` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sync_activity_logs_createdAt` ON `sync_activity_logs` (`createdAt`)",
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "yard_expenses.db",
                )
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                    )
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
