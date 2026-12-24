package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.AppDatabase
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.NotificationEntity
import com.example.data.local.PasswordHasher
import com.example.data.local.ReceivedAmountEntity
import com.example.data.local.ReceivedSource
import com.example.data.local.SessionEntity
import com.example.data.local.UserEntity
import com.example.data.local.UserRole
import com.example.data.local.YardEntity
import com.example.util.FormatUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class RepoResult<out T> {
    data class Success<T>(val value: T) : RepoResult<T>()
    data class Error(val message: String) : RepoResult<Nothing>()
}

class YardExpenseRepository(private val database: AppDatabase) {

    private val yardDao = database.yardDao()
    private val userDao = database.userDao()
    private val expenseDao = database.expenseDao()
    private val receivedAmountDao = database.receivedAmountDao()
    private val notificationDao = database.notificationDao()
    private val sessionDao = database.sessionDao()

    private val seedMutex = Mutex()

    val yardsFlow: Flow<List<YardEntity>> = yardDao.observeAllYards()
    val usersFlow: Flow<List<UserEntity>> = userDao.observeAllUsers()
    val workersFlow: Flow<List<UserEntity>> = userDao.observeWorkers()
    val expensesFlow: Flow<List<ExpenseEntity>> = expenseDao.observeAllExpenses()
    val receivedAmountsFlow: Flow<List<ReceivedAmountEntity>> = receivedAmountDao.observeAllReceivedAmounts()
    val notificationsFlow: Flow<List<NotificationEntity>> = notificationDao.observeAllNotifications()
    val unreadNotificationCountFlow: Flow<Int> = notificationDao.observeUnreadCount()
    val sessionFlow: Flow<SessionEntity?> = sessionDao.observeSession()

    /**
     * Ensures the 4 core yards, manager (خضير), and 4 workers exist on first launch.
     * Passwords are salted and hashed with PBKDF2WithHmacSHA256 before saving.
     */
    suspend fun ensureSeeded() {
        seedMutex.withLock {
            if (yardDao.countYards() == 0 && userDao.countUsers() == 0) {
                database.withTransaction {
                    val intlId = yardDao.insertYard(YardEntity(name = "ساحة الدولي"))
                    val internalId = yardDao.insertYard(YardEntity(name = "ساحة الداخلي"))
                    val indId = yardDao.insertYard(YardEntity(name = "ساحة الصناعي"))
                    val alexId = yardDao.insertYard(YardEntity(name = "ساحة الإسكندرية"))

                    insertSeedUser(
                        fullName = "خضير",
                        username = "خضير",
                        phone = "07701234567",
                        initialPassword = DEFAULT_INITIAL_PASSWORD,
                        role = UserRole.MANAGER,
                        yardId = null,
                    )
                    insertSeedUser(
                        fullName = "أبو حيدر",
                        username = "أبو حيدر",
                        phone = "07701111111",
                        initialPassword = DEFAULT_INITIAL_PASSWORD,
                        role = UserRole.WORKER,
                        yardId = intlId,
                    )
                    insertSeedUser(
                        fullName = "كاظم",
                        username = "كاظم",
                        phone = "07702222222",
                        initialPassword = DEFAULT_INITIAL_PASSWORD,
                        role = UserRole.WORKER,
                        yardId = internalId,
                    )
                    insertSeedUser(
                        fullName = "جاسم",
                        username = "جاسم",
                        phone = "07704444444",
                        initialPassword = DEFAULT_INITIAL_PASSWORD,
                        role = UserRole.WORKER,
                        yardId = indId,
                    )
                    insertSeedUser(
                        fullName = "صادق",
                        username = "صادق",
                        phone = "07703333333",
                        initialPassword = DEFAULT_INITIAL_PASSWORD,
                        role = UserRole.WORKER,
                        yardId = alexId,
                    )
                }
            }
        }
    }

    private suspend fun insertSeedUser(
        fullName: String,
        username: String,
        phone: String,
        initialPassword: String,
        role: UserRole,
        yardId: Long?,
    ) {
        val hashed = PasswordHasher.hashPassword(initialPassword)
        userDao.insertUser(
            UserEntity(
                fullName = fullName,
                username = username,
                phone = phone,
                passwordHash = hashed.hash,
                passwordSalt = hashed.salt,
                role = role.name,
                assignedYardId = yardId,
            ),
        )
    }

