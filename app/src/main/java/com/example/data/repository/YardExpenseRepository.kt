package com.example.data.repository

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.example.data.firebase.FirebaseService
import com.example.data.firebase.OperationType
import com.example.data.firebase.await
import com.example.data.local.AppDatabase
import com.example.data.local.EmployeeChangeLogEntity
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.NotificationEntity
import com.example.data.local.PasswordHasher
import com.example.data.local.ReceivedAmountEntity
import com.example.data.local.ReceivedSource
import com.example.data.local.SessionEntity
import com.example.data.local.SyncActivityLogEntity
import com.example.data.local.SyncSettingsEntity
import com.example.data.local.SyncStatus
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap


sealed class RepoResult<out T> {
    data class Success<T>(val value: T) : RepoResult<T>()
    data class Error(val message: String) : RepoResult<Nothing>()
}

enum class CloudSyncStatus {
    OFFLINE_LOCAL_ONLY,
    SYNC_PAUSED,
    OFFLINE_PENDING,
    DISCONNECTED,
    CONNECTED_MANAGER,
    CONNECTED_SCOPED,
    ERROR,
}

data class CloudSyncState(
    val status: CloudSyncStatus = CloudSyncStatus.DISCONNECTED,
    val userEmail: String? = null,
    val message: String? = null,
    val isCloudManager: Boolean = false,
)

