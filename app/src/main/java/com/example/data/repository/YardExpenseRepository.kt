package com.example.data.repository

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.example.data.firebase.FirebaseService
import com.example.data.firebase.OperationType
import com.example.data.firebase.await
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
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class RepoResult<out T> {
    data class Success<T>(val value: T) : RepoResult<T>()
    data class Error(val message: String) : RepoResult<Nothing>()
}

class YardExpenseRepository(
    private val database: AppDatabase,
    private val firestore: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        database = AppDatabase.getInstance(context.applicationContext),
        firestore = FirebaseService.getFirestore(context.applicationContext),
        auth = FirebaseService.getAuth(context.applicationContext),
    )

    private val yardDao = database.yardDao()
    private val userDao = database.userDao()
    private val expenseDao = database.expenseDao()
    private val receivedAmountDao = database.receivedAmountDao()
    private val notificationDao = database.notificationDao()
    private val sessionDao = database.sessionDao()

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seedMutex = Mutex()

    private val _expensesFlow = MutableStateFlow<List<ExpenseEntity>>(emptyList())
    val expensesFlow: Flow<List<ExpenseEntity>> = _expensesFlow.asStateFlow()

    private val _receivedAmountsFlow = MutableStateFlow<List<ReceivedAmountEntity>>(emptyList())
    val receivedAmountsFlow: Flow<List<ReceivedAmountEntity>> = _receivedAmountsFlow.asStateFlow()

    private val _notificationsFlow = MutableStateFlow<List<NotificationEntity>>(emptyList())
    val notificationsFlow: Flow<List<NotificationEntity>> = _notificationsFlow.asStateFlow()

    private val _unreadNotificationCountFlow = MutableStateFlow(0)
    val unreadNotificationCountFlow: Flow<Int> = _unreadNotificationCountFlow.asStateFlow()

    private val _yardsFlow = MutableStateFlow<List<YardEntity>>(emptyList())
    val yardsFlow: Flow<List<YardEntity>> = _yardsFlow.asStateFlow()

    val usersFlow: Flow<List<UserEntity>> = userDao.observeAllUsers()
    val workersFlow: Flow<List<UserEntity>> = userDao.observeWorkers()
    val sessionFlow: Flow<SessionEntity?> = sessionDao.observeSession()

    private var activeListenerUid: String? = null
    private var expensesListener: ListenerRegistration? = null
    private var receivedListener: ListenerRegistration? = null
    private var notificationsListener: ListenerRegistration? = null
    private var yardsListener: ListenerRegistration? = null

    init {
        repoScope.launch {
            try {
                val initialYards = yardDao.getAllYards()
                if (initialYards.isNotEmpty()) {
                    _yardsFlow.value = initialYards
                }
                val initialExpenses = expenseDao.observeAllExpenses().firstOrNull() ?: emptyList()
                if (initialExpenses.isNotEmpty()) {
                    _expensesFlow.value = initialExpenses
                }
                val initialReceived = receivedAmountDao.observeAllReceivedAmounts().firstOrNull() ?: emptyList()
                if (initialReceived.isNotEmpty()) {
                    _receivedAmountsFlow.value = initialReceived
                }
                val initialNotifs = notificationDao.observeAllNotifications().firstOrNull() ?: emptyList()
                if (initialNotifs.isNotEmpty()) {
                    _notificationsFlow.value = initialNotifs
                    _unreadNotificationCountFlow.value = initialNotifs.count { !it.isRead }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("YardExpenseRepository", "Local DB pre-fill skipped: ${e.message}")
            }
        }
    }

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        }
        return uid
    }

    /**
     * Attaches auth-gated Firestore real-time snapshot listeners for the signed-in user.
     * Queries are strictly aligned with firestore.rules:
     * - Bootstrapped manager sees all records.
     * - Standard users query strictly with whereEqualTo("ownerUid", uid).
     */
    fun startListening(firebaseUser: FirebaseUser) {
        val uid = firebaseUser.uid
        if (uid.isBlank()) return
        if (activeListenerUid == uid && expensesListener != null) return
        stopListening()
        activeListenerUid = uid

        val isManager = FirebaseService.isBootstrappedManager(firebaseUser)

        val expensesQuery = if (isManager) {
            firestore.collection("expenses")
        } else {
            firestore.collection("expenses").whereEqualTo("ownerUid", uid)
        }
        expensesListener = expensesQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth.currentUser?.uid == uid) {
                    FirebaseService.handleFirestoreError(error, OperationType.LIST, "expenses")
                }
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val parsed = snapshot.documents
                    .mapNotNull { FirebaseService.docToExpense(it) }
                    .sortedByDescending { it.createdAt }
                _expensesFlow.value = parsed
            }
        }

        val receivedQuery = if (isManager) {
            firestore.collection("received_amounts")
        } else {
            firestore.collection("received_amounts").whereEqualTo("ownerUid", uid)
        }
        receivedListener = receivedQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth.currentUser?.uid == uid) {
                    FirebaseService.handleFirestoreError(error, OperationType.LIST, "received_amounts")
                }
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val parsed = snapshot.documents
                    .mapNotNull { FirebaseService.docToReceivedAmount(it) }
                    .sortedByDescending { it.createdAt }
                _receivedAmountsFlow.value = parsed
            }
        }

        val notificationsQuery = if (isManager) {
            firestore.collection("notifications")
        } else {
            firestore.collection("notifications").whereEqualTo("ownerUid", uid)
        }
        notificationsListener = notificationsQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth.currentUser?.uid == uid) {
                    FirebaseService.handleFirestoreError(error, OperationType.LIST, "notifications")
                }
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val parsed = snapshot.documents
                    .mapNotNull { FirebaseService.docToNotification(it) }
                    .sortedByDescending { it.createdAt }
                _notificationsFlow.value = parsed
                _unreadNotificationCountFlow.value = parsed.count { !it.isRead }
            }
        }

        val yardsQuery = if (isManager) {
            firestore.collection("yards")
        } else {
            firestore.collection("yards").whereEqualTo("ownerUid", uid)
        }
        yardsListener = yardsQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth.currentUser?.uid == uid) {
                    FirebaseService.handleFirestoreError(error, OperationType.LIST, "yards")
                }
                return@addSnapshotListener
            }
            if (snapshot != null && !snapshot.isEmpty) {
                val parsed = snapshot.documents
                    .mapNotNull { FirebaseService.docToYard(it) }
                    .sortedBy { it.id }
                if (parsed.isNotEmpty()) {
                    _yardsFlow.value = parsed
                }
            }
        }
    }

    fun stopListening() {
        expensesListener?.remove()
        expensesListener = null
        receivedListener?.remove()
        receivedListener = null
        notificationsListener?.remove()
        notificationsListener = null
        yardsListener?.remove()
        yardsListener = null
        activeListenerUid = null
    }

    /**
     * Ensures the 4 core local yards and default local directory exist for UI display.
     * When the bootstrapped manager signs in, syncs those 4 default yards to Firestore if empty.
     */
    suspend fun ensureSeeded(firebaseUser: FirebaseUser? = auth.currentUser) {
        seedMutex.withLock {
            if (yardDao.countYards() == 0 && userDao.countUsers() == 0) {
                database.withTransaction {
                    val intlId = yardDao.insertYard(YardEntity(name = "ساحة الدولي"))
                    val internalId = yardDao.insertYard(YardEntity(name = "ساحة الداخلي"))
                    val indId = yardDao.insertYard(YardEntity(name = "ساحة الصناعي"))
                    val alexId = yardDao.insertYard(YardEntity(name = "ساحة الإسكندرية"))

                    insertSeedUser("خضير", "خضير", "07701234567", DEFAULT_INITIAL_PASSWORD, UserRole.MANAGER, null)
                    insertSeedUser("أبو حيدر", "أبو حيدر", "07701111111", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, intlId)
                    insertSeedUser("كاظم", "كاظم", "07702222222", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, internalId)
                    insertSeedUser("جاسم", "جاسم", "07704444444", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, indId)
                    insertSeedUser("صادق", "صادق", "07703333333", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, alexId)
                }
            }

            if (_yardsFlow.value.isEmpty()) {
                _yardsFlow.value = yardDao.getAllYards()
            }

            if (firebaseUser != null && FirebaseService.isBootstrappedManager(firebaseUser)) {
                try {
                    val yardsSnapshot = firestore.collection("yards").limit(1).get().await()
                    if (yardsSnapshot.isEmpty) {
                        val defaultYards = yardDao.getAllYards().ifEmpty {
                            listOf(
                                YardEntity(id = 1L, name = "ساحة الدولي"),
                                YardEntity(id = 2L, name = "ساحة الداخلي"),
                                YardEntity(id = 3L, name = "ساحة الصناعي"),
                                YardEntity(id = 4L, name = "ساحة الإسكندرية"),
                            )
                        }
                        val uid = firebaseUser.uid
                        for (yard in defaultYards) {
                            val payload = mapOf(
                                "ownerUid" to uid,
                                "numericId" to yard.id,
                                "name" to yard.name.take(100),
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp(),
                            )
                            firestore.collection("yards").document(yard.id.toString()).set(payload).await()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FirebaseService.handleFirestoreError(e, OperationType.WRITE, "yards")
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

    /**
     * Synchronizes the authenticated Google user into Firestore /users/{uid}
     * and local Room session state so all existing screens work unchanged.
     */
    suspend fun syncGoogleUserSession(firebaseUser: FirebaseUser): RepoResult<UserEntity> {
        return try {
            val uid = firebaseUser.uid
            require(uid.isNotBlank()) { "Authenticated UID is blank" }
            val isManager = FirebaseService.isBootstrappedManager(firebaseUser)
            val role = if (isManager) UserRole.MANAGER else UserRole.WORKER
            val displayName = (firebaseUser.displayName?.takeIf { it.isNotBlank() }
                ?: if (isManager) "خضير" else firebaseUser.email?.substringBefore("@") ?: "موظف")
                .take(100)
            val email = firebaseUser.email?.take(150)

            val docRef = firestore.collection("users").document(uid)
            val existingSnap = try {
                docRef.get().await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.GET, docRef.path)
                null
            }

            if (existingSnap == null || !existingSnap.exists()) {
                val profilePayload = buildMap<String, Any> {
                    put("ownerUid", uid)
                    put("displayName", displayName)
                    if (!email.isNullOrBlank()) put("email", email)
                    put("role", role.name)
                    if (!isManager) put("assignedYardId", 1L)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                try {
                    docRef.set(profilePayload).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FirebaseService.handleFirestoreError(e, OperationType.CREATE, docRef.path)
                }
            }

            ensureSeeded(firebaseUser)

            val localUser = if (isManager) {
                userDao.findByUsernameOrPhone("خضير") ?: run {
                    val hashed = PasswordHasher.hashPassword(DEFAULT_INITIAL_PASSWORD)
                    val newUser = UserEntity(
                        fullName = displayName,
                        username = displayName,
                        phone = email ?: uid.take(12),
                        passwordHash = hashed.hash,
                        passwordSalt = hashed.salt,
                        role = UserRole.MANAGER.name,
                        assignedYardId = null,
                    )
                    val id = userDao.insertUser(newUser)
                    newUser.copy(id = id)
                }
            } else {
                val key = (email ?: uid).take(50)
                userDao.findByUsernameOrPhone(key) ?: userDao.findByUsernameOrPhone(displayName) ?: run {
                    val firstYardId = yardDao.getAllYards().firstOrNull()?.id ?: 1L
                    val hashed = PasswordHasher.hashPassword(DEFAULT_INITIAL_PASSWORD)
                    val newUser = UserEntity(
                        fullName = displayName,
                        username = key,
                        phone = key,
                        passwordHash = hashed.hash,
                        passwordSalt = hashed.salt,
                        role = UserRole.WORKER.name,
                        assignedYardId = firstYardId,
                    )
                    val id = userDao.insertUser(newUser)
                    newUser.copy(id = id)
                }
            }

            sessionDao.saveSession(SessionEntity(loggedInUserId = localUser.id))
            startListening(firebaseUser)
            RepoResult.Success(localUser)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.WRITE, "users/${auth.currentUser?.uid}")
            RepoResult.Error("تعذر تجهيز حساب المستخدم")
        }
    }

    suspend fun clearLocalSession() {
        stopListening()
        sessionDao.clearSession()
    }

    suspend fun recordExpense(
        actor: UserEntity,
        selectedYardId: Long,
        category: ExpenseCategory,
        amountIqd: Long,
        noteRaw: String,
    ): RepoResult<Long> {
        if (amountIqd !in 1L..MAX_AMOUNT_IQD) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return RepoResult.Error("يرجى تسجيل الدخول بحساب Google أولاً")
        }

        val targetYardId = if (actor.isManager) {
            selectedYardId
        } else {
            actor.assignedYardId ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
        }

        val yard = yardDao.getYardById(targetYardId)
            ?: _yardsFlow.value.firstOrNull { it.id == targetYardId }
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val note = noteRaw.trim().take(500)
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
                    isAudited = false,
                    auditedByName = null,
                    auditedAt = null,
                    createdAt = now,
                    updatedAt = now,
                ),
            )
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
            id
        }

        val docPath = "expenses/$expenseId"
        return try {
            val expenseMap = mapOf<String, Any>(
                "ownerUid" to uid,
                "numericId" to expenseId,
                "yardId" to yard.id,
                "userId" to actor.id,
                "yardNameSnapshot" to yard.name.take(100),
                "userNameSnapshot" to actor.fullName.take(100),
                "category" to category.name,
                "amountIqd" to amountIqd,
                "note" to note,
                "audited" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            firestore.collection("expenses").document(expenseId.toString()).set(expenseMap).await()

            val notifMap = mapOf<String, Any>(
                "ownerUid" to uid,
                "numericId" to expenseId,
                "yardId" to yard.id,
                "yardName" to yard.name.take(100),
                "userName" to actor.fullName.take(100),
                "category" to category.name,
                "amountIqd" to amountIqd,
                "note" to note,
                "read" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            firestore.collection("notifications").document(expenseId.toString()).set(notifMap).await()
            RepoResult.Success(expenseId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.CREATE, docPath)
            RepoResult.Error("تم الحفظ محلياً وتعذرت المزامنة حالياً")
        }
    }

    suspend fun updateExpense(
        actor: UserEntity,
        expenseId: Long,
        newCategory: ExpenseCategory,
        newAmountIqd: Long,
        newNoteRaw: String,
    ): RepoResult<Unit> {
        if (newAmountIqd !in 1L..MAX_AMOUNT_IQD) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }
        try {
            requireUserId()
        } catch (e: Exception) {
            return RepoResult.Error("يرجى تسجيل الدخول بحساب Google أولاً")
        }

        val existing = expenseDao.getExpenseById(expenseId)
            ?: _expensesFlow.value.firstOrNull { it.id == expenseId }
            ?: return RepoResult.Error("المصروف غير موجود")

        if (!actor.isManager && (existing.userId != actor.id || existing.userNameSnapshot != actor.fullName)) {
            return RepoResult.Error("لا يمكنك تعديل مصروف يخص موظفاً آخر")
        }

        val cleanNote = newNoteRaw.trim().take(500)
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
            if (!actor.isManager) {
                val editDetails = buildString {
                    append("تعديل مصروف")
                    if (existing.amountIqd != newAmountIqd) {
                        append(" (من ${FormatUtils.formatNumber(existing.amountIqd)} إلى ${FormatUtils.formatNumber(newAmountIqd)} د.ع)")
                    }
                    if (cleanNote.isNotBlank()) append(" • $cleanNote")
                }.take(500)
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

        val docPath = "expenses/$expenseId"
        return try {
            val updates = mapOf<String, Any>(
                "category" to newCategory.name,
                "amountIqd" to newAmountIqd,
                "note" to cleanNote,
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            firestore.collection("expenses").document(expenseId.toString()).update(updates).await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, docPath)
            RepoResult.Error("تعذر تحديث المصروف على الخادم")
        }
    }

    suspend fun deleteExpense(actor: UserEntity, expense: ExpenseEntity): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("الحذف مسموح للمدير فقط")
        }
        val docPath = "expenses/${expense.id}"
        return try {
            requireUserId()
            expenseDao.deleteExpense(expense)
            firestore.collection("expenses").document(expense.id.toString()).delete().await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.DELETE, docPath)
            RepoResult.Error("تعذر حذف المصروف من الخادم")
        }
    }

    suspend fun setExpenseAudit(
        actor: UserEntity,
        expenseId: Long,
        audited: Boolean,
    ): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("التدقيق متاح للمدير فقط")
        }
        val now = System.currentTimeMillis()
        val auditorName = if (audited) actor.fullName.take(100) else null
        expenseDao.setAuditStatus(
            id = expenseId,
            audited = audited,
            auditorName = auditorName,
            auditedAt = if (audited) now else null,
        )

        val docPath = "expenses/$expenseId"
        return try {
            requireUserId()
            val updates = buildMap<String, Any> {
                put("audited", audited)
                if (audited && auditorName != null) {
                    put("auditedByName", auditorName)
                    put("auditedAt", FieldValue.serverTimestamp())
                } else {
                    put("auditedByName", FieldValue.delete())
                    put("auditedAt", FieldValue.delete())
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            firestore.collection("expenses").document(expenseId.toString()).update(updates).await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, docPath)
            RepoResult.Error("تعذر تحديث حالة التدقيق")
        }
    }

    suspend fun recordReceivedAmount(
        actor: UserEntity,
        selectedYardId: Long,
        source: ReceivedSource,
        amountIqd: Long,
        noteRaw: String,
    ): RepoResult<Long> {
        if (amountIqd !in 1L..MAX_AMOUNT_IQD) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }
        val uid = try {
            requireUserId()
        } catch (e: Exception) {
            return RepoResult.Error("يرجى تسجيل الدخول بحساب Google أولاً")
        }

        val targetYardId = if (actor.isManager) {
            selectedYardId
        } else {
            actor.assignedYardId ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
        }
        val yard = yardDao.getYardById(targetYardId)
            ?: _yardsFlow.value.firstOrNull { it.id == targetYardId }
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val note = noteRaw.trim().take(500)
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
                }.take(500)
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

        val docPath = "received_amounts/$insertedId"
        return try {
            val map = mapOf<String, Any>(
                "ownerUid" to uid,
                "numericId" to insertedId,
                "yardId" to yard.id,
                "userId" to actor.id,
                "yardNameSnapshot" to yard.name.take(100),
                "userNameSnapshot" to actor.fullName.take(100),
                "source" to source.name,
                "amountIqd" to amountIqd,
                "note" to note,
                "audited" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            firestore.collection("received_amounts").document(insertedId.toString()).set(map).await()
            RepoResult.Success(insertedId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.CREATE, docPath)
            RepoResult.Error("تم الحفظ محلياً وتعذرت المزامنة حالياً")
        }
    }

    suspend fun setReceivedAmountAudit(
        actor: UserEntity,
        receivedId: Long,
        audited: Boolean,
    ): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("التدقيق متاح للمدير فقط")
        }
        val now = System.currentTimeMillis()
        val auditorName = if (audited) actor.fullName.take(100) else null
        receivedAmountDao.setReceivedAuditStatus(
            id = receivedId,
            audited = audited,
            auditorName = auditorName,
            auditedAt = if (audited) now else null,
        )

        val docPath = "received_amounts/$receivedId"
        return try {
            requireUserId()
            val updates = buildMap<String, Any> {
                put("audited", audited)
                if (audited && auditorName != null) {
                    put("auditedByName", auditorName)
                    put("auditedAt", FieldValue.serverTimestamp())
                } else {
                    put("auditedByName", FieldValue.delete())
                    put("auditedAt", FieldValue.delete())
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            firestore.collection("received_amounts").document(receivedId.toString()).update(updates).await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, docPath)
            RepoResult.Error("تعذر تحديث تدقيق المبلغ المستلم")
        }
    }

    suspend fun deleteReceivedAmount(
        actor: UserEntity,
        entity: ReceivedAmountEntity,
    ): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("الحذف مسموح للمدير فقط")
        }
        val docPath = "received_amounts/${entity.id}"
        return try {
            requireUserId()
            receivedAmountDao.deleteReceivedAmount(entity)
            firestore.collection("received_amounts").document(entity.id.toString()).delete().await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.DELETE, docPath)
            RepoResult.Error("تعذر حذف السجل من الخادم")
        }
    }

    suspend fun markNotificationRead(id: Long) {
        notificationDao.markAsRead(id)
        try {
            requireUserId()
            firestore.collection("notifications").document(id.toString()).update(
                mapOf(
                    "read" to true,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "notifications/$id")
        }
    }

    suspend fun markAllNotificationsRead() {
        notificationDao.markAllAsRead()
        try {
            val uid = requireUserId()
            val query = if (FirebaseService.isBootstrappedManager(auth.currentUser)) {
                firestore.collection("notifications").whereEqualTo("read", false)
            } else {
                firestore.collection("notifications")
                    .whereEqualTo("ownerUid", uid)
                    .whereEqualTo("read", false)
            }
            val unread = query.get().await()
            for (doc in unread.documents) {
                doc.reference.update(
                    mapOf(
                        "read" to true,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "notifications")
        }
    }

    suspend fun addYard(actor: UserEntity, yardNameRaw: String): RepoResult<Long> {
        if (!actor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        val name = yardNameRaw.trim().take(100)
        if (name.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم ساحة صحيح")
        }
        if (yardDao.getYardByName(name) != null || _yardsFlow.value.any { it.name == name }) {
            return RepoResult.Error("توجد ساحة بهذا الاسم مسبقاً")
        }
        val now = System.currentTimeMillis()
        val newId = yardDao.insertYard(YardEntity(name = name, createdAt = now))
        val docPath = "yards/$newId"
        return try {
            val uid = requireUserId()
            firestore.collection("yards").document(newId.toString()).set(
                mapOf(
                    "ownerUid" to uid,
                    "numericId" to newId,
                    "name" to name,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            RepoResult.Success(newId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.CREATE, docPath)
            RepoResult.Error("تمت إضافة الساحة محلياً وتعذرت المزامنة")
        }
    }

    suspend fun deleteYard(actor: UserEntity, yard: YardEntity): RepoResult<Unit> {
        if (!actor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        val allYards = yardDao.getAllYards()
        if (allYards.size <= 1) {
            return RepoResult.Error("يجب إبقاء ساحة واحدة على الأقل في التطبيق")
        }
        val docPath = "yards/${yard.id}"
        return try {
            requireUserId()
            database.withTransaction {
                userDao.unassignWorkersFromYard(yard.id)
                yardDao.deleteYard(yard)
            }
            firestore.collection("yards").document(yard.id.toString()).delete().await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.DELETE, docPath)
            RepoResult.Error("تعذر حذف الساحة من الخادم")
        }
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
            ?: _yardsFlow.value.firstOrNull { it.id == assignedYardId }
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
        private const val MAX_AMOUNT_IQD = 1_000_000_000_000L
    }
}
