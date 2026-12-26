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
        SessionEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun yardDao(): YardDao
    abstract fun userDao(): UserDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun receivedAmountDao(): ReceivedAmountDao
    abstract fun notificationDao(): NotificationDao
    abstract fun sessionDao(): SessionDao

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

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "yard_expenses.db",
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