    suspend fun login(identifierRaw: String, passwordRaw: String): RepoResult<UserEntity> {
        val identifier = FormatUtils.convertArabicDigitsToLatin(identifierRaw.trim())
        val password = FormatUtils.convertArabicDigitsToLatin(passwordRaw)
        if (identifier.isEmpty()) {
            return RepoResult.Error("يرجى إدخال اسم المستخدم أو رقم الهاتف")
        }
        if (password.isEmpty()) {
            return RepoResult.Error("يرجى إدخال كلمة السر")
        }
        val user = userDao.findByUsernameOrPhone(identifier)
            ?: userDao.findByUsernameOrPhone(identifierRaw.trim())
            ?: return RepoResult.Error("اسم المستخدم أو كلمة السر غير صحيحة")

        val valid = PasswordHasher.verifyPassword(password, user.passwordHash, user.passwordSalt) ||
            PasswordHasher.verifyPassword(passwordRaw, user.passwordHash, user.passwordSalt)
        if (!valid) {
            return RepoResult.Error("اسم المستخدم أو كلمة السر غير صحيحة")
        }
        sessionDao.saveSession(SessionEntity(loggedInUserId = user.id))
        return RepoResult.Success(user)
    }

    suspend fun logout() {
        sessionDao.clearSession()
    }

    suspend fun getLoggedInUser(): UserEntity? {
        val session = sessionDao.getSession() ?: return null
        return userDao.getUserById(session.loggedInUserId)
    }

    suspend fun recordExpense(
        actor: UserEntity,
        selectedYardId: Long,
        category: ExpenseCategory,
        amountIqd: Long,
        noteRaw: String,
    ): RepoResult<Long> {
        if (amountIqd < 1L) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }

        // Enforce role boundary: workers may only record expenses for their assigned yard
        val targetYardId = if (actor.isManager) {
            selectedYardId
        } else {
            actor.assignedYardId
                ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
        }

        val yard = yardDao.getYardById(targetYardId)
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val note = noteRaw.trim()
        val now = System.currentTimeMillis()

        val expenseId = database.withTransaction {
            val id = expenseDao.insertExpense(
                ExpenseEntity(
                    yardId = yard.id,
                    userId = actor.id,
                    yardNameSnapshot = yard.name,
                    userNameSnapshot = actor.fullName,
                    category = category.name,
                    amountIqd = amountIqd,
                    note = note,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            // Instant manager notification whenever amount >= 1 IQD
            if (amountIqd >= 1L) {
                notificationDao.insertNotification(
                    NotificationEntity(
                        yardId = yard.id,
                        yardName = yard.name,
                        userName = actor.fullName,
                        category = category.name,
                        amountIqd = amountIqd,
                        note = note,
                        isRead = false,
                        createdAt = now,
                    ),
                )
            }
            id
        }
        return RepoResult.Success(expenseId)
    }

    suspend fun updateExpense(
        actor: UserEntity,
        expenseId: Long,
        newCategory: ExpenseCategory,
        newAmountIqd: Long,
        newNoteRaw: String,
    ): RepoResult<Unit> {
        if (newAmountIqd < 1L) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }
        val existing = expenseDao.getExpenseById(expenseId)
            ?: return RepoResult.Error("المصروف غير موجود")

        // Workers may only edit their own expenses belonging to their assigned yard
        if (!actor.isManager && (existing.userId != actor.id || existing.yardId != actor.assignedYardId)) {
            return RepoResult.Error("لا يمكنك تعديل مصروف يخص موظفاً آخر أو ساحة أخرى")
        }

        val cleanNote = newNoteRaw.trim()
        val now = System.currentTimeMillis()
        database.withTransaction {
            expenseDao.updateExpense(
                existing.copy(
                    category = newCategory.name,
                    amountIqd = newAmountIqd,
                    note = cleanNote,
                    updatedAt = now,
                ),
            )
            // Keep the manager informed when a worker modifies an expense or its amount
            if (!actor.isManager) {
                val editDetails = buildString {
                    append("تعديل مصروف")
                    if (existing.amountIqd != newAmountIqd) {
                        append(" (من ${FormatUtils.formatNumber(existing.amountIqd)} إلى ${FormatUtils.formatNumber(newAmountIqd)} د.ع)")
                    }
                    if (cleanNote.isNotBlank()) {
                        append(" • $cleanNote")
                    }
                }
                notificationDao.insertNotification(
                    NotificationEntity(
                        yardId = existing.yardId,
                        yardName = existing.yardNameSnapshot,
                        userName = actor.fullName,
                        category = newCategory.name,
                        amountIqd = newAmountIqd,
                        note = editDetails,
                        isRead = false,
                        createdAt = now,
                    ),
                )
            }
        }
        return RepoResult.Success(Unit)
    }