class YardExpenseRepository(
    private val database: AppDatabase,
    private val firestore: FirebaseFirestore? = null,
    private val auth: FirebaseAuth? = null,
    private val requireCloudSync: Boolean = false,
    private val onNewNotificationAlert: ((NotificationEntity) -> Unit)? = null,
) {
    constructor(context: Context) : this(
        database = AppDatabase.getInstance(context.applicationContext),
        firestore = runCatching { FirebaseService.getFirestoreOrNull(context.applicationContext) }.getOrNull(),
        auth = runCatching { FirebaseService.getAuthOrNull(context.applicationContext) }.getOrNull(),
        requireCloudSync = true,
    )

    private val yardDao = database.yardDao()
    private val userDao = database.userDao()
    private val expenseDao = database.expenseDao()
    private val receivedAmountDao = database.receivedAmountDao()
    private val notificationDao = database.notificationDao()
    private val employeeChangeLogDao = database.employeeChangeLogDao()
    private val sessionDao = database.sessionDao()
    private val syncSettingsDao = database.syncSettingsDao()
    private val syncActivityLogDao = database.syncActivityLogDao()

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seedMutex = Mutex()
    private val syncPendingMutex = Mutex()

    private val _isInternetSyncEnabledFlow = MutableStateFlow(true)
    val isInternetSyncEnabledFlow: StateFlow<Boolean> = _isInternetSyncEnabledFlow.asStateFlow()

    private val _isNetworkAvailableFlow = MutableStateFlow(true)
    val isNetworkAvailableFlow: StateFlow<Boolean> = _isNetworkAvailableFlow.asStateFlow()

    private val _isSyncingPendingFlow = MutableStateFlow(false)
    val isSyncingPendingFlow: StateFlow<Boolean> = _isSyncingPendingFlow.asStateFlow()

    private val _pendingUploadCountFlow = MutableStateFlow(0)
    val pendingUploadCountFlow: StateFlow<Int> = _pendingUploadCountFlow.asStateFlow()

    private val _syncActivityLogsFlow = MutableStateFlow<List<SyncActivityLogEntity>>(emptyList())
    val syncActivityLogsFlow: StateFlow<List<SyncActivityLogEntity>> = _syncActivityLogsFlow.asStateFlow()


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

    private val _employeeChangeLogsFlow = MutableStateFlow<List<EmployeeChangeLogEntity>>(emptyList())
    val employeeChangeLogsFlow: Flow<List<EmployeeChangeLogEntity>> = _employeeChangeLogsFlow.asStateFlow()

    private val _cloudSyncStateFlow = MutableStateFlow(
        if (firestore == null && !requireCloudSync) {
            CloudSyncState(status = CloudSyncStatus.OFFLINE_LOCAL_ONLY)
        } else {
            CloudSyncState(
                status = CloudSyncStatus.DISCONNECTED,
                message = CLOUD_REQUIRED_MESSAGE,
            )
        },
    )
    val cloudSyncStateFlow: StateFlow<CloudSyncState> = _cloudSyncStateFlow.asStateFlow()

    val usersFlow: Flow<List<UserEntity>> = userDao.observeAllUsers()
    val workersFlow: Flow<List<UserEntity>> = userDao.observeWorkers()
    val sessionFlow: Flow<SessionEntity?> = sessionDao.observeSession()

    private var activeSessionScopeKey: String? = null
    private var localExpensesCache: List<ExpenseEntity> = emptyList()
    private var remoteExpensesByDocId: Map<String, ExpenseEntity> = emptyMap()
    private var localReceivedCache: List<ReceivedAmountEntity> = emptyList()
    private var remoteReceivedByDocId: Map<String, ReceivedAmountEntity> = emptyMap()
    private var localNotificationsCache: List<NotificationEntity> = emptyList()
    private var remoteNotificationsByDocId: Map<String, NotificationEntity> = emptyMap()
    private var localEmployeeLogsCache: List<EmployeeChangeLogEntity> = emptyList()
    private var remoteEmployeeLogsByDocId: Map<String, EmployeeChangeLogEntity> = emptyMap()

    // Exact Firestore document ID maps so updates/deletes/audits never collide across devices
    private val expenseDocIdsById = ConcurrentHashMap<Long, String>()
    private val receivedDocIdsById = ConcurrentHashMap<Long, String>()
    private val notificationDocIdsById = ConcurrentHashMap<Long, String>()
    private val yardDocIdsById = ConcurrentHashMap<Long, String>()

    // Tracks already-seen notifications so sound alert fires strictly for NEW incoming notifications
    private val seenNotificationDocIds: MutableSet<String> =
        Collections.synchronizedSet(mutableSetOf<String>())
    @Volatile
    private var notificationsInitialSnapshotLoaded: Boolean = false

    private var expensesRoomJob: Job? = null
    private var receivedRoomJob: Job? = null
    private var notificationsRoomJob: Job? = null
    private var yardsRoomJob: Job? = null
    private var employeeChangeLogsRoomJob: Job? = null
    private var syncActivityLogsRoomJob: Job? = null
    private var syncSettingsJob: Job? = null

    private var expensesListener: ListenerRegistration? = null
    private var receivedListener: ListenerRegistration? = null
    private var notificationsListener: ListenerRegistration? = null
    private var yardsListener: ListenerRegistration? = null
    private var employeeChangeLogsListener: ListenerRegistration? = null
    private var syncActivityLogsListener: ListenerRegistration? = null

    init {
        syncSettingsJob = repoScope.launch {
            runCatching {
                val saved = syncSettingsDao.getSyncSettings()
                if (saved != null) {
                    _isInternetSyncEnabledFlow.value = saved.isInternetSyncEnabled
                }
            }
            refreshPendingCount()
        }
        syncActivityLogsRoomJob = repoScope.launch {
            runCatching {
                syncActivityLogDao.observeAllLogs().collect { logs ->
                    _syncActivityLogsFlow.value = logs.sortedByDescending { it.createdAt }
                }
            }
        }
    }

    private fun generateSyncId(prefix: String): String {
        return "${prefix}_${UUID.randomUUID().toString().replace("-", "")}"
    }

    private suspend fun refreshPendingCount() {
        runCatching {
            val expCount = expenseDao.getExpensesBySyncStatuses(
                listOf(SyncStatus.PENDING_UPLOAD.name, SyncStatus.LOCAL_ONLY.name),
            ).size
            val recCount = receivedAmountDao.getReceivedAmountsBySyncStatuses(
                listOf(SyncStatus.PENDING_UPLOAD.name, SyncStatus.LOCAL_ONLY.name),
            ).size
            _pendingUploadCountFlow.value = expCount + recCount
        }
    }

    private fun currentCloudUidOrNull(): String? {
        return auth?.currentUser?.uid?.takeIf { it.isNotBlank() }
    }

    private fun isCloudSessionActive(): Boolean {
        return _isInternetSyncEnabledFlow.value &&
            _isNetworkAvailableFlow.value &&
            firestore != null &&
            currentCloudUidOrNull() != null
    }


    private fun publishExpenses(localUser: UserEntity, cloudOnly: Boolean) {
        val merged = LinkedHashMap<String, ExpenseEntity>()
        // Always retain remote synced records when available (never drop visible data when toggling sync off)
        remoteExpensesByDocId.values.forEach { exp ->
            val key = exp.syncId.ifBlank { "remote_${exp.id}" }
            merged[key] = exp
        }
        if (cloudOnly) {
            // Keep unsynced local records (PENDING_UPLOAD / LOCAL_ONLY) visible until confirmed uploaded
            localExpensesCache.forEach { exp ->
                if (exp.syncStatus != SyncStatus.SYNCED.name) {
                    val key = exp.syncId.ifBlank { "local_${exp.id}" }
                    merged[key] = exp
                }
            }
        } else {
            // Offline / sync-paused mode: local rows take precedence over stale remote rows for the same syncId
            localExpensesCache.forEach { exp ->
                val key = exp.syncId.ifBlank { "local_${exp.id}" }
                merged[key] = exp
            }
        }
        val sourceList = merged.values.toList()
        val filtered = if (localUser.isManager) {
            // Manager sees ALL expenses across ALL workers and ALL yards (zero ownerUid/yardId filter)
            sourceList
        } else {
            val yardId = localUser.assignedYardId
            // Yard account strictly sees ONLY its own yard AND its own recorded expenses
            if (yardId == null) emptyList() else sourceList.filter { it.yardId == yardId && it.userId == localUser.id }
        }
        _expensesFlow.value = filtered.sortedByDescending { it.createdAt }
    }

    private fun publishReceived(localUser: UserEntity, cloudOnly: Boolean) {
        val merged = LinkedHashMap<String, ReceivedAmountEntity>()
        remoteReceivedByDocId.values.forEach { rec ->
            val key = rec.syncId.ifBlank { "remote_${rec.id}" }
            merged[key] = rec
        }
        if (cloudOnly) {
            localReceivedCache.forEach { rec ->
                if (rec.syncStatus != SyncStatus.SYNCED.name) {
                    val key = rec.syncId.ifBlank { "local_${rec.id}" }
                    merged[key] = rec
                }
            }
        } else {
            localReceivedCache.forEach { rec ->
                val key = rec.syncId.ifBlank { "local_${rec.id}" }
                merged[key] = rec
            }
        }
        val sourceList = merged.values.toList()
        val filtered = if (localUser.isManager) {
            sourceList
        } else {
            val yardId = localUser.assignedYardId
            if (yardId == null) emptyList() else sourceList.filter { it.yardId == yardId }
        }
        _receivedAmountsFlow.value = filtered.sortedByDescending { it.createdAt }
    }

    private fun publishNotifications(localUser: UserEntity, cloudOnly: Boolean) {
        if (!localUser.isManager) {
            _notificationsFlow.value = emptyList()
            _unreadNotificationCountFlow.value = 0
            return
        }
        val sourceList = if (cloudOnly) {
            remoteNotificationsByDocId.values.toList()
        } else {
            val merged = LinkedHashMap<Long, NotificationEntity>()
            localNotificationsCache.forEach { merged[it.id] = it }
            remoteNotificationsByDocId.values.forEach { merged[it.id] = it }
            merged.values.toList()
        }
        val sorted = sourceList.sortedByDescending { it.createdAt }
        _notificationsFlow.value = sorted
        _unreadNotificationCountFlow.value = sorted.count { !it.isRead }
    }


    /**
     * Attaches real-time Firestore listeners (single source of truth when cloud sync is required).
     * - Manager (غسان / عبدالله) with verified manager cloud session reads ALL yards, ALL expenses,
     *   ALL received amounts, and ALL notifications with zero ownerUid or yardId filtering.
     * - Yard account strictly sees ONLY its assignedYardId records.
     * - When requireCloudSync == true and Firebase Auth is disconnected, Room expenses are NEVER
     *   served as fake cloud data; cloudSyncStateFlow surfaces DISCONNECTED honestly.
     */
    private fun attachLocalRoomObservers(localUser: UserEntity, cloudOnly: Boolean) {
        expensesRoomJob?.cancel()
        receivedRoomJob?.cancel()
        notificationsRoomJob?.cancel()
        employeeChangeLogsRoomJob?.cancel()

        if (localUser.isManager) {
            expensesRoomJob = repoScope.launch {
                expenseDao.observeAllExpenses().collect { list ->
                    localExpensesCache = list
                    publishExpenses(localUser, cloudOnly = cloudOnly)
                }
            }
            receivedRoomJob = repoScope.launch {
                receivedAmountDao.observeAllReceivedAmounts().collect { list ->
                    localReceivedCache = list
                    publishReceived(localUser, cloudOnly = cloudOnly)
                }
            }
            if (!cloudOnly) {
                notificationsRoomJob = repoScope.launch {
                    notificationDao.observeAllNotifications().collect { list ->
                        localNotificationsCache = list
                        publishNotifications(localUser, cloudOnly = false)
                    }
                }
                employeeChangeLogsRoomJob = repoScope.launch {
                    employeeChangeLogDao.observeAllLogs().collect { list ->
                        localEmployeeLogsCache = list
                        _employeeChangeLogsFlow.value = list.sortedByDescending { it.createdAt }
                    }
                }
            }
        } else {
            val yardId = localUser.assignedYardId
            if (yardId != null) {
                expensesRoomJob = repoScope.launch {
                    expenseDao.observeExpensesForYard(yardId).collect { list ->
                        localExpensesCache = list
                        publishExpenses(localUser, cloudOnly = cloudOnly)
                    }
                }
                receivedRoomJob = repoScope.launch {
                    receivedAmountDao.observeReceivedAmountsForYard(yardId).collect { list ->
                        localReceivedCache = list
                        publishReceived(localUser, cloudOnly = cloudOnly)
                    }
                }
            } else {
                _expensesFlow.value = emptyList()
                _receivedAmountsFlow.value = emptyList()
            }
            if (!cloudOnly) {
                _notificationsFlow.value = emptyList()
                _unreadNotificationCountFlow.value = 0
                _employeeChangeLogsFlow.value = emptyList()
            }
        }
    }

    private fun stopCloudListenersOnly() {
        expensesListener?.remove()
        expensesListener = null
        receivedListener?.remove()
        receivedListener = null
        notificationsListener?.remove()
        notificationsListener = null
        yardsListener?.remove()
        yardsListener = null
        employeeChangeLogsListener?.remove()
        employeeChangeLogsListener = null
        syncActivityLogsListener?.remove()
        syncActivityLogsListener = null
        notificationsInitialSnapshotLoaded = false
        seenNotificationDocIds.clear()
    }

    private var activeLocalUserId: Long? = null

    fun activateSessionForUser(localUser: UserEntity, firebaseUser: FirebaseUser?) {
        val fs = firestore
        val uid = firebaseUser?.uid?.takeIf { it.isNotBlank() }
        val syncEnabled = _isInternetSyncEnabledFlow.value
        val online = _isNetworkAvailableFlow.value
        val scopeKey = "${uid ?: "no_cloud"}:${localUser.id}:${localUser.role}:${localUser.assignedYardId}:$requireCloudSync:$syncEnabled:$online"
        if (activeSessionScopeKey == scopeKey && (expensesListener != null || expensesRoomJob != null)) return
        val preserveCaches = activeLocalUserId == localUser.id
        stopListening(clearData = !preserveCaches)
        activeSessionScopeKey = scopeKey
        activeLocalUserId = localUser.id

        if (!preserveCaches) {
            localExpensesCache = emptyList()
            remoteExpensesByDocId = emptyMap()
            localReceivedCache = emptyList()
            remoteReceivedByDocId = emptyMap()
            localNotificationsCache = emptyList()
            remoteNotificationsByDocId = emptyMap()
            localEmployeeLogsCache = emptyList()
            remoteEmployeeLogsByDocId = emptyMap()
            expenseDocIdsById.clear()
            receivedDocIdsById.clear()
            notificationDocIdsById.clear()
            yardDocIdsById.clear()
            seenNotificationDocIds.clear()
            notificationsInitialSnapshotLoaded = false
        }

        // Always keep yards observable from Room until Firestore yards catalog loads
        yardsRoomJob = repoScope.launch {
            yardDao.observeAllYards().collect { localYards ->
                if (localYards.isNotEmpty() && (_yardsFlow.value.isEmpty() || !syncEnabled || firestore == null || !online)) {
                    _yardsFlow.value = localYards
                }
            }
        }

        // 1. Sync explicitly turned OFF by Manager/Supervisor -> run completely offline, preserve all data
        if (!syncEnabled) {
            _cloudSyncStateFlow.value = CloudSyncState(
                status = CloudSyncStatus.SYNC_PAUSED,
                userEmail = firebaseUser?.email,
                message = SYNC_PAUSED_MESSAGE,
                isCloudManager = false,
            )
            attachLocalRoomObservers(localUser, cloudOnly = false)
            return
        }

        // 2. Sync is ON, but device is currently offline -> keep working locally with PENDING_UPLOAD queue
        if (fs != null && !online) {
            _cloudSyncStateFlow.value = CloudSyncState(
                status = CloudSyncStatus.OFFLINE_PENDING,
                userEmail = firebaseUser?.email,
                message = OFFLINE_PENDING_MESSAGE,
                isCloudManager = false,
            )
            attachLocalRoomObservers(localUser, cloudOnly = false)
            return
        }

        // Strict cloud mode: NEVER hide local pending records; surface DISCONNECTED honestly
        if (requireCloudSync && (fs == null || firebaseUser == null || uid == null)) {
            attachLocalRoomObservers(localUser, cloudOnly = false)
            _cloudSyncStateFlow.value = CloudSyncState(
                status = CloudSyncStatus.DISCONNECTED,
                userEmail = firebaseUser?.email,
                message = if (fs == null) {
                    "تعذر الاتصال بقاعدة البيانات السحابية Firebase."
                } else {
                    CLOUD_REQUIRED_MESSAGE
                },
                isCloudManager = false,
            )
            return
        }

        // Explicit offline unit test mode (firestore == null && !requireCloudSync)
        if (fs == null || firebaseUser == null || uid == null) {
            _cloudSyncStateFlow.value = CloudSyncState(
                status = CloudSyncStatus.OFFLINE_LOCAL_ONLY,
                message = null,
                isCloudManager = false,
            )
            attachLocalRoomObservers(localUser, cloudOnly = false)
            return
        }

        // Always observe local Room queue so PENDING_UPLOAD / LOCAL_ONLY records remain visible alongside cloud docs
        attachLocalRoomObservers(localUser, cloudOnly = true)


        // Cloud Firestore real-time source of truth (zero Room shadowing for expenses/received/notifications)
        val isCloudManager = FirebaseService.isBootstrappedManager(firebaseUser)
        _cloudSyncStateFlow.value = when {
            isCloudManager -> CloudSyncState(
                status = CloudSyncStatus.CONNECTED_MANAGER,
                userEmail = firebaseUser.email,
                message = "متصل بالمزامنة السحابية المباشرة",
                isCloudManager = true,
            )
            localUser.isManager -> CloudSyncState(
                status = CloudSyncStatus.ERROR,
                userEmail = firebaseUser.email,
                message = "الحساب السحابي (${firebaseUser.email ?: "غير معروف"}) ليس حساب المدير العام (${FirebaseService.BOOTSTRAPPED_MANAGER_EMAIL})، لذا تمنع قواعد الأمان عرض مصاريف الموظفين الآخرين.",
                isCloudManager = false,
            )
            else -> CloudSyncState(
                status = CloudSyncStatus.CONNECTED_SCOPED,
                userEmail = firebaseUser.email,
                message = "متصل بالسحابة • مصاريفك محفوظة وتصل للمدير فوراً",
                isCloudManager = false,
            )
        }

        // Expenses real-time listener
        val expensesQuery = when {
            localUser.isManager && isCloudManager ->
                // Unfiltered: Manager reads ALL expenses from ALL workers & ALL yards
                fs.collection("expenses")
            localUser.isManager ->
                fs.collection("expenses").whereEqualTo("ownerUid", uid)
            localUser.assignedYardId != null && isCloudManager ->
                fs.collection("expenses").whereEqualTo("yardId", localUser.assignedYardId)
            localUser.assignedYardId != null ->
                // Worker reads own docs (client strictly filters to assignedYardId; avoids composite index issues)
                fs.collection("expenses").whereEqualTo("ownerUid", uid)
            else -> null
        }

        expensesListener = expensesQuery?.addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth?.currentUser?.uid == uid) {
                    FirebaseService.handleFirestoreError(error, OperationType.LIST, "expenses")
                    _cloudSyncStateFlow.value = _cloudSyncStateFlow.value.copy(
                        status = CloudSyncStatus.ERROR,
                        message = "تعذر قراءة المصاريف من السحابة: ${error.localizedMessage ?: "تحقق من الصلاحيات"}",
                    )
                }
                return@addSnapshotListener
            }
            if (snapshot != null) {
                val map = LinkedHashMap<String, ExpenseEntity>()
                for (doc in snapshot.documents) {
                    val parsed = FirebaseService.docToExpense(doc) ?: continue
                    map[doc.id] = parsed
                    expenseDocIdsById[parsed.id] = doc.id
                }
                remoteExpensesByDocId = map
                publishExpenses(localUser, cloudOnly = true)
            }
        }

        // Received amounts real-time listener
        val receivedQuery = when {
            localUser.isManager && isCloudManager -> fs.collection("received_amounts")
            localUser.isManager -> fs.collection("received_amounts").whereEqualTo("ownerUid", uid)
            localUser.assignedYardId != null && isCloudManager ->
                fs.collection("received_amounts").whereEqualTo("yardId", localUser.assignedYardId)
            localUser.assignedYardId != null ->
                fs.collection("received_amounts").whereEqualTo("ownerUid", uid)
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
                val map = LinkedHashMap<String, ReceivedAmountEntity>()
                for (doc in snapshot.documents) {
                    val parsed = FirebaseService.docToReceivedAmount(doc) ?: continue
                    map[doc.id] = parsed
                    receivedDocIdsById[parsed.id] = doc.id
                }
                remoteReceivedByDocId = map
                publishReceived(localUser, cloudOnly = true)
            }
        }

        // Notifications real-time listener (Manager gets bell count + chime for NEW unread expenses)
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
                    val map = LinkedHashMap<String, NotificationEntity>()
                    val newlyArrivedUnread = mutableListOf<NotificationEntity>()
                    for (doc in snapshot.documents) {
                        val parsed = FirebaseService.docToNotification(doc) ?: continue
                        map[doc.id] = parsed
                        notificationDocIdsById[parsed.id] = doc.id
                        if (!notificationsInitialSnapshotLoaded) {
                            seenNotificationDocIds.add(doc.id)
                        } else if (seenNotificationDocIds.add(doc.id) && !parsed.isRead) {
                            newlyArrivedUnread.add(parsed)
                        }
                    }
                    notificationsInitialSnapshotLoaded = true
                    remoteNotificationsByDocId = map
                    publishNotifications(localUser, cloudOnly = true)
                    // Play alert sound & trigger live toast for the newest incoming unread notification
                    newlyArrivedUnread.maxByOrNull { it.createdAt }?.let { newest ->
                        onNewNotificationAlert?.invoke(newest)
                    }
                }
            }
        } else {
            _notificationsFlow.value = emptyList()
            _unreadNotificationCountFlow.value = 0
        }

        // Shared Yards catalog listener (readable by ALL signed-in users so employee name updates propagate live to everyone)
        yardsListener = fs.collection("yards").addSnapshotListener { snapshot, error ->
            if (error != null) {
                if (auth?.currentUser?.uid == uid) {
                    FirebaseService.handleFirestoreError(error, OperationType.LIST, "yards")
                }
                return@addSnapshotListener
            }
            if (snapshot != null && !snapshot.isEmpty) {
                val parsed = mutableListOf<YardEntity>()
                for (doc in snapshot.documents) {
                    val rawYard = FirebaseService.docToYard(doc) ?: continue
                    val resolvedEmployee = rawYard.currentEmployeeName.ifBlank {
                        defaultEmployeeNameForYard(rawYard.name)
                    }
                    val yard = rawYard.copy(currentEmployeeName = resolvedEmployee)
                    parsed.add(yard)
                    yardDocIdsById[yard.id] = doc.id
                }
                val sorted = parsed.sortedBy { it.id }
                if (sorted.isNotEmpty()) {
                    _yardsFlow.value = sorted
                    repoScope.launch {
                        for (y in sorted) {
                            runCatching { yardDao.updateCurrentEmployeeName(y.id, y.currentEmployeeName) }
                        }
                    }
                }
            }
        }

        // Employee name change audit history listener (strictly Manager-only)
        if (localUser.isManager && isCloudManager) {
            employeeChangeLogsListener = fs.collection("employee_change_logs")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        if (auth?.currentUser?.uid == uid) {
                            FirebaseService.handleFirestoreError(error, OperationType.LIST, "employee_change_logs")
                        }
                        return@addSnapshotListener
                    }
                    if (snapshot != null) {
                        val map = LinkedHashMap<String, EmployeeChangeLogEntity>()
                        for (doc in snapshot.documents) {
                            val parsed = FirebaseService.docToEmployeeChangeLog(doc) ?: continue
                            map[doc.id] = parsed
                        }
                        remoteEmployeeLogsByDocId = map
                        _employeeChangeLogsFlow.value = map.values.sortedByDescending { it.createdAt }
                    }
                }
            syncActivityLogsListener = fs.collection("sync_activity_logs")
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        if (auth?.currentUser?.uid == uid) {
                            FirebaseService.handleFirestoreError(error, OperationType.LIST, "sync_activity_logs")
                        }
                        return@addSnapshotListener
                    }
                    if (snapshot != null) {
                        val cloudLogs = snapshot.documents.mapNotNull { FirebaseService.docToSyncActivityLog(it) }
                        if (cloudLogs.isNotEmpty()) {
                            repoScope.launch {
                                val localLogs = runCatching { syncActivityLogDao.getAllLogs() }.getOrDefault(emptyList())
                                val merged = LinkedHashMap<String, SyncActivityLogEntity>()
                                localLogs.forEach { merged["${it.createdAt}_${it.enabled}_${it.changedByName}"] = it }
                                cloudLogs.forEach { merged["${it.createdAt}_${it.enabled}_${it.changedByName}"] = it }
                                _syncActivityLogsFlow.value = merged.values.sortedByDescending { it.createdAt }
                            }
                        }
                    }
                }
        } else {
            _employeeChangeLogsFlow.value = emptyList()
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
        employeeChangeLogsRoomJob?.cancel()
        employeeChangeLogsRoomJob = null

        stopCloudListenersOnly()
        activeSessionScopeKey = null

        if (clearData) {
            activeLocalUserId = null
            localExpensesCache = emptyList()
            remoteExpensesByDocId = emptyMap()
            localReceivedCache = emptyList()
            remoteReceivedByDocId = emptyMap()
            localNotificationsCache = emptyList()
            remoteNotificationsByDocId = emptyMap()
            localEmployeeLogsCache = emptyList()
            remoteEmployeeLogsByDocId = emptyMap()
            expenseDocIdsById.clear()
            receivedDocIdsById.clear()
            notificationDocIdsById.clear()
            yardDocIdsById.clear()
            _expensesFlow.value = emptyList()
            _receivedAmountsFlow.value = emptyList()
            _notificationsFlow.value = emptyList()
            _employeeChangeLogsFlow.value = emptyList()
            _unreadNotificationCountFlow.value = 0
        }
    }

    /**
     * Enables or disables internet sync. Strictly restricted to Managers & Supervisors.
     * Turning sync OFF NEVER deletes any local or cloud data.
     */
    suspend fun setInternetSyncEnabled(
        actor: UserEntity,
        enabled: Boolean,
        firebaseUser: FirebaseUser? = auth?.currentUser,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error(SYNC_CONTROL_FORBIDDEN_MESSAGE)
        }

        val now = System.currentTimeMillis()
        val actionLabel = if (enabled) "تشغيل" else "إيقاف"
        val changedByName = activeActor.displayNameWithRole.take(100)
        val changedByRole = activeActor.roleArabicLabel.take(60)

        database.withTransaction {
            syncSettingsDao.saveSyncSettings(
                SyncSettingsEntity(
                    id = 1,
                    isInternetSyncEnabled = enabled,
                    updatedAt = now,
                    updatedByName = changedByName,
                ),
            )
            syncActivityLogDao.insertLog(
                SyncActivityLogEntity(
                    enabled = enabled,
                    actionLabel = actionLabel,
                    changedByName = changedByName,
                    changedByRole = changedByRole,
                    createdAt = now,
                ),
            )
        }

        _isInternetSyncEnabledFlow.value = enabled
        activeSessionScopeKey = null

        if (!enabled) {
            // Stop cloud listeners WITHOUT deleting or clearing any local or previously synced records
            stopCloudListenersOnly()
            attachLocalRoomObservers(activeActor, cloudOnly = false)
            _cloudSyncStateFlow.value = CloudSyncState(
                status = CloudSyncStatus.SYNC_PAUSED,
                userEmail = firebaseUser?.email,
                message = SYNC_PAUSED_MESSAGE,
                isCloudManager = false,
            )
            refreshPendingCount()
            return RepoResult.Success(Unit)
        }

        // Re-enabled: re-attach cloud session if online and trigger deduplicated upload of pending/local records
        activateSessionForUser(activeActor, firebaseUser)
        val fs = firestore
        if (_isNetworkAvailableFlow.value && fs != null && firebaseUser != null) {
            val syncLogId = generateSyncId("synclog")
            if (FirebaseService.isBootstrappedManager(firebaseUser)) {
                runCatching {
                    fs.collection("sync_activity_logs").document(syncLogId).set(
                        mapOf(
                            "ownerUid" to firebaseUser.uid,
                            "numericId" to FirebaseService.safeNumericIdFromDocId(syncLogId),
                            "enabled" to true,
                            "actionLabel" to actionLabel,
                            "changedByName" to changedByName,
                            "changedByRole" to changedByRole,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        ),
                    ).await()
                }
            }
            syncPendingRecords()
        } else {
            refreshPendingCount()
        }
        return RepoResult.Success(Unit)
    }

    /**
     * Called by NetworkMonitor (or tests) when internet availability changes.
     * Automatically resumes syncing pending records without duplicates once connectivity returns.
     */
    fun setNetworkAvailable(isOnline: Boolean) {
        val previous = _isNetworkAvailableFlow.value
        _isNetworkAvailableFlow.value = isOnline
        if (previous == isOnline) return

        repoScope.launch {
            val activeSession = runCatching { sessionDao.getSession() }.getOrNull()
            val activeUser = activeSession?.let { runCatching { userDao.getUserById(it.loggedInUserId) }.getOrNull() }
            if (activeUser == null || !activeUser.isActive) return@launch
            if (!_isInternetSyncEnabledFlow.value) return@launch

            activeSessionScopeKey = null
            activateSessionForUser(activeUser, auth?.currentUser)
            if (isOnline) {
                syncPendingRecords()
            } else {
                refreshPendingCount()
            }
        }
    }

    /**
     * Uploads any locally queued records (PENDING_UPLOAD or LOCAL_ONLY) using deterministic
     * Firestore document IDs (`syncId`) to guarantee zero duplicates on retries.
     */
    suspend fun syncPendingRecords(): Int {
        if (!_isInternetSyncEnabledFlow.value) return 0
        val fs = firestore ?: return 0
        val uid = currentCloudUidOrNull() ?: return 0
        if (!_isNetworkAvailableFlow.value) return 0

        return syncPendingMutex.withLock {
            if (!_isInternetSyncEnabledFlow.value || !_isNetworkAvailableFlow.value) return@withLock 0
            _isSyncingPendingFlow.value = true
            var uploadedCount = 0
            try {
                val statuses = listOf(SyncStatus.PENDING_UPLOAD.name, SyncStatus.LOCAL_ONLY.name)
                val pendingExpenses = expenseDao.getExpensesBySyncStatuses(statuses)
                for (exp in pendingExpenses) {
                    if (!_isInternetSyncEnabledFlow.value || !_isNetworkAvailableFlow.value) break
                    val docId = exp.syncId.ifBlank { generateSyncId("exp") }
                    if (exp.syncId.isBlank()) {
                        expenseDao.updateExpenseSyncInfo(exp.id, docId, exp.syncStatus)
                    }
                    val numericId = FirebaseService.safeNumericIdFromDocId(docId)
                    try {
                        val expenseMap = mapOf<String, Any>(
                            "ownerUid" to uid,
                            "numericId" to numericId,
                            "yardId" to exp.yardId,
                            "userId" to exp.userId,
                            "yardNameSnapshot" to exp.yardNameSnapshot.trim().take(100),
                            "userNameSnapshot" to exp.userNameSnapshot.trim().take(100),
                            "category" to exp.category,
                            "amountIqd" to exp.amountIqd,
                            "note" to exp.note.trim().take(500),
                            "audited" to false,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                        fs.collection("expenses").document(docId).set(expenseMap).await()
                        expenseDocIdsById[numericId] = docId

                        // Deterministic notification ID prevents duplicate alerts on retry
                        val notifDocId = "notif_$docId"
                        val notifNumericId = FirebaseService.safeNumericIdFromDocId(notifDocId)
                        val notifMap = mapOf<String, Any>(
                            "ownerUid" to uid,
                            "numericId" to notifNumericId,
                            "yardId" to exp.yardId,
                            "yardName" to exp.yardNameSnapshot.trim().take(100),
                            "userName" to exp.userNameSnapshot.trim().take(100),
                            "category" to exp.category,
                            "amountIqd" to exp.amountIqd,
                            "note" to exp.note.trim().take(500),
                            "read" to false,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                        runCatching {
                            fs.collection("notifications").document(notifDocId).set(notifMap).await()
                            notificationDocIdsById[notifNumericId] = notifDocId
                        }

                        expenseDao.updateExpenseSyncStatus(exp.id, SyncStatus.SYNCED.name)
                        uploadedCount++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        FirebaseService.handleFirestoreError(e, OperationType.CREATE, "expenses/$docId")
                    }
                }

                val pendingReceived = receivedAmountDao.getReceivedAmountsBySyncStatuses(statuses)
                for (rec in pendingReceived) {
                    if (!_isInternetSyncEnabledFlow.value || !_isNetworkAvailableFlow.value) break
                    val docId = rec.syncId.ifBlank { generateSyncId("rec") }
                    if (rec.syncId.isBlank()) {
                        receivedAmountDao.updateReceivedSyncInfo(rec.id, docId, rec.syncStatus)
                    }
                    val numericId = FirebaseService.safeNumericIdFromDocId(docId)
                    try {
                        val map = mapOf<String, Any>(
                            "ownerUid" to uid,
                            "numericId" to numericId,
                            "yardId" to rec.yardId,
                            "userId" to rec.userId,
                            "yardNameSnapshot" to rec.yardNameSnapshot.trim().take(100),
                            "userNameSnapshot" to rec.userNameSnapshot.trim().take(100),
                            "source" to rec.source,
                            "customSourceTitle" to rec.customSourceTitle.trim().take(150),
                            "amountIqd" to rec.amountIqd,
                            "note" to rec.note.trim().take(500),
                            "audited" to false,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                        fs.collection("received_amounts").document(docId).set(map).await()
                        receivedDocIdsById[numericId] = docId
                        receivedAmountDao.updateReceivedSyncStatus(rec.id, SyncStatus.SYNCED.name)
                        uploadedCount++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        FirebaseService.handleFirestoreError(e, OperationType.CREATE, "received_amounts/$docId")
                    }
                }
            } finally {
                _isSyncingPendingFlow.value = false
                refreshPendingCount()
            }
            uploadedCount
        }
    }

    /**
     * Ensures the 4 core yards (with initial employee names: حسنين، أحمد لعيبي، ياسر، مزهر),
     * both managers (غسان - المدير العام, عبدالله - المدير التنفيذي),
     * and default yard accounts exist while strictly preserving existing login codes and usernames.
     */
    suspend fun ensureSeeded(firebaseUser: FirebaseUser? = auth?.currentUser) {
        seedMutex.withLock {
            if (yardDao.countYards() == 0 && userDao.countUsers() == 0) {
                database.withTransaction {
                    val intlId = yardDao.insertYard(
                        YardEntity(name = "ساحة الدولي", currentEmployeeName = "حسنين"),
                    )
                    val internalId = yardDao.insertYard(
                        YardEntity(name = "ساحة الداخلي", currentEmployeeName = "أحمد لعيبي"),
                    )
                    val indId = yardDao.insertYard(
                        YardEntity(name = "ساحة الصناعي", currentEmployeeName = "ياسر"),
                    )
                    val alexId = yardDao.insertYard(
                        YardEntity(name = "ساحة الإسكندرية", currentEmployeeName = "مزهر"),
                    )

                    // Fresh database: General Manager Ghassan starts with default initial code;
                    // Executive Manager Abdullah is created without a code so Ghassan sets it in Manage Accounts.
                    insertSeedUser(GENERAL_MANAGER_NAME, GENERAL_MANAGER_NAME, GENERAL_MANAGER_NAME, DEFAULT_INITIAL_PASSWORD, UserRole.MANAGER, null)
                    insertSeedUserWithoutPassword(EXECUTIVE_MANAGER_NAME, EXECUTIVE_MANAGER_NAME, EXECUTIVE_MANAGER_NAME, UserRole.EXECUTIVE_MANAGER, null)
                    insertSeedUser("حسنين", "intl", "intl", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, intlId)
                    insertSeedUser("أحمد لعيبي", "internal", "internal", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, internalId)
                    insertSeedUser("ياسر", "industrial", "industrial", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, indId)
                    insertSeedUser("مزهر", "alex", "alex", DEFAULT_INITIAL_PASSWORD, UserRole.WORKER, alexId)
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

                // Backfill initial currentEmployeeName ONLY for yards that don't have one yet
                for (yard in yardDao.getAllYards()) {
                    if (yard.currentEmployeeName.isBlank()) {
                        val defaultEmp = defaultEmployeeNameForYard(yard.name)
                        if (defaultEmp.isNotBlank()) {
                            yardDao.updateCurrentEmployeeName(yard.id, defaultEmp)
                        }
                    }
                }
            }

            if (_yardsFlow.value.isEmpty()) {
                _yardsFlow.value = yardDao.getAllYards()
            }

            val fs = firestore
            if (fs != null && firebaseUser != null && FirebaseService.isBootstrappedManager(firebaseUser)) {
                try {
                    val yardsSnapshot = fs.collection("yards").get().await()
                    val uid = firebaseUser.uid
                    if (yardsSnapshot.isEmpty) {
                        val defaultYards = yardDao.getAllYards()
                        for (yard in defaultYards) {
                            val empName = yard.currentEmployeeName.ifBlank { defaultEmployeeNameForYard(yard.name) }
                            val payload = buildMap<String, Any> {
                                put("ownerUid", uid)
                                put("numericId", yard.id)
                                put("name", yard.name.take(100))
                                if (empName.isNotBlank()) put("currentEmployeeName", empName.take(100))
                                put("createdAt", FieldValue.serverTimestamp())
                                put("updatedAt", FieldValue.serverTimestamp())
                            }
                            fs.collection("yards").document(yard.id.toString()).set(payload).await()
                        }
                    } else {
                        for (doc in yardsSnapshot.documents) {
                            val current = doc.getString("currentEmployeeName").orEmpty().trim()
                            val name = doc.getString("name").orEmpty().trim()
                            if (current.isBlank() && name.isNotBlank()) {
                                val fallbackEmp = defaultEmployeeNameForYard(name)
                                if (fallbackEmp.isNotBlank()) {
                                    doc.reference.update(
                                        mapOf(
                                            "currentEmployeeName" to fallbackEmp.take(100),
                                            "updatedAt" to FieldValue.serverTimestamp(),
                                        ),
                                    ).await()
                                }
                            }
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

            val savedSettings = syncSettingsDao.getSyncSettings()
            if (savedSettings != null) {
                _isInternetSyncEnabledFlow.value = savedSettings.isInternetSyncEnabled
            }
            refreshPendingCount()

            val existingSession = sessionDao.getSession()
            val activeUser = existingSession?.let { userDao.getUserById(it.loggedInUserId) }
            if (activeUser != null && activeUser.isActive) {
                activateSessionForUser(activeUser, firebaseUser)
                if (_isInternetSyncEnabledFlow.value && _isNetworkAvailableFlow.value) {
                    repoScope.launch { syncPendingRecords() }
                }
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

        val yard = _yardsFlow.value.firstOrNull { it.id == targetYardId }
            ?: yardDao.getYardById(targetYardId)
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val note = noteRaw.trim().take(500)
        val normalizedYardName = yard.name.trim().take(100)
        val actorDisplay = if (activeActor.isManager) {
            activeActor.displayNameWithRole.take(100)
        } else {
            yard.currentEmployeeName.trim()
                .ifBlank { defaultEmployeeNameForYard(yard.name) }
                .ifBlank { activeActor.displayNameWithRole }
                .take(100)
        }
        val numericYardId: Long = yard.id
        val numericUserId: Long = activeActor.id

        val fs = firestore
        val uid = currentCloudUidOrNull()
        val syncEnabled = _isInternetSyncEnabledFlow.value
        val online = _isNetworkAvailableFlow.value
        val syncId = generateSyncId("exp")

        // When sync is ON, online, and authenticated: try cloud first with deterministic docId (syncId),
        // falling back cleanly to local PENDING_UPLOAD on transient/network failure so no data is lost.
        if (syncEnabled && online && fs != null && uid != null) {
            val expenseDocRef = fs.collection("expenses").document(syncId)
            val expenseNumericId = FirebaseService.safeNumericIdFromDocId(syncId)
            val notifDocId = "notif_$syncId"
            val notifDocRef = fs.collection("notifications").document(notifDocId)
            val notifNumericId = FirebaseService.safeNumericIdFromDocId(notifDocId)

            val cloudResult = try {
                val expenseMap = mapOf<String, Any>(
                    "ownerUid" to uid,
                    "numericId" to expenseNumericId,
                    "yardId" to numericYardId,
                    "userId" to numericUserId,
                    "yardNameSnapshot" to normalizedYardName,
                    "userNameSnapshot" to actorDisplay,
                    "category" to category.name,
                    "amountIqd" to amountIqd,
                    "note" to note,
                    "audited" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                expenseDocRef.set(expenseMap).await()
                expenseDocIdsById[expenseNumericId] = syncId

                val notifMap = mapOf<String, Any>(
                    "ownerUid" to uid,
                    "numericId" to notifNumericId,
                    "yardId" to numericYardId,
                    "yardName" to normalizedYardName,
                    "userName" to actorDisplay,
                    "category" to category.name,
                    "amountIqd" to amountIqd,
                    "note" to note,
                    "read" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                runCatching {
                    notifDocRef.set(notifMap).await()
                    notificationDocIdsById[notifNumericId] = notifDocId
                }
                RepoResult.Success(expenseNumericId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.CREATE, "expenses/$syncId")
                null
            }
            if (cloudResult != null) return cloudResult
        }

        // Offline / Sync-Paused / Transient Cloud Failure -> Save locally in Room without losing work
        val targetSyncStatus = if (!syncEnabled) {
            SyncStatus.LOCAL_ONLY
        } else if (fs == null && !requireCloudSync) {
            SyncStatus.SYNCED
        } else {
            SyncStatus.PENDING_UPLOAD
        }

        val now = System.currentTimeMillis()
        var createdNotification: NotificationEntity? = null
        val expenseId = database.withTransaction {
            val id = expenseDao.insertExpense(
                ExpenseEntity(
                    yardId = numericYardId,
                    userId = numericUserId,
                    yardNameSnapshot = normalizedYardName,
                    userNameSnapshot = actorDisplay,
                    category = category.name,
                    amountIqd = amountIqd,
                    note = note,
                    isAudited = false,
                    auditedByName = null,
                    auditedAt = null,
                    createdAt = now,
                    updatedAt = now,
                    syncId = syncId,
                    syncStatus = targetSyncStatus.name,
                ),
            )
            val notifEntity = NotificationEntity(
                yardId = numericYardId,
                yardName = normalizedYardName,
                userName = actorDisplay,
                category = category.name,
                amountIqd = amountIqd,
                note = note,
                isRead = false,
                createdAt = now,
            )
            val notifId = notificationDao.insertNotification(notifEntity)
            createdNotification = notifEntity.copy(id = notifId)
            id
        }
        refreshPendingCount()
        createdNotification?.let { onNewNotificationAlert?.invoke(it) }
        return RepoResult.Success(expenseId)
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

        val fs = firestore
        val uid = currentCloudUidOrNull()
        val syncEnabled = _isInternetSyncEnabledFlow.value
        val online = _isNetworkAvailableFlow.value
        val cloudMode = syncEnabled && online && fs != null && uid != null

        val existing = if (activeActor.isManager) {
            expenseDao.getExpenseById(expenseId)
                ?: _expensesFlow.value.firstOrNull { it.id == expenseId }
                ?: remoteExpensesByDocId.values.firstOrNull { it.id == expenseId }
        } else {
            val yardId = activeActor.assignedYardId
                ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
            expenseDao.getExpenseByIdAndYard(expenseId, yardId)?.takeIf { it.userId == activeActor.id }
                ?: _expensesFlow.value.firstOrNull { it.id == expenseId && it.yardId == yardId && it.userId == activeActor.id }
        } ?: return RepoResult.Error("لا يمكنك تعديل مصروف يخص ساحة أخرى")

        val cleanNote = newNoteRaw.trim().take(500)
        val reassignedYard = if (activeActor.isManager && newYardId != null && newYardId != existing.yardId) {
            _yardsFlow.value.firstOrNull { it.id == newYardId }
                ?: yardDao.getYardById(newYardId)
                ?: return RepoResult.Error("الساحة المختارة غير موجودة")
        } else {
            null
        }

        if (cloudMode && fs != null && existing.syncStatus == SyncStatus.SYNCED.name) {
            val docId = existing.syncId.ifBlank { expenseDocIdsById[expenseId] ?: expenseId.toString() }
            val cloudOk = try {
                val updates = buildMap<String, Any> {
                    put("category", newCategory.name)
                    put("amountIqd", newAmountIqd)
                    put("note", cleanNote)
                    if (reassignedYard != null) {
                        put("yardId", reassignedYard.id)
                        put("yardNameSnapshot", reassignedYard.name.trim().take(100))
                    }
                    if (existing.isAudited) {
                        put("audited", false)
                        put("auditedByName", FieldValue.delete())
                        put("auditedAt", FieldValue.delete())
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                fs.collection("expenses").document(docId).update(updates).await()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "expenses/$docId")
                false
            }
            if (cloudOk) return RepoResult.Success(Unit)
        }

        // Offline / Sync-Paused / Unsynced local record edit -> persist to Room and mark pending if sync is ON
        val now = System.currentTimeMillis()
        val effectiveSyncId = existing.syncId.ifBlank {
            expenseDocIdsById[existing.id] ?: generateSyncId("exp")
        }
        val targetSyncStatus = if (!syncEnabled) {
            SyncStatus.LOCAL_ONLY
        } else if (fs == null && !requireCloudSync) {
            SyncStatus.SYNCED
        } else {
            SyncStatus.PENDING_UPLOAD
        }
        val updatedRows = database.withTransaction {
            val localMatch = expenseDao.getExpenseBySyncId(effectiveSyncId)
                ?: expenseDao.getExpenseById(existing.id)
            val count = if (localMatch == null) {
                expenseDao.upsertExpense(
                    existing.copy(
                        yardId = reassignedYard?.id ?: existing.yardId,
                        yardNameSnapshot = reassignedYard?.name?.trim() ?: existing.yardNameSnapshot,
                        category = newCategory.name,
                        amountIqd = newAmountIqd,
                        note = cleanNote,
                        isAudited = false,
                        auditedByName = null,
                        auditedAt = null,
                        updatedAt = now,
                        syncId = effectiveSyncId,
                        syncStatus = targetSyncStatus.name,
                    ),
                )
                1
            } else if (activeActor.isManager) {
                expenseDao.updateExpense(
                    localMatch.copy(
                        yardId = reassignedYard?.id ?: localMatch.yardId,
                        yardNameSnapshot = reassignedYard?.name?.trim() ?: localMatch.yardNameSnapshot,
                        category = newCategory.name,
                        amountIqd = newAmountIqd,
                        note = cleanNote,
                        isAudited = false,
                        auditedByName = null,
                        auditedAt = null,
                        updatedAt = now,
                        syncId = effectiveSyncId,
                        syncStatus = targetSyncStatus.name,
                    ),
                )
                1
            } else {
                val yardId = activeActor.assignedYardId ?: return@withTransaction 0
                val updated = expenseDao.updateExpenseForYard(
                    id = localMatch.id,
                    yardId = yardId,
                    category = newCategory.name,
                    amountIqd = newAmountIqd,
                    note = cleanNote,
                    updatedAt = now,
                )
                if (updated > 0) {
                    expenseDao.updateExpenseSyncInfo(localMatch.id, effectiveSyncId, targetSyncStatus.name)
                }
                updated
            }
            if (count > 0 && !activeActor.isManager) {
                val yardForActor = yardDao.getYardById(existing.yardId)
                val actorDisplay = yardForActor?.currentEmployeeName?.trim()
                    ?.ifBlank { existing.userNameSnapshot }
                    ?.ifBlank { activeActor.displayNameWithRole }
                    ?: existing.userNameSnapshot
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
                        userName = actorDisplay,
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
        return if (updatedRows == 0) {
            RepoResult.Error("لا يمكنك تعديل مصروف يخص ساحة أخرى")
        } else {
            refreshPendingCount()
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
        val yard = _yardsFlow.value.firstOrNull { it.id == targetYardId }
            ?: yardDao.getYardById(targetYardId)
            ?: return RepoResult.Error("الساحة المختارة غير موجودة")

        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (requireCloudSync && (fs == null || uid == null)) {
            return RepoResult.Error(CLOUD_REQUIRED_MESSAGE)
        }

        if (fs != null && uid != null) {
            val existing = _expensesFlow.value.firstOrNull { it.id == expenseId }
                ?: return RepoResult.Error("المصروف غير موجود")
            val docId = expenseDocIdsById[expenseId] ?: expenseId.toString()
            return try {
                val updates = buildMap<String, Any> {
                    put("yardId", yard.id)
                    put("yardNameSnapshot", yard.name.trim().take(100))
                    if (existing.isAudited) {
                        put("audited", false)
                        put("auditedByName", FieldValue.delete())
                        put("auditedAt", FieldValue.delete())
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                fs.collection("expenses").document(docId).update(updates).await()
                RepoResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "expenses/$docId")
                RepoResult.Error("تعذر نقل المصروف في السحابة")
            }
        }

        val now = System.currentTimeMillis()
        val updated = expenseDao.assignExpenseToYard(expenseId, yard.id, yard.name.trim(), now)
        return if (updated == 0) RepoResult.Error("المصروف غير موجود") else RepoResult.Success(Unit)
    }

    suspend fun deleteExpense(actor: UserEntity, expense: ExpenseEntity): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)

        val fs = firestore
        val uid = currentCloudUidOrNull()
        val syncEnabled = _isInternetSyncEnabledFlow.value
        val online = _isNetworkAvailableFlow.value

        if (!activeActor.isManager && (expense.yardId != activeActor.assignedYardId || expense.userId != activeActor.id)) {
            return RepoResult.Error("لا يمكنك حذف مصروف يخص ساحة أخرى")
        }

        if (expense.syncStatus == SyncStatus.SYNCED.name && syncEnabled && online && fs != null && uid != null) {
            val docId = expense.syncId.ifBlank { expenseDocIdsById[expense.id] ?: expense.id.toString() }
            return try {
                fs.collection("expenses").document(docId).delete().await()
                expenseDocIdsById.remove(expense.id)
                runCatching { expenseDao.deleteExpense(expense) }
                refreshPendingCount()
                RepoResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.DELETE, "expenses/$docId")
                RepoResult.Error("تعذر حذف المصروف من السحابة")
            }
        }

        return try {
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
            refreshPendingCount()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RepoResult.Error("تعذر حذف المصروف")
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
        val auditorName = if (audited) activeActor.displayNameWithRole.take(100) else null

        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (requireCloudSync && (fs == null || uid == null)) {
            return RepoResult.Error(CLOUD_REQUIRED_MESSAGE)
        }

        if (fs != null && uid != null) {
            val docId = expenseDocIdsById[expenseId] ?: expenseId.toString()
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
                fs.collection("expenses").document(docId).update(updates).await()
                RepoResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "expenses/$docId")
                RepoResult.Error("تعذر تحديث حالة التدقيق في السحابة")
            }
        }

        val now = System.currentTimeMillis()
        expenseDao.setAuditStatus(
            id = expenseId,
            audited = audited,
            auditorName = auditorName,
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
        customSourceTitleRaw: String = "",
    ): RepoResult<Long> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (amountIqd !in 1L..MAX_AMOUNT_IQD) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }
        val customSourceTitle = if (source == ReceivedSource.OTHER) {
            customSourceTitleRaw.trim().take(150)
        } else {
            ""
        }
        if (source == ReceivedSource.OTHER && customSourceTitle.isBlank()) {
            return RepoResult.Error("اكتب عنوان الاستلام")
        }

        val targetYardId = if (activeActor.isManager) {
            selectedYardId
        } else {
            activeActor.assignedYardId ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
        }
        val yard = _yardsFlow.value.firstOrNull { it.id == targetYardId }
            ?: yardDao.getYardById(targetYardId)
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val note = noteRaw.trim().take(500)
        val normalizedYardName = yard.name.trim().take(100)
        val actorDisplay = if (activeActor.isManager) {
            activeActor.displayNameWithRole.take(100)
        } else {
            yard.currentEmployeeName.trim()
                .ifBlank { defaultEmployeeNameForYard(yard.name) }
                .ifBlank { activeActor.displayNameWithRole }
                .take(100)
        }
        val numericYardId: Long = yard.id
        val sourceLabel = if (source == ReceivedSource.OTHER) customSourceTitle else source.arabicLabel

        val fs = firestore
        val uid = currentCloudUidOrNull()
        val syncEnabled = _isInternetSyncEnabledFlow.value
        val online = _isNetworkAvailableFlow.value
        val syncId = generateSyncId("rec")

        if (syncEnabled && online && fs != null && uid != null) {
            val docRef = fs.collection("received_amounts").document(syncId)
            val recNumericId = FirebaseService.safeNumericIdFromDocId(syncId)
            val cloudResult = try {
                val map = mapOf<String, Any>(
                    "ownerUid" to uid,
                    "numericId" to recNumericId,
                    "yardId" to numericYardId,
                    "userId" to activeActor.id,
                    "yardNameSnapshot" to normalizedYardName,
                    "userNameSnapshot" to actorDisplay,
                    "source" to source.name,
                    "customSourceTitle" to customSourceTitle,
                    "amountIqd" to amountIqd,
                    "note" to note,
                    "audited" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                docRef.set(map).await()
                receivedDocIdsById[recNumericId] = syncId

                if (!activeActor.isManager) {
                    val notifDocId = "notif_$syncId"
                    val notifDocRef = fs.collection("notifications").document(notifDocId)
                    val notifNumericId = FirebaseService.safeNumericIdFromDocId(notifDocId)
                    val summaryNote = buildString {
                        append("مبلغ مستلم: $sourceLabel")
                        if (note.isNotBlank()) append(" • $note")
                    }.take(500)
                    val notifMap = mapOf<String, Any>(
                        "ownerUid" to uid,
                        "numericId" to notifNumericId,
                        "yardId" to numericYardId,
                        "yardName" to normalizedYardName,
                        "userName" to actorDisplay,
                        "category" to ExpenseCategory.FOOD.name,
                        "amountIqd" to amountIqd,
                        "note" to summaryNote,
                        "read" to false,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                    runCatching {
                        notifDocRef.set(notifMap).await()
                        notificationDocIdsById[notifNumericId] = notifDocId
                    }
                }
                RepoResult.Success(recNumericId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.CREATE, "received_amounts/$syncId")
                null
            }
            if (cloudResult != null) return cloudResult
        }

        val targetSyncStatus = if (!syncEnabled) {
            SyncStatus.LOCAL_ONLY
        } else if (fs == null && !requireCloudSync) {
            SyncStatus.SYNCED
        } else {
            SyncStatus.PENDING_UPLOAD
        }

        val now = System.currentTimeMillis()
        val insertedId = database.withTransaction {
            val id = receivedAmountDao.insertReceivedAmount(
                ReceivedAmountEntity(
                    yardId = numericYardId,
                    userId = activeActor.id,
                    yardNameSnapshot = normalizedYardName,
                    userNameSnapshot = actorDisplay,
                    source = source.name,
                    customSourceTitle = customSourceTitle,
                    amountIqd = amountIqd,
                    note = note,
                    isAudited = false,
                    auditedByName = null,
                    auditedAt = null,
                    createdAt = now,
                    syncId = syncId,
                    syncStatus = targetSyncStatus.name,
                ),
            )
            if (!activeActor.isManager) {
                val summaryNote = buildString {
                    append("مبلغ مستلم: $sourceLabel")
                    if (note.isNotBlank()) append(" • $note")
                }.take(500)
                notificationDao.insertNotification(
                    NotificationEntity(
                        yardId = numericYardId,
                        yardName = normalizedYardName,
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
        refreshPendingCount()
        return RepoResult.Success(insertedId)
    }

    suspend fun updateReceivedAmount(
        actor: UserEntity,
        receivedId: Long,
        newSource: ReceivedSource,
        newCustomSourceTitleRaw: String,
        newAmountIqd: Long,
        newNoteRaw: String,
        newYardId: Long? = null,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)

        if (newAmountIqd !in 1L..MAX_AMOUNT_IQD) {
            return RepoResult.Error("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)")
        }
        val cleanCustomTitle = if (newSource == ReceivedSource.OTHER) {
            newCustomSourceTitleRaw.trim().take(150)
        } else {
            ""
        }
        if (newSource == ReceivedSource.OTHER && cleanCustomTitle.isBlank()) {
            return RepoResult.Error("اكتب عنوان الاستلام")
        }

        val fs = firestore
        val uid = currentCloudUidOrNull()
        val syncEnabled = _isInternetSyncEnabledFlow.value
        val online = _isNetworkAvailableFlow.value
        val cloudMode = syncEnabled && online && fs != null && uid != null

        val existing = if (activeActor.isManager) {
            receivedAmountDao.getReceivedAmountById(receivedId)
                ?: _receivedAmountsFlow.value.firstOrNull { it.id == receivedId }
                ?: remoteReceivedByDocId.values.firstOrNull { it.id == receivedId }
        } else {
            val yardId = activeActor.assignedYardId
                ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
            val candidate = receivedAmountDao.getReceivedAmountById(receivedId)
                ?: _receivedAmountsFlow.value.firstOrNull { it.id == receivedId }
            candidate?.takeIf { it.yardId == yardId && it.userId == activeActor.id }
        } ?: return RepoResult.Error("لا يمكنك تعديل سجل يخص ساحة أخرى")

        val cleanNote = newNoteRaw.trim().take(500)
        val reassignedYard = if (activeActor.isManager && newYardId != null && newYardId != existing.yardId) {
            _yardsFlow.value.firstOrNull { it.id == newYardId }
                ?: yardDao.getYardById(newYardId)
                ?: return RepoResult.Error("الساحة المختارة غير موجودة")
        } else {
            null
        }

        if (cloudMode && fs != null && existing.syncStatus == SyncStatus.SYNCED.name) {
            val docId = existing.syncId.ifBlank { receivedDocIdsById[receivedId] ?: receivedId.toString() }
            val cloudOk = try {
                val updates = buildMap<String, Any> {
                    put("source", newSource.name)
                    put("customSourceTitle", cleanCustomTitle)
                    put("amountIqd", newAmountIqd)
                    put("note", cleanNote)
                    if (reassignedYard != null) {
                        put("yardId", reassignedYard.id)
                        put("yardNameSnapshot", reassignedYard.name.trim().take(100))
                    }
                    if (existing.isAudited) {
                        put("audited", false)
                        put("auditedByName", FieldValue.delete())
                        put("auditedAt", FieldValue.delete())
                    }
                    put("updatedAt", FieldValue.serverTimestamp())
                }
                fs.collection("received_amounts").document(docId).update(updates).await()
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "received_amounts/$docId")
                false
            }
            if (cloudOk) return RepoResult.Success(Unit)
        }

        val effectiveSyncId = existing.syncId.ifBlank {
            receivedDocIdsById[existing.id] ?: generateSyncId("rec")
        }
        val targetSyncStatus = if (!syncEnabled) {
            SyncStatus.LOCAL_ONLY
        } else if (fs == null && !requireCloudSync) {
            SyncStatus.SYNCED
        } else {
            SyncStatus.PENDING_UPLOAD
        }

        val localMatch = receivedAmountDao.getReceivedAmountBySyncId(effectiveSyncId)
            ?: receivedAmountDao.getReceivedAmountById(existing.id)
        val updatedRows = if (localMatch == null) {
            receivedAmountDao.upsertReceivedAmount(
                existing.copy(
                    yardId = reassignedYard?.id ?: existing.yardId,
                    yardNameSnapshot = reassignedYard?.name?.trim() ?: existing.yardNameSnapshot,
                    source = newSource.name,
                    customSourceTitle = cleanCustomTitle,
                    amountIqd = newAmountIqd,
                    note = cleanNote,
                    isAudited = false,
                    auditedByName = null,
                    auditedAt = null,
                    syncId = effectiveSyncId,
                    syncStatus = targetSyncStatus.name,
                ),
            )
            1
        } else if (activeActor.isManager) {
            receivedAmountDao.updateReceivedAmount(
                localMatch.copy(
                    yardId = reassignedYard?.id ?: localMatch.yardId,
                    yardNameSnapshot = reassignedYard?.name?.trim() ?: localMatch.yardNameSnapshot,
                    source = newSource.name,
                    customSourceTitle = cleanCustomTitle,
                    amountIqd = newAmountIqd,
                    note = cleanNote,
                    isAudited = false,
                    auditedByName = null,
                    auditedAt = null,
                    syncId = effectiveSyncId,
                    syncStatus = targetSyncStatus.name,
                ),
            )
        } else {
            val yardId = activeActor.assignedYardId ?: return RepoResult.Error("حسابك غير مرتبط بأي ساحة حالياً")
            val updated = receivedAmountDao.updateReceivedAmountForOwner(
                id = localMatch.id,
                yardId = yardId,
                userId = activeActor.id,
                source = newSource.name,
                customSourceTitle = cleanCustomTitle,
                amountIqd = newAmountIqd,
                note = cleanNote,
            )
            if (updated > 0) {
                receivedAmountDao.updateReceivedSyncInfo(localMatch.id, effectiveSyncId, targetSyncStatus.name)
            }
            updated
        }
        refreshPendingCount()
        return if (updatedRows == 0) {
            RepoResult.Error("لا يمكنك تعديل سجل يخص ساحة أخرى")
        } else {
            RepoResult.Success(Unit)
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
        val auditorName = if (audited) activeActor.displayNameWithRole.take(100) else null

        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (requireCloudSync && (fs == null || uid == null)) {
            return RepoResult.Error(CLOUD_REQUIRED_MESSAGE)
        }

        if (fs != null && uid != null) {
            val docId = receivedDocIdsById[receivedId] ?: receivedId.toString()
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
                fs.collection("received_amounts").document(docId).update(updates).await()
                RepoResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "received_amounts/$docId")
                RepoResult.Error("تعذر تحديث حالة تدقيق المبلغ في السحابة")
            }
        }

        val now = System.currentTimeMillis()
        receivedAmountDao.setReceivedAuditStatus(
            id = receivedId,
            audited = audited,
            auditorName = auditorName,
            auditedAt = if (audited) now else null,
        )
        return RepoResult.Success(Unit)
    }

    suspend fun deleteReceivedAmount(
        actor: UserEntity,
        entity: ReceivedAmountEntity,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager && (entity.yardId != activeActor.assignedYardId || entity.userId != activeActor.id)) {
            return RepoResult.Error("لا يمكنك حذف سجل يخص ساحة أخرى")
        }

        val fs = firestore
        val uid = currentCloudUidOrNull()
        val syncEnabled = _isInternetSyncEnabledFlow.value
        val online = _isNetworkAvailableFlow.value

        if (entity.syncStatus == SyncStatus.SYNCED.name && syncEnabled && online && fs != null && uid != null) {
            val docId = entity.syncId.ifBlank { receivedDocIdsById[entity.id] ?: entity.id.toString() }
            return try {
                fs.collection("received_amounts").document(docId).delete().await()
                receivedDocIdsById.remove(entity.id)
                runCatching { receivedAmountDao.deleteReceivedAmount(entity) }
                refreshPendingCount()
                RepoResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.DELETE, "received_amounts/$docId")
                RepoResult.Error("تعذر حذف المبلغ المستلم من السحابة")
            }
        }

        return try {
            if (activeActor.isManager) {
                receivedAmountDao.deleteReceivedAmount(entity)
            } else {
                val yardId = activeActor.assignedYardId
                    ?: return RepoResult.Error("لا يمكنك حذف سجل يخص ساحة أخرى")
                val deletedRows = receivedAmountDao.deleteReceivedAmountByOwner(entity.id, yardId, activeActor.id)
                if (deletedRows == 0) {
                    return RepoResult.Error("لا يمكنك حذف سجل يخص ساحة أخرى")
                }
            }
            refreshPendingCount()
            RepoResult.Success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RepoResult.Error("تعذر حذف المبلغ المستلم")
        }
    }

    suspend fun markNotificationRead(id: Long) {
        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (fs != null && uid != null) {
            val docId = notificationDocIdsById[id] ?: id.toString()
            try {
                fs.collection("notifications").document(docId).update(
                    mapOf(
                        "read" to true,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "notifications/$docId")
            }
            return
        }
        if (!requireCloudSync) {
            notificationDao.markAsRead(id)
        }
    }

    suspend fun markAllNotificationsRead() {
        val fs = firestore
        val uid = currentCloudUidOrNull()
        if (fs != null && uid != null) {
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
            return
        }
        if (!requireCloudSync) {
            notificationDao.markAllAsRead()
        }
    }

    /**
     * Called immediately after Google Cloud Sign-In succeeds or changes so all real-time
     * Firestore listeners immediately re-attach with the verified Firebase user token.
     */
    suspend fun refreshCloudSession(firebaseUser: FirebaseUser? = auth?.currentUser) {
        ensureSeeded(firebaseUser)
        val existingSession = sessionDao.getSession()
        val activeUser = existingSession?.let { userDao.getUserById(it.loggedInUserId) }
        if (activeUser != null && activeUser.isActive) {
            activateSessionForUser(activeUser, firebaseUser)
        } else {
            _cloudSyncStateFlow.value = if (firebaseUser == null) {
                CloudSyncState(
                    status = CloudSyncStatus.DISCONNECTED,
                    message = CLOUD_REQUIRED_MESSAGE,
                )
            } else {
                val isCloudMgr = FirebaseService.isBootstrappedManager(firebaseUser)
                CloudSyncState(
                    status = if (isCloudMgr) CloudSyncStatus.CONNECTED_MANAGER else CloudSyncStatus.CONNECTED_SCOPED,
                    userEmail = firebaseUser.email,
                    message = "متصل بالمزامنة السحابية المباشرة",
                    isCloudManager = isCloudMgr,
                )
            }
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
        newRole: UserRole = UserRole.WORKER,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (worker.isGeneralManager || worker.isExecutiveManager) {
            return RepoResult.Error("لا يمكن تعديل صلاحيات المدير من هنا")
        }
        val safeRole = if (newRole == UserRole.SUPERVISOR) UserRole.SUPERVISOR else UserRole.WORKER
        val fullName = newFullNameRaw.trim().take(100)
        val username = FormatUtils.convertArabicDigitsToLatin(newUsernameRaw.trim()).take(100)
        val password = FormatUtils.convertArabicDigitsToLatin(newPasswordRaw)
        if (fullName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم الحساب")
        }
        if (username.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم مستخدم صحيح")
        }
        if (safeRole == UserRole.WORKER) {
            val yard = yardDao.getYardById(newYardId)
                ?: _yardsFlow.value.firstOrNull { it.id == newYardId }
                ?: return RepoResult.Error("الساحة المختارة غير موجودة")
            if (yard.id <= 0L) {
                return RepoResult.Error("الساحة المختارة غير موجودة")
            }
        }
        val existingByUsername = userDao.findByUsernameIgnoreCase(username)
        if (existingByUsername != null && existingByUsername.id != worker.id) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً لحساب آخر")
        }
        val existingByPhone = userDao.findByUsernameOrPhone(username)
        if (existingByPhone != null && existingByPhone.id != worker.id) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً لحساب آخر")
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
            role = safeRole.name,
            assignedYardId = if (safeRole == UserRole.SUPERVISOR) null else newYardId,
            passwordHash = hashed?.hash ?: worker.passwordHash,
            passwordSalt = hashed?.salt ?: worker.passwordSalt,
        )
        userDao.updateUser(updated)
        syncAccountToFirestore(updated, isCreate = false)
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
            return RepoResult.Error("هذا الحساب ليس حساب مدير أو مشرف")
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

    suspend fun addSupervisor(
        actor: UserEntity,
        fullNameRaw: String,
        usernameOrPhoneRaw: String,
        passwordRaw: String,
    ): RepoResult<Long> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدراء والمشرفين فقط")
        }
        val fullName = fullNameRaw.trim().take(100)
        val username = FormatUtils.convertArabicDigitsToLatin(usernameOrPhoneRaw.trim()).take(100)
        val password = FormatUtils.convertArabicDigitsToLatin(passwordRaw)
        if (fullName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم المشرف")
        }
        if (username.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم مستخدم صحيح")
        }
        if (password.length < 4) {
            return RepoResult.Error("كلمة السر يجب أن تكون 4 أحرف أو أرقام على الأقل")
        }
        if (userDao.findByUsernameIgnoreCase(username) != null ||
            userDao.findByUsernameOrPhone(username) != null
        ) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً")
        }

        val hashed = PasswordHasher.hashPassword(password)
        val newEntity = UserEntity(
            fullName = fullName,
            username = username,
            phone = username,
            passwordHash = hashed.hash,
            passwordSalt = hashed.salt,
            role = UserRole.SUPERVISOR.name,
            assignedYardId = null,
            isActive = true,
        )
        val newId = userDao.insertUser(newEntity)
        syncAccountToFirestore(newEntity.copy(id = newId), isCreate = true)
        return RepoResult.Success(newId)
    }

    suspend fun updateSupervisor(
        actor: UserEntity,
        supervisor: UserEntity,
        newFullNameRaw: String,
        newUsernameRaw: String,
        newPasswordRaw: String,
        newRole: UserRole = UserRole.SUPERVISOR,
        newYardId: Long? = null,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (supervisor.isGeneralManager || supervisor.isExecutiveManager) {
            return RepoResult.Error("لا يمكن تعديل حساب المدير من هنا")
        }
        val safeRole = if (newRole == UserRole.WORKER) UserRole.WORKER else UserRole.SUPERVISOR
        val fullName = newFullNameRaw.trim().take(100)
        val username = FormatUtils.convertArabicDigitsToLatin(newUsernameRaw.trim()).take(100)
        val password = FormatUtils.convertArabicDigitsToLatin(newPasswordRaw)
        if (fullName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم الحساب")
        }
        if (username.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم مستخدم صحيح")
        }
        val resolvedYardId = if (safeRole == UserRole.WORKER) {
            val targetId = newYardId ?: supervisor.assignedYardId ?: 0L
            val yard = yardDao.getYardById(targetId)
                ?: _yardsFlow.value.firstOrNull { it.id == targetId }
                ?: return RepoResult.Error("الساحة المختارة غير موجودة")
            yard.id
        } else {
            null
        }
        val existingByUsername = userDao.findByUsernameIgnoreCase(username)
        if (existingByUsername != null && existingByUsername.id != supervisor.id) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً")
        }
        val existingByPhone = userDao.findByUsernameOrPhone(username)
        if (existingByPhone != null && existingByPhone.id != supervisor.id) {
            return RepoResult.Error("اسم المستخدم مستخدم مسبقاً")
        }
        val hashed = if (password.isNotEmpty()) {
            if (password.length < 4) {
                return RepoResult.Error("كلمة السر يجب أن تكون 4 أحرف أو أرقام على الأقل")
            }
            PasswordHasher.hashPassword(password)
        } else {
            null
        }
        val updated = supervisor.copy(
            fullName = fullName,
            username = username,
            phone = username,
            role = safeRole.name,
            assignedYardId = resolvedYardId,
            passwordHash = hashed?.hash ?: supervisor.passwordHash,
            passwordSalt = hashed?.salt ?: supervisor.passwordSalt,
        )
        userDao.updateUser(updated)
        syncAccountToFirestore(updated, isCreate = false)
        return RepoResult.Success(Unit)
    }

    suspend fun setUserActive(
        actor: UserEntity,
        targetUser: UserEntity,
        isActive: Boolean,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (targetUser.isGeneralManager || targetUser.isExecutiveManager) {
            return RepoResult.Error("لا يمكن إيقاف حساب المدير")
        }
        if (!isActive && targetUser.id == activeActor.id) {
            return RepoResult.Error("لا يمكن إيقاف الحساب المسجل دخوله حالياً")
        }
        userDao.setUserActive(targetUser.id, isActive)
        syncAccountToFirestore(targetUser.copy(isActive = isActive), isCreate = false)
        return RepoResult.Success(Unit)
    }

    suspend fun setWorkerActive(
        actor: UserEntity,
        worker: UserEntity,
        isActive: Boolean,
    ): RepoResult<Unit> {
        return setUserActive(actor, worker, isActive)
    }

    suspend fun deleteUser(actor: UserEntity, targetUser: UserEntity): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("هذه العملية متاحة للمدير فقط")
        }
        if (targetUser.isGeneralManager || targetUser.isExecutiveManager) {
            return RepoResult.Error("لا يمكن حذف حساب المدير")
        }
        if (targetUser.id == activeActor.id) {
            return RepoResult.Error("لا يمكن حذف الحساب المسجل دخوله حالياً")
        }
        userDao.deleteUser(targetUser)
        val fs = firestore
        if (fs != null && FirebaseService.isBootstrappedManager(auth?.currentUser)) {
            try {
                fs.collection("yard_accounts").document("acct_${targetUser.id}").delete().await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.DELETE, "yard_accounts/acct_${targetUser.id}")
            }
        }
        return RepoResult.Success(Unit)
    }

    suspend fun deleteWorker(actor: UserEntity, worker: UserEntity): RepoResult<Unit> {
        return deleteUser(actor, worker)
    }

    suspend fun updateYardEmployeeName(
        actor: UserEntity,
        yardId: Long,
        newEmployeeNameRaw: String,
    ): RepoResult<Unit> {
        val activeActor = requireActiveActor(actor)
            ?: return RepoResult.Error(ACCOUNT_DISABLED_MESSAGE)
        if (!activeActor.isManager) {
            return RepoResult.Error("تعديل اسم موظف الساحة متاح للمدير العام والمدير التنفيذي فقط")
        }
        val newName = newEmployeeNameRaw.trim().take(100)
        if (newName.length < 2) {
            return RepoResult.Error("يرجى إدخال اسم موظف صحيح (حرفين على الأقل)")
        }

        val yard = _yardsFlow.value.firstOrNull { it.id == yardId }
            ?: yardDao.getYardById(yardId)
            ?: return RepoResult.Error("الساحة المحددة غير موجودة")

        val oldName = yard.currentEmployeeName.trim()
            .ifBlank { defaultEmployeeNameForYard(yard.name) }
            .ifBlank { "غير محدد" }
        if (oldName == newName) {
            return RepoResult.Error("الاسم الجديد مطابق للاسم الحالي")
        }

        val changedByName = activeActor.displayNameWithRole.take(100)
        val yardName = yard.name.trim().take(100)
        val fs = firestore
        val uid = currentCloudUidOrNull()

        if (requireCloudSync && (fs == null || uid == null)) {
            return RepoResult.Error(CLOUD_REQUIRED_MESSAGE)
        }

        if (fs != null && uid != null) {
            val yardDocId = yardDocIdsById[yard.id] ?: yard.id.toString()
            val logDocRef = fs.collection("employee_change_logs").document()
            val logNumericId = FirebaseService.safeNumericIdFromDocId(logDocRef.id)
            return try {
                fs.collection("yards").document(yardDocId).update(
                    mapOf(
                        "currentEmployeeName" to newName,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ),
                ).await()

                val logPayload = mapOf<String, Any>(
                    "ownerUid" to uid,
                    "numericId" to logNumericId,
                    "yardId" to yard.id,
                    "yardName" to yardName,
                    "oldName" to oldName.take(100),
                    "newName" to newName,
                    "changedByName" to changedByName,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
                logDocRef.set(logPayload).await()

                runCatching { yardDao.updateCurrentEmployeeName(yard.id, newName) }
                _yardsFlow.value = _yardsFlow.value.map {
                    if (it.id == yard.id) it.copy(currentEmployeeName = newName) else it
                }
                RepoResult.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FirebaseService.handleFirestoreError(e, OperationType.UPDATE, "yards/$yardDocId")
                RepoResult.Error("تعذر تعديل اسم الموظف في السحابة: ${e.localizedMessage ?: "تحقق من الصلاحيات"}")
            }
        }

        // Offline unit test mode
        val now = System.currentTimeMillis()
        database.withTransaction {
            yardDao.updateCurrentEmployeeName(yard.id, newName)
            employeeChangeLogDao.insertLog(
                EmployeeChangeLogEntity(
                    yardId = yard.id,
                    yardName = yardName,
                    oldName = oldName,
                    newName = newName,
                    changedByName = changedByName,
                    createdAt = now,
                ),
            )
        }
        _yardsFlow.value = yardDao.getAllYards()
        return RepoResult.Success(Unit)
    }

    private suspend fun syncYardToFirestore(yardId: Long, yardName: String) {
        val fs = firestore ?: return
        val uid = currentCloudUidOrNull() ?: return
        if (!FirebaseService.isBootstrappedManager(auth?.currentUser)) return
        try {
            val empName = defaultEmployeeNameForYard(yardName)
            val payload = buildMap<String, Any> {
                put("ownerUid", uid)
                put("numericId", yardId)
                put("name", yardName.take(100))
                if (empName.isNotBlank()) put("currentEmployeeName", empName.take(100))
                put("createdAt", FieldValue.serverTimestamp())
                put("updatedAt", FieldValue.serverTimestamp())
            }
            fs.collection("yards").document(yardId.toString()).set(payload).await()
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
                    put("role", account.role)
                    val yId = account.assignedYardId
                    if (yId != null) {
                        put("assignedYardId", yId)
                    } else {
                        put("assignedYardId", FieldValue.delete())
                    }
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
        const val CLOUD_REQUIRED_MESSAGE = "المزامنة السحابية غير متصلة حالياً. اضغط «ربط السحابة (Google)» حتى تظهر مصاريف كل الساحات مباشرة لدى المدير غسان ولا تضيع محلياً."
        const val SYNC_PAUSED_MESSAGE = "المزامنة متوقفة — يعمل التطبيق بدون إنترنت وتحفظ البيانات محلياً فقط دون حذف أي سجل."
        const val OFFLINE_PENDING_MESSAGE = "لا يوجد اتصال بالإنترنت — تُحفظ السجلات محلياً بحالة «بانتظار الرفع» وتُرفع تلقائياً عند عودة الشبكة."
        const val SYNC_CONTROL_FORBIDDEN_MESSAGE = "التحكم بالمزامنة متاح للمدراء والمشرفين فقط"
        private const val MAX_AMOUNT_IQD = 1_000_000_000_000L

        fun defaultEmployeeNameForYard(yardName: String): String {
            return when {
                yardName.contains("الدولي") -> "حسنين"
                yardName.contains("الإسكندرية") || yardName.contains("الاسكندرية") -> "مزهر"
                yardName.contains("الصناعي") -> "ياسر"
                yardName.contains("الداخلي") -> "أحمد لعيبي"
                else -> ""
            }
        }
    }
}
