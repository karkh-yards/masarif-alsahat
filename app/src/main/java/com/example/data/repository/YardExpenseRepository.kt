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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class RepoResult<out T> {
    data class Success<T>(val value: T) : RepoResult<T>()
    data class Error(val message: String) : RepoResult<Nothing>()
}

class YardExpenseRepository(
    private val database: AppDatabase,
    private val firestore: FirebaseFirestore? = null,
    private val auth: FirebaseAuth? = null,
) {
    constructor(context: Context) : this(
        database = AppDatabase.getInstance(context.applicationContext),
        firestore = runCatching { FirebaseService.getFirestoreOrNull(context.applicationContext) }.getOrNull(),
        auth = runCatching { FirebaseService.getAuthOrNull(context.applicationContext) }.getOrNull(),
    )

    private val yardDao = database.yardDao()
    private val userDao = database.userDao()
    private val expenseDao = database.expenseDao()
    private val receivedAmountDao = database.receivedAmountDao()
    private val notificationDao = database.notificationDao()
    private val sessionDao = database.sessionDao()

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seedMutex = Mutex()

    // Strictly empty before a valid username/code login succeeds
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

    private var activeSessionScopeKey: String? = null
    private var localExpensesCache: List<ExpenseEntity> = emptyList()
    private var remoteExpensesCache: List<ExpenseEntity> = emptyList()
    private var localReceivedCache: List<ReceivedAmountEntity> = emptyList()
    private var remoteReceivedCache: List<ReceivedAmountEntity> = emptyList()
    private var localNotificationsCache: List<NotificationEntity> = emptyList()
    private var remoteNotificationsCache: List<NotificationEntity> = emptyList()

    private var expensesRoomJob: Job? = null
    private var receivedRoomJob: Job? = null
    private var notificationsRoomJob: Job? = null
    private var yardsRoomJob: Job? = null

    private var expensesListener: ListenerRegistration? = null
    private var receivedListener: ListenerRegistration? = null
    private var notificationsListener: ListenerRegistration? = null
    private var yardsListener: ListenerRegistration? = null

    private fun currentCloudUidOrNull(): String? {
        return auth?.currentUser?.uid?.takeIf { it.isNotBlank() }
    }

    private fun publishMergedExpenses(localUser: UserEntity) {
        val mergedById = LinkedHashMap<Long, ExpenseEntity>()
        localExpensesCache.forEach { mergedById[it.id] = it }
        remoteExpensesCache.forEach { mergedById[it.id] = it }
        val filtered = if (localUser.isManager) {
            mergedById.values.toList()
        } else {
            val yardId = localUser.assignedYardId
            if (yardId == null) emptyList() else mergedById.values.filter { it.yardId == yardId }
        }
        _expensesFlow.value = filtered.sortedByDescending { it.createdAt }
    }

    private fun publishMergedReceived(localUser: UserEntity) {
        val mergedById = LinkedHashMap<Long, ReceivedAmountEntity>()
        localReceivedCache.forEach { mergedById[it.id] = it }
        remoteReceivedCache.forEach { mergedById[it.id] = it }
        val filtered = if (localUser.isManager) {
            mergedById.values.toList()
        } else {
            val yardId = localUser.assignedYardId
            if (yardId == null) emptyList() else mergedById.values.filter { it.yardId == yardId }
        }
        _receivedAmountsFlow.value = filtered.sortedByDescending { it.createdAt }
    }

    private fun publishMergedNotifications(localUser: UserEntity) {
        if (!localUser.isManager) {
            _notificationsFlow.value = emptyList()
            _unreadNotificationCountFlow.value = 0
            return
        }
        val mergedById = LinkedHashMap<Long, NotificationEntity>()
        localNotificationsCache.forEach { mergedById[it.id] = it }
        remoteNotificationsCache.forEach { mergedById[it.id] = it }
        val sorted = mergedById.values.sortedByDescending { it.createdAt }
        _notificationsFlow.value = sorted
        _unreadNotificationCountFlow.value = sorted.count { !it.isRead }
    }

    /**
     * Attaches strictly scoped Room + Firestore listeners for the authenticated app account.
     * - Manager sees all yards and all legacy/unassigned expenses so they can assign them to yards.
     * - Yard account strictly sees ONLY records belonging to its assignedYardId at BOTH DAO and Firestore query levels.
     */
    fun activateSessionForUser(localUser: UserEntity, firebaseUser: FirebaseUser?) {
        val scopeKey = "${firebaseUser?.uid ?: "local"}:${localUser.id}:${localUser.role}:${localUser.assignedYardId}"
        if (activeSessionScopeKey == scopeKey && expensesRoomJob != null) return
        stopListening(clearData = false)
        activeSessionScopeKey = scopeKey

        localExpensesCache = emptyList()
        remoteExpensesCache = emptyList()
        localReceivedCache = emptyList()
        remoteReceivedCache = emptyList()
        localNotificationsCache = emptyList()
        remoteNotificationsCache = emptyList()

        // Room DB-level scoped observation
        yardsRoomJob = repoScope.launch {
            yardDao.observeAllYards().collect { localYards ->
                if (localYards.isNotEmpty()) {
                    _yardsFlow.value = localYards
                }
            }
        }

        if (localUser.isManager) {
            expensesRoomJob = repoScope.launch {
                expenseDao.observeAllExpenses().collect { list ->
                    localExpensesCache = list
                    publishMergedExpenses(localUser)
                }
            }
            receivedRoomJob = repoScope.launch {
                receivedAmountDao.observeAllReceivedAmounts().collect { list ->
                    localReceivedCache = list
                    publishMergedReceived(localUser)
                }
            }
            notificationsRoomJob = repoScope.launch {
                notificationDao.observeAllNotifications().collect { list ->
                    localNotificationsCache = list
                    publishMergedNotifications(localUser)
                }
            }
        } else {
            val yardId = localUser.assignedYardId
            if (yardId != null) {
                expensesRoomJob = repoScope.launch {
                    expenseDao.observeExpensesForYard(yardId).collect { list ->
                        localExpensesCache = list
                        publishMergedExpenses(localUser)
                    }
                }
                receivedRoomJob = repoScope.launch {
                    receivedAmountDao.observeReceivedAmountsForYard(yardId).collect { list ->
                        localReceivedCache = list
                        publishMergedReceived(localUser)
                    }
                }
            } else {
                _expensesFlow.value = emptyList()
                _receivedAmountsFlow.value = emptyList()
            }
            _notificationsFlow.value = emptyList()
            _unreadNotificationCountFlow.value = 0
        }

        val fs = firestore ?: return
        if (firebaseUser == null) return
        val uid = firebaseUser.uid
        if (uid.isBlank()) return
        val isCloudManager = FirebaseService.isBootstrappedManager(firebaseUser)

        // Firestore query-level scoped listeners aligned with firestore.rules
        val expensesQuery = when {
            localUser.isManager && isCloudManager -> fs.collection("expenses")
            localUser.isManager -> fs.collection("expenses").whereEqualTo("ownerUid", uid)
            localUser.assignedYardId != null && isCloudManager ->
                fs.collection("expenses").whereEqualTo("yardId", localUser.assignedYardId)
            localUser.assignedYardId != null ->
                fs.collection("expenses")
                    .whereEqualTo("ownerUid", uid)
                    .whereEqualTo("yardId", localUser.assignedYardId)
            else -> null
        }

        expensesListener = expensesQuery?.addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth?.currentUser?.uid == uid) {
                    FirebaseService.handleFirestoreError(error, OperationType.LIST, "expenses")
                }
                return@addSnapshotListener
            }
            if (snapshot != null) {
                remoteExpensesCache = snapshot.documents
                    .mapNotNull { FirebaseService.docToExpense(it) }
                publishMergedExpenses(localUser)
            }
        }

        val receivedQuery = when {
            localUser.isManager && isCloudManager -> fs.collection("received_amounts")
            localUser.isManager -> fs.collection("received_amounts").whereEqualTo("ownerUid", uid)
            localUser.assignedYardId != null && isCloudManager ->
                fs.collection("received_amounts").whereEqualTo("yardId", localUser.assignedYardId)
            localUser.assignedYardId != null ->
                fs.collection("received_amounts")
                    .whereEqualTo("ownerUid", uid)
                    .whereEqualTo("yardId", localUser.assignedYardId)
            else -> null
        }

        receivedListener = receivedQuery?.addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth?.currentUser?.uid == uid) {
                    FirebaseService.handleFirestoreError(error, OperationType.LIST, "received_amounts")
                }
                return@addSnapshotListener
            }
            if (snapshot != null) {
                remoteReceivedCache = snapshot.documents
                    .mapNotNull { FirebaseService.docToReceivedAmount(it) }
                publishMergedReceived(localUser)
            }
        }

        if (localUser.isManager) {
            val notificationsQuery = if (isCloudManager) {
                fs.collection("notifications")
            } else {
                fs.collection("notifications").whereEqualTo("ownerUid", uid)
            }
            notificationsListener = notificationsQuery.addSnapshotListener { snapshot, error ->
                if (error != null) {
                    if (auth?.currentUser?.uid == uid) {
                        FirebaseService.handleFirestoreError(error, OperationType.LIST, "notifications")
                    }
                    return@addSnapshotListener
                }
                if (snapshot != null) {
                    remoteNotificationsCache = snapshot.documents
                        .mapNotNull { FirebaseService.docToNotification(it) }
                    publishMergedNotifications(localUser)
                }
            }
        }

        val yardsQuery = if (isCloudManager) {
            fs.collection("yards")
        } else {
            fs.collection("yards").whereEqualTo("ownerUid", uid)
        }
        yardsListener = yardsQuery.addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth?.currentUser?.uid == uid) {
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

    fun stopListening(clearData: Boolean = true) {
        expensesRoomJob?.cancel()
        expensesRoomJob = null
        receivedRoomJob?.cancel()
        receivedRoomJob = null
        notificationsRoomJob?.cancel()
        notificationsRoomJob = null
        yardsRoomJob?.cancel()
        yardsRoomJob = null

        expensesListener?.remove()
        expensesListener = null
        receivedListener?.remove()
        receivedListener = null
        notificationsListener?.remove()
        notificationsListener = null
        yardsListener?.remove()
        yardsListener = null
        activeSessionScopeKey = null

        if (clearData) {
            localExpensesCache = emptyList()
            remoteExpensesCache = emptyList()
            localReceivedCache = emptyList()
            remoteReceivedCache = emptyList()
            localNotificationsCache = emptyList()
            remoteNotificationsCache = emptyList()
            _expensesFlow.value = emptyList()
            _receivedAmountsFlow.value = emptyList()
            _notificationsFlow.value = emptyList()
            _unreadNotificationCountFlow.value = 0
        }
    }

    /**
     * Ensures the 4 core yards, both managers (غسان - المدير العام, عبدالله - المدير التنفيذي),
     * and default yard accounts exist while strictly preserving existing managers' login codes.
     */
    suspend fun ensureSeeded(firebaseUser: FirebaseUser? = auth?.currentUser) {
        seedMutex.withLock {
            if (yardDao.countYards() == 0 && userDao.countUsers() == 0) {
                database.withTransaction {
                    val intlId = yardDao.insertYard(YardEntity(name = "ساحة الدولي"))
                    val internalId = yardDao.insertYard(YardEntity(name = "ساحة الداخلي"))
                    val indId = yardDao.insertYard(YardEntity(name = "ساحة الصناعي"))
                    val alexId = yardDao.insertYard(YardEntity(name = "ساحة الإسكندرية"))

                    // Fresh database: General Manager Ghassan starts with default initial code;
                    // Executive Manager Abdullah is created without a code so Ghassan sets it in Manage Accounts.
                    insertSeedUser(GENERAL_MANAGER_NAME, GENERAL_MANAGER_NAME, GENERAL_MANAGER_NAME, DEFAULT_INITIAL_PASSWORD, UserRole.MANAGER, null)
                    insertSeedUserWithoutPassword(EXECUTIVE_MANAGER_NAME, EXECUTIVE_MANAGER_NAME, EXECUTIVE_MANAGER_NAME, UserRole.EXECUTIVE_MANAGER, null)
                    insertSeedUser("أبو حيدر", "أبو حيدر", "07701111111", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, intlId)
                    insertSeedUser("كاظم", "كاظم", "07702222222", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, internalId)
                    insertSeedUser("جاسم", "جاسم", "07704444444", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, indId)
                    insertSeedUser("صادق", "صادق", "07703333333", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, alexId)
                }
            } else {
                // Existing database: keep existing login codes (passwordHash/passwordSalt) and usernames untouched!
                val existingGeneral = userDao.getFirstByRole(UserRole.MANAGER.name)
                val existingExecutive = userDao.getFirstByRole(UserRole.EXECUTIVE_MANAGER.name)

                if (existingGeneral != null) {
                    if (existingGeneral.fullName != GENERAL_MANAGER_NAME) {
                        userDao.updateUser(existingGeneral.copy(fullName = GENERAL_MANAGER_NAME))
                    }
                } else {
                    val username = resolveUniqueUsername(GENERAL_MANAGER_NAME, "ghassan_mgr")
                    if (existingExecutive != null) {
                        insertSeedUserWithoutPassword(GENERAL_MANAGER_NAME, username, username, UserRole.MANAGER, null)
                    } else {
                        insertSeedUser(GENERAL_MANAGER_NAME, username, username, DEFAULT_INITIAL_PASSWORD, UserRole.MANAGER, null)
                    }
                }

                if (existingExecutive != null) {
                    if (existingExecutive.fullName != EXECUTIVE_MANAGER_NAME) {
                        userDao.updateUser(existingExecutive.copy(fullName = EXECUTIVE_MANAGER_NAME))
                    }
                } else {
                    val username = resolveUniqueUsername(EXECUTIVE_MANAGER_NAME, "abdullah_exec")
                    insertSeedUserWithoutPassword(EXECUTIVE_MANAGER_NAME, username, username, UserRole.EXECUTIVE_MANAGER, null)
                }
            }

            if (_yardsFlow.value.isEmpty()) {
                _yardsFlow.value = yardDao.getAllYards()
            }

            val fs = firestore
            if (fs != null && firebaseUser != null && FirebaseService.isBootstrappedManager(firebaseUser)) {
                try {
                    val yardsSnapshot = fs.collection("yards").limit(1).get().await()
                    if (yardsSnapshot.isEmpty) {
                        val defaultYards = yardDao.getAllYards()
                        val uid = firebaseUser.uid
                        for (yard in defaultYards) {
                            val payload = mapOf(
                                "ownerUid" to uid,
                                "numericId" to yard.id,
                                "name" to yard.name.take(100),
                                "createdAt" to FieldValue.serverTimestamp(),
                                "updatedAt" to FieldValue.serverTimestamp(),
                            )
                            fs.collection("yards").document(yard.id.toString()).set(payload).await()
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

    private suspend fun resolveUniqueUsername(preferred: String, fallback: String): String {
        if (userDao.findByUsernameIgnoreCase(preferred) == null &&
            userDao.findByUsernameOrPhone(preferred) == null
        ) {
            return preferred
        }
        var candidate = fallback
        var suffix = 2
        while (userDao.findByUsernameIgnoreCase(candidate) != null ||
            userDao.findByUsernameOrPhone(candidate) != null
        ) {
            candidate = "${fallback}_$suffix"
            suffix++
        }
        return candidate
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
                isActive = true,
            ),
        )
    }

    private suspend fun insertSeedUserWithoutPassword(
        fullName: String,
        username: String,
        phone: String,
        role: UserRole,
        yardId: Long?,
    ) {
        userDao.insertUser(
            UserEntity(
                fullName = fullName,
                username = username,
                phone = phone,
                passwordHash = "",
                passwordSalt = "",
                role = role.name,
                assignedYardId = yardId,
                isActive = true,
            ),
        )
    }

    /**
     * Initializes local accounts and restores an active username/code session without requiring Google Sign-In.
     */
    suspend fun initializeLocalSession(): RepoResult<UserEntity?> {
        return try {
            val firebaseUser = auth?.currentUser
            ensureSeeded(firebaseUser)

            val existingSession = sessionDao.getSession()
            val activeUser = existingSession?.let { userDao.getUserById(it.loggedInUserId) }
            if (activeUser != null && activeUser.isActive) {
                activateSessionForUser(activeUser, firebaseUser)
                RepoResult.Success(activeUser)
            } else {
                sessionDao.clearSession()
                stopListening(clearData = true)
                RepoResult.Success(null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RepoResult.Error("تعذر تهيئة بيانات التطبيق")
        }
    }

    /**
     * Authenticates a manager (غسان / عبدالله) or yard account using username and PBKDF2-verified code (الرمز).
     */
    suspend fun loginWithCredentials(
        usernameRaw: String,
        passwordRaw: String,
        firebaseUser: FirebaseUser? = auth?.currentUser,
    ): RepoResult<UserEntity> {
        val identifier = FormatUtils.convertArabicDigitsToLatin(usernameRaw.trim())
        val password = FormatUtils.convertArabicDigitsToLatin(passwordRaw)

        if (identifier.isBlank() || password.isBlank()) {
            return RepoResult.Error(INVALID_CREDENTIALS_MESSAGE)
        }

        ensureSeeded(firebaseUser)

        val user = userDao.findByLoginIdentifier(identifier)
            ?: return RepoResult.Error(INVALID_CREDENTIALS_MESSAGE)

        if (user.needsPasswordSetup) {
            return RepoResult.Error(PASSWORD_NOT_SET_MESSAGE)
        }

        val passwordValid = PasswordHasher.verifyPassword(
            password = password,
            expectedHash = user.passwordHash,
            salt = user.passwordSalt,
        )
        if (!passwordValid) {
            return RepoResult.Error(INVALID_CREDENTIALS_MESSAGE)
        }

        if (!user.isActive) {
            return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        }

        if (!user.isManager && user.assignedYardId == null) {
            return RepoResult.Error("هذا الحساب غير مرتبط بأي ساحة حالياً، تواصل مع المدير العام")
        }

        sessionDao.saveSession(SessionEntity(loggedInUserId = user.id))
        activateSessionForUser(user, firebaseUser)
        return RepoResult.Success(user)
    }

    suspend fun clearLocalSession() {
        stopListening(clearData = true)
        sessionDao.clearSession()
    }

    private suspend fun requireActiveActor(actor: UserEntity): UserEntity? {
        val fresh = userDao.getUserById(actor.id) ?: return null
        if (!fresh.isActive) return null
        return fresh
    }

    suspend fun recordExpense(
        actor: UserEntity,
        selectedYardId: Long,
        category: ExpenseCategory,
        amountIqd: Long,
        noteRaw: String,
    ): RepoResult<Long> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)

        if (amountIqd !in 1L..MAX_AMOUNT_IQD) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }

        // Non-manager yard accounts are strictly locked to their assignedYardId
        val targetYardId = if (activeActor.isManager) {
            selectedYardId
        } else {
            activeActor.assignedYardId ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
        }

        val yard = yardDao.getYardById(targetYardId)
            ?: _yardsFlow.value.firstOrNull { it.id == targetYardId }
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val note = noteRaw.trim().take(500)
        val now = System.currentTimeMillis()
        val actorDisplay = activeActor.displayNameWithRole

        val expenseId = database.withTransaction {
            val id = expenseDao.insertExpense(
                ExpenseEntity(
                    yardId = yard.id,
                    userId = activeActor.id,
                    yardNameSnapshot = yard.name,
                    userNameSnapshot = actorDisplay,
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
                    userName = actorDisplay,
                    category = category.name,
                    amountIqd = amountIqd,
                    note = note,
                    isRead = false,
                    createdAt = now,
                ),
            )
            id
        }

        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (fs == null || uid == null) {
            return RepoResult.Success(expenseId)
        }

        val docPath = "expenses/$expenseId"
        return try {
            val expenseMap = mapOf<String, Any>(
                "ownerUid" to uid,
                "numericId" to expenseId,
                "yardId" to yard.id,
                "userId" to activeActor.id,
                "yardNameSnapshot" to yard.name.take(100),
                "userNameSnapshot" to actorDisplay.take(100),
                "category" to category.name,
                "amountIqd" to amountIqd,
                "note" to note,
                "audited" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            fs.collection("expenses").document(expenseId.toString()).set(expenseMap).await()

            val notifMap = mapOf<String, Any>(
                "ownerUid" to uid,
                "numericId" to expenseId,
                "yardId" to yard.id,
                "yardName" to yard.name.take(100),
                "userName" to actorDisplay.take(100),
                "category" to category.name,
                "amountIqd" to amountIqd,
                "note" to note,
                "read" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            fs.collection("notifications").document(expenseId.toString()).set(notifMap).await()
            RepoResult.Success(expenseId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.CREATE, docPath)
            RepoResult.Success(expenseId)
        }
    }

    suspend fun updateExpense(
        actor: UserEntity,
        expenseId: Long,
        newCategory: ExpenseCategory,
        newAmountIqd: Long,
        newNoteRaw: String,
        newYardId: Long? = null,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)

        if (newAmountIqd !in 1L..MAX_AMOUNT_IQD) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }

        // Database-level scoping for yard accounts
        val existing = if (activeActor.isManager) {
            expenseDao.getExpenseById(expenseId)
                ?: _expensesFlow.value.firstOrNull { it.id == expenseId }
        } else {
            val yardId = activeActor.assignedYardId
                ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
            expenseDao.getExpenseByIdAndYard(expenseId, yardId)
        } ?: return RepoResult.Error("لا يمكنك تعديل مصروف يخص ساحة أخرى")

        val cleanNote = newNoteRaw.trim().take(500)
        val now = System.currentTimeMillis()

        val reassignedYard = if (activeActor.isManager && newYardId != null && newYardId != existing.yardId) {
            yardDao.getYardById(newYardId)
                ?: _yardsFlow.value.firstOrNull { it.id == newYardId }
                ?: return RepoResult.Error("الساحة المختارة غير موجودة")
        } else {
            null
        }

        val updatedRows = database.withTransaction {
            val count = if (activeActor.isManager) {
                expenseDao.updateExpense(
                    existing.copy(
                        yardId = reassignedYard?.id ?: existing.yardId,
                        yardNameSnapshot = reassignedYard?.name ?: existing.yardNameSnapshot,
                        category = newCategory.name,
                        amountIqd = newAmountIqd,
                        note = cleanNote,
                        // Editing any audited expense automatically clears its audit badge until re-audited
                        isAudited = false,
                        auditedByName = null,
                        auditedAt = null,
                        updatedAt = now,
                    ),
                )
                1
            } else {
                val yardId = activeActor.assignedYardId ?: return@withTransaction 0
                expenseDao.updateExpenseForYard(
                    id = existing.id,
                    yardId = yardId,
                    category = newCategory.name,
                    amountIqd = newAmountIqd,
                    note = cleanNote,
                    updatedAt = now,
                )
            }
            if (count > 0 && !activeActor.isManager) {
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
                        userName = activeActor.fullName,
                        category = newCategory.name,
                        amountIqd = newAmountIqd,
                        note = editDetails,
                        isRead = false,
                        createdAt = now,
                    ),
                )
            }
            count
        }

        if (updatedRows == 0) {
            return RepoResult.Error("لا يمكنك تعديل مصروف يخص ساحة أخرى")
        }

        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (fs == null || uid == null) {
            return RepoResult.Success(Unit)
        }

        val docPath = "expenses/$expenseId"
        return try {
            val updates = buildMap<String, Any> {
                put("category", newCategory.name)
                put("amountIqd", newAmountIqd)
                put("note", cleanNote)
                if (reassignedYard != null) {
                    put("yardId", reassignedYard.id)
                    put("yardNameSnapshot", reassignedYard.name.take(100))
                }
                if (existing.isAudited) {
                    put("audited", false)
                    put("auditedByName", FieldValue.delete())
                    put("auditedAt", FieldValue.delete())
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            fs.collection("expenses").document(expenseId.toString()).update(updates).await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, docPath)
            RepoResult.Success(Unit)
        }
    }

    suspend fun reassignExpenseYard(
        actor: UserEntity,
        expenseId: Long,
        targetYardId: Long,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("نقل المصاريف بين الساحات متاح للمدير فقط")
        }
        val yard = yardDao.getYardById(targetYardId)
            ?: _yardsFlow.value.firstOrNull { it.id == targetYardId }
            ?: return RepoResult.Error("الساحة المختارة غير موجودة")
        val now = System.currentTimeMillis()
        val existing = expenseDao.getExpenseById(expenseId)
        val updated = expenseDao.assignExpenseToYard(expenseId, yard.id, yard.name, now)
        if (updated == 0) {
            return RepoResult.Error("المصروف غير موجود")
        }
        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (fs == null || uid == null) {
            return RepoResult.Success(Unit)
        }
        return try {
            val updates = buildMap<String, Any> {
                put("yardId", yard.id)
                put("yardNameSnapshot", yard.name.take(100))
                if (existing?.isAudited == true) {
                    put("audited", false)
                    put("auditedByName", FieldValue.delete())
                    put("auditedAt", FieldValue.delete())
                }
                put("updatedAt", FieldValue.serverTimestamp())
            }
            fs.collection("expenses").document(expenseId.toString()).update(updates).await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "expenses/$expenseId")
            RepoResult.Success(Unit)
        }
    }

    suspend fun deleteExpense(actor: UserEntity, expense: ExpenseEntity): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)

        val docPath = "expenses/${expense.id}"
        return try {
            // Database-level ownership enforcement: yard accounts can ONLY delete their own yard's expense
            if (activeActor.isManager) {
                expenseDao.deleteExpense(expense)
            } else {
                val yardId = activeActor.assignedYardId
                    ?: return RepoResult.Error("لا يمكنك حذف مصروف يخص ساحة أخرى")
                val deletedRows = expenseDao.deleteExpenseByIdAndYard(expense.id, yardId)
                if (deletedRows == 0) {
                    return RepoResult.Error("لا يمكنك حذف مصروف يخص ساحة أخرى")
                }
            }
            val fs = firestore
            if (fs != null && currentCloudUidOrNull() != null) {
                fs.collection("expenses").document(expense.id.toString()).delete().await()
            }
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.DELETE, docPath)
            RepoResult.Success(Unit)
        }
    }

    suspend fun setExpenseAudit(
        actor: UserEntity,
        expenseId: Long,
        audited: Boolean,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("التدقيق متاح للمدير فقط")
        }
        val now = System.currentTimeMillis()
        val auditorName = if (audited) activeActor.displayNameWithRole.take(100) else null
        expenseDao.setAuditStatus(
            id = expenseId,
            audited = audited,
            auditorName = auditorName,
            auditedAt = if (audited) now else null,
        )

        val fs = firestore
        if (fs == null || currentCloudUidOrNull() == null) {
            return RepoResult.Success(Unit)
        }

        val docPath = "expenses/$expenseId"
        return try {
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
            fs.collection("expenses").document(expenseId.toString()).update(updates).await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, docPath)
            RepoResult.Success(Unit)
        }
    }

    suspend fun recordReceivedAmount(
        actor: UserEntity,
        selectedYardId: Long,
        source: ReceivedSource,
        amountIqd: Long,
        noteRaw: String,
    ): RepoResult<Long> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (amountIqd !in 1L..MAX_AMOUNT_IQD) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }

        val targetYardId = if (activeActor.isManager) {
            selectedYardId
        } else {
            activeActor.assignedYardId ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
        }
        val yard = yardDao.getYardById(targetYardId)
            ?: _yardsFlow.value.firstOrNull { it.id == targetYardId }
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val note = noteRaw.trim().take(500)
        val now = System.currentTimeMillis()
        val actorDisplay = activeActor.displayNameWithRole
        val insertedId = database.withTransaction {
            val id = receivedAmountDao.insertReceivedAmount(
                ReceivedAmountEntity(
                    yardId = yard.id,
                    userId = activeActor.id,
                    yardNameSnapshot = yard.name,
                    userNameSnapshot = actorDisplay,
                    source = source.name,
                    amountIqd = amountIqd,
                    note = note,
                    isAudited = false,
                    auditedByName = null,
                    auditedAt = null,
                    createdAt = now,
                ),
            )
            if (!activeActor.isManager) {
                val summaryNote = buildString {
                    append("مبلغ مستلم من ${source.arabicLabel}")
                    if (note.isNotBlank()) append(" • $note")
                }.take(500)
                notificationDao.insertNotification(
                    NotificationEntity(
                        yardId = yard.id,
                        yardName = yard.name,
                        userName = actorDisplay,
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

        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (fs == null || uid == null) {
            return RepoResult.Success(insertedId)
        }

        val docPath = "received_amounts/$insertedId"
        return try {
            val map = mapOf<String, Any>(
                "ownerUid" to uid,
                "numericId" to insertedId,
                "yardId" to yard.id,
                "userId" to activeActor.id,
                "yardNameSnapshot" to yard.name.take(100),
                "userNameSnapshot" to actorDisplay.take(100),
                "source" to source.name,
                "amountIqd" to amountIqd,
                "note" to note,
                "audited" to false,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            fs.collection("received_amounts").document(insertedId.toString()).set(map).await()
            RepoResult.Success(insertedId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.CREATE, docPath)
            RepoResult.Success(insertedId)
        }
    }

    suspend fun setReceivedAmountAudit(
        actor: UserEntity,
        receivedId: Long,
        audited: Boolean,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("التدقيق متاح للمدير فقط")
        }
        val now = System.currentTimeMillis()
        val auditorName = if (audited) activeActor.displayNameWithRole.take(100) else null
        receivedAmountDao.setReceivedAuditStatus(
            id = receivedId,
            audited = audited,
            auditorName = auditorName,
            auditedAt = if (audited) now else null,
        )

        val fs = firestore
        if (fs == null || currentCloudUidOrNull() == null) {
            return RepoResult.Success(Unit)
        }

        val docPath = "received_amounts/$receivedId"
        return try {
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
            fs.collection("received_amounts").document(receivedId.toString()).update(updates).await()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.UPDATE, docPath)
            RepoResult.Success(Unit)
        }
    }

    suspend fun deleteReceivedAmount(
        actor: UserEntity,
        entity: ReceivedAmountEntity,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("الحذف مسموح للمدير فقط")
        }
        val docPath = "received_amounts/${entity.id}"
        return try {
            receivedAmountDao.deleteReceivedAmount(entity)
            val fs = firestore
            if (fs != null && currentCloudUidOrNull() != null) {
                fs.collection("received_amounts").document(entity.id.toString()).delete().await()
            }
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.DELETE, docPath)
            RepoResult.Success(Unit)
        }
    }

    suspend fun markNotificationRead(id: Long) {
        notificationDao.markAsRead(id)
        val fs = firestore ?: return
        if (currentCloudUidOrNull() == null) return
        try {
            fs.collection("notifications").document(id.toString()).update(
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
        val fs = firestore ?: return
        val uid = currentCloudUidOrNull() ?: return
        try {
            val query = if (FirebaseService.isBootstrappedManager(auth?.currentUser)) {
                fs.collection("notifications").whereEqualTo("read", false)
            } else {
                fs.collection("notifications")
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
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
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
        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (fs == null || uid == null) {
            return RepoResult.Success(newId)
        }
        val docPath = "yards/$newId"
        return try {
            fs.collection("yards").document(newId.toString()).set(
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
            RepoResult.Success(newId)
        }
    }

    suspend fun deleteYard(actor: UserEntity, yard: YardEntity): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        val allYards = yardDao.getAllYards()
        if (allYards.size <= 1) {
            return RepoResult.Error("يجب إبقاء ساحة واحدة على الأقل في التطبيق")
        }
        val docPath = "yards/${yard.id}"
        return try {
            database.withTransaction {
                userDao.unassignWorkersFromYard(yard.id)
                yardDao.deleteYard(yard)
            }
            val fs = firestore
            if (fs != null && currentCloudUidOrNull() != null) {
                fs.collection("yards").document(yard.id.toString()).delete().await()
            }
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.DELETE, docPath)
            RepoResult.Success(Unit)
        }
    }

    /**
     * Creates a yard account specifying: yard name (reuses existing yard or creates new one),
     * unique username, and PBKDF2-hashed password. Never stores plaintext passwords.
     */
    suspend fun createYardAccount(
        actor: UserEntity,
        yardNameRaw: String,
        usernameRaw: String,
        passwordRaw: String,
        existingYardId: Long? = null,
    ): RepoResult<Long> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        val yardName = yardNameRaw.trim().take(100)
        val username = FormatUtils.convertArabicDigitsToLatin(usernameRaw.trim()).take(100)
        val password = FormatUtils.convertArabicDigitsToLatin(passwordRaw)

        if (existingYardId == null && yardName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم الساحة")
        }
        if (username.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم مستخدم صحيح (حرفين على الأقل)")
        }
        if (password.length < 4) {
            return RepoResult.Error("كلمة السر يجب أن تكون 4 أحرف أو أرقام على الأقل")
        }

        // Strict uniqueness check across ALL accounts (case-insensitive & trimmed)
        if (userDao.findByUsernameIgnoreCase(username) != null ||
            userDao.findByUsernameOrPhone(username) != null
        ) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً لساحة أخرى")
        }

        val yard = if (existingYardId != null && existingYardId > 0L) {
            yardDao.getYardById(existingYardId)
                ?: _yardsFlow.value.firstOrNull { it.id == existingYardId }
                ?: return RepoResult.Error("الساحة المختارة غير موجودة")
        } else {
            val found = yardDao.getYardByName(yardName)
            if (found != null) {
                found
            } else {
                val createdId = yardDao.insertYard(YardEntity(name = yardName))
                syncYardToFirestore(createdId, yardName)
                YardEntity(id = createdId, name = yardName)
            }
        }

        val hashed = PasswordHasher.hashPassword(password)
        val newEntity = UserEntity(
            fullName = yard.name,
            username = username,
            phone = username,
            passwordHash = hashed.hash,
            passwordSalt = hashed.salt,
            role = UserRole.WORKER.name,
            assignedYardId = yard.id,
            isActive = true,
        )
        val newId = userDao.insertUser(newEntity)
        syncAccountToFirestore(newEntity.copy(id = newId), isCreate = true)
        return RepoResult.Success(newId)
    }

    suspend fun addWorker(
        actor: UserEntity,
        fullNameRaw: String,
        usernameOrPhoneRaw: String,
        passwordRaw: String,
        assignedYardId: Long,
    ): RepoResult<Long> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        val fullName = fullNameRaw.trim().take(100)
        val username = FormatUtils.convertArabicDigitsToLatin(usernameOrPhoneRaw.trim()).take(100)
        val password = FormatUtils.convertArabicDigitsToLatin(passwordRaw)
        if (fullName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم الساحة أو المسؤول")
        }
        if (username.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم مستخدم صحيح")
        }
        if (password.length < 4) {
            return RepoResult.Error("كلمة السر يجب أن تكون 4 أحرف أو أرقام على الأقل")
        }
        val yard = yardDao.getYardById(assignedYardId)
            ?: _yardsFlow.value.firstOrNull { it.id == assignedYardId }
            ?: return RepoResult.Error("الساحة المختارة غير موجودة")

        if (userDao.findByUsernameIgnoreCase(username) != null ||
            userDao.findByUsernameOrPhone(username) != null
        ) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً لساحة أخرى")
        }

        val hashed = PasswordHasher.hashPassword(password)
        val newEntity = UserEntity(
            fullName = fullName,
            username = username,
            phone = username,
            passwordHash = hashed.hash,
            passwordSalt = hashed.salt,
            role = UserRole.WORKER.name,
            assignedYardId = yard.id,
            isActive = true,
        )
        val newId = userDao.insertUser(newEntity)
        syncAccountToFirestore(newEntity.copy(id = newId), isCreate = true)
        return RepoResult.Success(newId)
    }

    suspend fun updateWorker(
        actor: UserEntity,
        worker: UserEntity,
        newFullNameRaw: String,
        newUsernameRaw: String,
        newPasswordRaw: String,
        newYardId: Long,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (worker.isManager) {
            return RepoResult.Error("لا يمكن تعديل صلاحيات المدير من هنا")
        }
        val fullName = newFullNameRaw.trim().take(100)
        val username = FormatUtils.convertArabicDigitsToLatin(newUsernameRaw.trim()).take(100)
        val password = FormatUtils.convertArabicDigitsToLatin(newPasswordRaw)
        if (fullName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم الحساب")
        }
        if (username.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم مستخدم صحيح")
        }
        val existingByUsername = userDao.findByUsernameIgnoreCase(username)
        if (existingByUsername != null && existingByUsername.id != worker.id) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً لساحة أخرى")
        }
        val existingByPhone = userDao.findByUsernameOrPhone(username)
        if (existingByPhone != null && existingByPhone.id != worker.id) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً لساحة أخرى")
        }
        val hashed = if (password.isNotEmpty()) {
            if (password.length < 4) {
                return RepoResult.Error("كلمة السر يجب أن تكون 4 أحرف أو أرقام على الأقل")
            }
            PasswordHasher.hashPassword(password)
        } else {
            null
        }
        val updated = worker.copy(
            fullName = fullName,
            username = username,
            phone = username,
            assignedYardId = newYardId,
            passwordHash = hashed?.hash ?: worker.passwordHash,
            passwordSalt = hashed?.salt ?: worker.passwordSalt,
        )
        userDao.updateUser(updated)
        syncAccountToFirestore(updated, isCreate = false)
        return RepoResult.Success(Unit)
    }

    suspend fun setWorkerActive(
        actor: UserEntity,
        worker: UserEntity,
        isActive: Boolean,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (worker.isManager) {
            return RepoResult.Error("لا يمكن إيقاف حساب المدير")
        }
        userDao.setUserActive(worker.id, isActive)
        syncAccountToFirestore(worker.copy(isActive = isActive), isCreate = false)
        return RepoResult.Success(Unit)
    }

    suspend fun updateManagerPassword(
        actor: UserEntity,
        targetManager: UserEntity,
        newPasswordRaw: String,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (!targetManager.isManager) {
            return RepoResult.Error("هذا الحساب ليس حساب مدير")
        }
        val password = FormatUtils.convertArabicDigitsToLatin(newPasswordRaw)
        if (password.length < 4) {
            return RepoResult.Error("كلمة السر يجب أن تكون 4 أحرف أو أرقام على الأقل")
        }
        val hashed = PasswordHasher.hashPassword(password)
        val updated = targetManager.copy(
            passwordHash = hashed.hash,
            passwordSalt = hashed.salt,
        )
        userDao.updateUser(updated)
        syncAccountToFirestore(updated, isCreate = false)
        return RepoResult.Success(Unit)
    }

    suspend fun deleteWorker(actor: UserEntity, worker: UserEntity): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (worker.isManager) {
            return RepoResult.Error("لا يمكن حذف حساب المدير")
        }
        userDao.deleteUser(worker)
        val fs = firestore
        if (fs != null && FirebaseService.isBootstrappedManager(auth?.currentUser)) {
            try {
                fs.collection("yard_accounts").document("acct_${worker.id}").delete().await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.DELETE, "yard_accounts/acct_${worker.id}")
            }
        }
        return RepoResult.Success(Unit)
    }

    private suspend fun syncYardToFirestore(yardId: Long, yardName: String) {
        val fs = firestore ?: return
        val uid = currentCloudUidOrNull() ?: return
        if (!FirebaseService.isBootstrappedManager(auth?.currentUser)) return
        try {
            fs.collection("yards").document(yardId.toString()).set(
                mapOf(
                    "ownerUid" to uid,
                    "numericId" to yardId,
                    "name" to yardName.take(100),
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.CREATE, "yards/$yardId")
        }
    }

    private suspend fun syncAccountToFirestore(account: UserEntity, isCreate: Boolean) {
        val fs = firestore ?: return
        val uid = currentCloudUidOrNull() ?: return
        if (!FirebaseService.isBootstrappedManager(auth?.currentUser)) return
        try {
            val docRef = fs.collection("yard_accounts").document("acct_${account.id}")
            // Strictly hashed credentials only — plaintext code is NEVER written to Firestore
            if (isCreate) {
                val payload = buildMap<String, Any> {
                    put("ownerUid", uid)
                    put("numericId", account.id)
                    put("username", account.username.take(100))
                    put("displayName", account.fullName.take(100))
                    put("role", account.role)
                    account.assignedYardId?.let { put("assignedYardId", it) }
                    put("phone", account.phone.take(30))
                    put("passwordHash", account.passwordHash)
                    put("passwordSalt", account.passwordSalt)
                    put("isActive", account.isActive)
                    put("createdAt", FieldValue.serverTimestamp())
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.set(payload).await()
            } else {
                val updates = buildMap<String, Any> {
                    put("username", account.username.take(100))
                    put("displayName", account.fullName.take(100))
                    account.assignedYardId?.let { put("assignedYardId", it) }
                    put("phone", account.phone.take(30))
                    put("passwordHash", account.passwordHash)
                    put("passwordSalt", account.passwordSalt)
                    put("isActive", account.isActive)
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                docRef.update(updates).await()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(
                e,
                if (isCreate) OperationType.CREATE else OperationType.UPDATE,
                "yard_accounts/acct_${account.id}",
            )
        }
    }

    companion object {
        const val GENERAL_MANAGER_NAME = "غسان"
        const val EXECUTIVE_MANAGER_NAME = "عبدالله"
        const val DEFAULT_INITIAL_PASSWORD = "1234"
        const val INVALID_CREDENTIALS_MESSAGE = "اسم المستخدم أو الرمز غير صحيح"
        const val PASSWORD_NOT_SET_MESSAGE = "لم يتم تعيين رمز دخول لهذا الحساب بعد. يرجى من المدير العام تعيين الرمز من صفحة إدارة الحسابات."
        const val ACCOUNT_DISABLED_MESSAGE = "هذا الحساب موقوف حالياً، يرجى التواصل مع المدير"
        private const val MAX_AMOUNT_IQD = 1_000_000_000_000L
    }
}