    suspend fun deleteExpense(actor: UserEntity, expense: ExpenseEntity): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("الحذف مسموح للمدير خضير فقط")
        }
        expenseDao.deleteExpense(expense)
        return RepoResult.Success(Unit)
    }

    suspend fun setExpenseAudit(
        actor: UserEntity,
        expenseId: Long,
        audited: Boolean,
    ): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("التدقيق متاح للمدير فقط")
        }
        val existing = expenseDao.getExpenseById(expenseId)
            ?: return RepoResult.Error("المصروف غير موجود")
        val now = System.currentTimeMillis()
        expenseDao.setAuditStatus(
            id = existing.id,
            audited = audited,
            auditorName = if (audited) actor.fullName else null,
            auditedAt = if (audited) now else null,
        )
        return RepoResult.Success(Unit)
    }

    suspend fun recordReceivedAmount(
        actor: UserEntity,
        selectedYardId: Long,
        source: ReceivedSource,
        amountIqd: Long,
        noteRaw: String,
    ): RepoResult<Long> {
        if (amountIqd < 1L) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }
        val targetYardId = if (actor.isManager) {
            selectedYardId
        } else {
            actor.assignedYardId
                ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
        }
        val yard = yardDao.getYardById(targetYardId)
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val note = noteRaw.trim()
        val now = System.currentTimeMillis()
        val insertedId = database.withTransaction {
            val id = receivedAmountDao.insertReceivedAmount(
                ReceivedAmountEntity(
                    yardId = yard.id,
                    userId = actor.id,
                    yardNameSnapshot = yard.name,
                    userNameSnapshot = actor.fullName,
                    source = source.name,
                    amountIqd = amountIqd,
                    note = note,
                    isAudited = false,
                    auditedByName = null,
                    auditedAt = null,
                    createdAt = now,
                ),
            )
            if (!actor.isManager) {
                val summaryNote = buildString {
                    append("مبلغ مستلم من ${source.arabicLabel}")
                    if (note.isNotBlank()) append(" • $note")
                }
                notificationDao.insertNotification(
                    NotificationEntity(
                        yardId = yard.id,
                        yardName = yard.name,
                        userName = actor.fullName,
                        category = ExpenseCategory.FOOD.name,
                        amountIqd = amountIqd,
                        note = summaryNote,
                        isRead = false,
                        createdAt = now,
                    ),
                )
            }
            id
        }
        return RepoResult.Success(insertedId)
    }

    suspend fun setReceivedAmountAudit(
        actor: UserEntity,
        receivedId: Long,
        audited: Boolean,
    ): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("التدقيق متاح للمدير فقط")
        }
        val existing = receivedAmountDao.getReceivedAmountById(receivedId)
            ?: return RepoResult.Error("السجل غير موجود")
        val now = System.currentTimeMillis()
        receivedAmountDao.setReceivedAuditStatus(
            id = existing.id,
            audited = audited,
            auditorName = if (audited) actor.fullName else null,
            auditedAt = if (audited) now else null,
        )
        return RepoResult.Success(Unit)
    }

    suspend fun deleteReceivedAmount(
        actor: UserEntity,
        entity: ReceivedAmountEntity,
    ): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("الحذف مسموح للمدير خضير فقط")
        }
        receivedAmountDao.deleteReceivedAmount(entity)
        return RepoResult.Success(Unit)
    }

    suspend fun markNotificationRead(id: Long) {
        notificationDao.markAsRead(id)
    }

    suspend fun markAllNotificationsRead() {
        notificationDao.markAllAsRead()
    }

    suspend fun addYard(actor: UserEntity, yardNameRaw: String): RepoResult<Long> {
        if (!actor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        val name = yardNameRaw.trim()
        if (name.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم ساحة صحيح")
        }
        if (yardDao.getYardByName(name) != null) {
            return RepoResult.Error("توجد ساحة بهذا الاسم مسبقاً")
        }
        return RepoResult.Success(yardDao.insertYard(YardEntity(name = name)))
    }

    suspend fun deleteYard(actor: UserEntity, yard: YardEntity): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        val allYards = yardDao.getAllYards()
        if (allYards.size <= 1) {
            return RepoResult.Error("يجب إبقاء ساحة واحدة على الأقل في التطبيق")
        }
        database.withTransaction {
            userDao.unassignWorkersFromYard(yard.id)
            // Keep historical expenses & notifications permanently preserved with their name snapshots
            yardDao.deleteYard(yard)
        }
        return RepoResult.Success(Unit)
    }

    suspend fun addWorker(
        actor: UserEntity,
        fullNameRaw: String,
        phoneRaw: String,
        passwordRaw: String,
        assignedYardId: Long,
    ): RepoResult<Long> {
        if (!actor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        val fullName = fullNameRaw.trim()
        val phone = FormatUtils.convertArabicDigitsToLatin(phoneRaw.trim())
        val password = FormatUtils.convertArabicDigitsToLatin(passwordRaw)
        if (fullName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم العامل")
        }
        if (phone.length < 4) {
            return RepoResult.Error("يرجى إدخال رقم هاتف أو اسم دخول صحيح")
        }
        if (password.length < 4) {
            return RepoResult.Error("كلمة السر يجب أن تكون 4 أحرف أو أرقام على الأقل")
        }
        val yard = yardDao.getYardById(assignedYardId)
            ?: return RepoResult.Error("الساحة المختارة غير موجودة")

        if (userDao.findByUsernameOrPhone(fullName) != null ||
            userDao.findByUsernameOrPhone(phone) != null
        ) {
            return RepoResult.Error("اسم المستخدم أو رقم الهاتف مسجل مسبقاً")
        }

        val hashed = PasswordHasher.hashPassword(password)
        val newId = userDao.insertUser(
            UserEntity(
                fullName = fullName,
                username = fullName,
                phone = phone,
                passwordHash = hashed.hash,
                passwordSalt = hashed.salt,
                role = UserRole.WORKER.name,
                assignedYardId = yard.id,
            ),
        )
        return RepoResult.Success(newId)
    }

    suspend fun updateWorker(
        actor: UserEntity,
        worker: UserEntity,
        newFullNameRaw: String,
        newPhoneRaw: String,
        newPasswordRaw: String,
        newYardId: Long,
    ): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (worker.isManager) {
            return RepoResult.Error("لا يمكن تعديل صلاحيات المدير من هنا")
        }
        val fullName = newFullNameRaw.trim()
        val phone = FormatUtils.convertArabicDigitsToLatin(newPhoneRaw.trim())
        val password = FormatUtils.convertArabicDigitsToLatin(newPasswordRaw)
        if (fullName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم العامل")
        }
        if (phone.length < 4) {
            return RepoResult.Error("يرجى إدخال رقم هاتف أو اسم دخول صحيح")
        }
        val existingByName = userDao.findByUsernameOrPhone(fullName)
        if (existingByName != null && existingByName.id != worker.id) {
            return RepoResult.Error("يوجد مستخدم آخر بهذا الاسم")
        }
        val existingByPhone = userDao.findByUsernameOrPhone(phone)
        if (existingByPhone != null && existingByPhone.id != worker.id) {
            return RepoResult.Error("يوجد مستخدم آخر بهذا الرقم")
        }
        val hashed = if (password.isNotEmpty()) {
            if (password.length < 4) {
                return RepoResult.Error("كلمة السر يجب أن تكون 4 أحرف أو أرقام على الأقل")
            }
            PasswordHasher.hashPassword(password)
        } else {
            null
        }
        userDao.updateUser(
            worker.copy(
                fullName = fullName,
                username = fullName,
                phone = phone,
                assignedYardId = newYardId,
                passwordHash = hashed?.hash ?: worker.passwordHash,
                passwordSalt = hashed?.salt ?: worker.passwordSalt,
            ),
        )
        return RepoResult.Success(Unit)
    }

    suspend fun deleteWorker(actor: UserEntity, worker: UserEntity): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (worker.isManager) {
            return RepoResult.Error("لا يمكن حذف حساب المدير")
        }
        userDao.deleteUser(worker)
        return RepoResult.Success(Unit)
    }

    companion object {
        const val DEFAULT_INITIAL_PASSWORD = "1234"
    }
}
