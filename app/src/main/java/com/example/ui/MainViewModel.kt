package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AuditFilter
import com.example.data.local.DateFilter
import com.example.data.local.EmployeeChangeLogEntity
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.NotificationEntity
import com.example.data.local.ReceivedAmountEntity
import com.example.data.local.ReceivedSource
import com.example.data.local.SyncActivityLogEntity
import com.example.data.local.UserEntity
import com.example.data.local.UserRole
import com.example.data.local.YardEntity
import com.example.data.repository.CloudSyncState
import com.example.data.repository.CloudSyncStatus
import com.example.data.repository.RepoResult
import com.example.data.repository.YardExpenseRepository
import com.example.util.FormatUtils
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppScreen {
    HOME,
    LOG,
    CATEGORY_TABLE,
    RECEIVED,
    UNIFIED_YARDS,
    NOTIFICATIONS,
    MANAGE,
}

data class CategoryTableFilterState(
    val selectedYardId: Long? = null,
    val dateFilter: DateFilter = DateFilter.ALL,
    val exactDateMillis: Long? = null,
    val auditFilter: AuditFilter = AuditFilter.ALL,
)

data class ExpenseFilterState(
    val searchQuery: String = "",
    val selectedYardId: Long? = null,
    val selectedCategory: ExpenseCategory? = null,
    val selectedWorkerName: String? = null,
    val dateFilter: DateFilter = DateFilter.TODAY,
    val auditFilter: AuditFilter = AuditFilter.ALL,
)

data class ReceivedFilterState(
    val sourceFilter: ReceivedSource? = null,
    val selectedYardId: Long? = null,
    val dateFilter: DateFilter = DateFilter.ALL,
    val auditFilter: AuditFilter = AuditFilter.ALL,
)

data class UnifiedYardFilterState(
    val selectedYardId: Long? = null,
    val dateFilter: DateFilter = DateFilter.ALL,
    val exactDateMillis: Long? = null,
    val auditFilter: AuditFilter = AuditFilter.ALL,
)

data class YardUnifiedSummary(
    val yardId: Long,
    val yardName: String,
    val isDeletedYard: Boolean,
    val benzineTotal: Long,
    val gasOilTotal: Long,
    val foodTotal: Long,
    val repairTotal: Long,
    val receiptsTotal: Long = 0L,
    val grandTotal: Long,
    val receivedTotal: Long,
    val netBalanceIqd: Long,
    val auditedCount: Int,
    val pendingCount: Int,
    val expenses: List<ExpenseEntity>,
)

data class YardExpensesUiState(
    val isReady: Boolean = false,
    val currentUser: UserEntity? = null,
    val currentScreen: AppScreen = AppScreen.HOME,
    val yards: List<YardEntity> = emptyList(),
    val managers: List<UserEntity> = emptyList(),
    val supervisors: List<UserEntity> = emptyList(),
    val workers: List<UserEntity> = emptyList(),
    val allExpenses: List<ExpenseEntity> = emptyList(),
    val allReceivedAmounts: List<ReceivedAmountEntity> = emptyList(),
    val notifications: List<NotificationEntity> = emptyList(),
    val employeeChangeLogs: List<EmployeeChangeLogEntity> = emptyList(),
    val unreadNotificationsCount: Int = 0,
    val selectedHomeYardId: Long? = null,
    val selectedHomeCategory: ExpenseCategory = ExpenseCategory.FOOD,
    val homeAmountInput: String = "",
    val homeIronAmountInput: String = "",
    val homeScrapAmountInput: String = "",
    val homeNoteInput: String = "",
    val loginError: String? = null,
    val isBusy: Boolean = false,
    val expenseFilters: ExpenseFilterState = ExpenseFilterState(),
    val receivedFilters: ReceivedFilterState = ReceivedFilterState(),
    val unifiedYardFilters: UnifiedYardFilterState = UnifiedYardFilterState(),
    val notificationYardFilterId: Long? = null,
    val activeTableCategory: ExpenseCategory = ExpenseCategory.FOOD,
    val categoryTableFilters: CategoryTableFilterState = CategoryTableFilterState(),
    val cloudSyncState: CloudSyncState = CloudSyncState(),
    val isInternetSyncEnabled: Boolean = true,
    val isNetworkAvailable: Boolean = true,
    val isSyncingPending: Boolean = false,
    val pendingUploadCount: Int = 0,
    val syncActivityLogs: List<SyncActivityLogEntity> = emptyList(),
) {
    val isManager: Boolean get() = currentUser?.isManager == true
    val isCloudConnected: Boolean
        get() = cloudSyncState.status == CloudSyncStatus.CONNECTED_MANAGER ||
            cloudSyncState.status == CloudSyncStatus.CONNECTED_SCOPED

    val ironTotalIqd: Long
        get() = FormatUtils.parseNonNegativeIqd(homeIronAmountInput)

    val scrapTotalIqd: Long
        get() = FormatUtils.parseNonNegativeIqd(homeScrapAmountInput)

    val receiptsGrandTotalIqd: Long
        get() = (ironTotalIqd + scrapTotalIqd).coerceAtLeast(0L)

    val assignedYard: YardEntity?
        get() = currentUser?.assignedYardId?.let { id -> yards.firstOrNull { it.id == id } }

    val activeHomeYard: YardEntity?
        get() = if (isManager) {
            yards.firstOrNull { it.id == selectedHomeYardId } ?: yards.firstOrNull()
        } else {
            assignedYard
        }

    val visibleExpensesForRole: List<ExpenseEntity>
        get() {
            val user = currentUser ?: return emptyList()
            if (!user.isActive) return emptyList()
            return if (isManager) {
                allExpenses
            } else {
                val yardId = user.assignedYardId ?: return emptyList()
                // Yard account strictly sees ONLY its own yard AND its own expenses
                allExpenses.filter { it.yardId == yardId && it.userId == user.id }
            }
        }

    val todayTotalsByYard: Map<Long, Long>
        get() {
            val todayStart = FormatUtils.todayStartMillis()
            return visibleExpensesForRole
                .filter { it.createdAt >= todayStart }
                .groupBy { it.yardId }
                .mapValues { entry -> entry.value.sumOf { it.amountIqd } }
        }

    val todayGrandTotal: Long
        get() = todayTotalsByYard.values.sum()

    val totalsByCategory: Map<ExpenseCategory, Long>
        get() = ExpenseCategory.entries.associateWith { cat ->
            visibleExpensesForRole
                .filter { it.category == cat.name }
                .sumOf { it.amountIqd }
        }

    val todayTotalsByCategory: Map<ExpenseCategory, Long>
        get() {
            val todayStart = FormatUtils.todayStartMillis()
            val todayExpenses = visibleExpensesForRole.filter { it.createdAt >= todayStart }
            return ExpenseCategory.entries.associateWith { cat ->
                todayExpenses
                    .filter { it.category == cat.name }
                    .sumOf { it.amountIqd }
            }
        }

    val monthlyGrandTotal: Long
        get() {
            val monthStart = FormatUtils.monthStartMillis()
            return visibleExpensesForRole
                .filter { it.createdAt >= monthStart }
                .sumOf { it.amountIqd }
        }

    val visibleReceivedForRole: List<ReceivedAmountEntity>
        get() {
            val user = currentUser ?: return emptyList()
            if (!user.isActive) return emptyList()
            return if (isManager) {
                allReceivedAmounts
            } else {
                val yardId = user.assignedYardId ?: return emptyList()
                // Yard account strictly sees ONLY its own yard's received amounts
                allReceivedAmounts.filter { it.yardId == yardId }
            }
        }

    val totalReceivedAll: Long
        get() = visibleReceivedForRole.sumOf { it.amountIqd }

    val totalReceivedFromExchange: Long
        get() = visibleReceivedForRole
            .filter { it.source == ReceivedSource.EXCHANGE.name }
            .sumOf { it.amountIqd }

    val totalReceivedFromManager: Long
        get() = visibleReceivedForRole
            .filter { it.source == ReceivedSource.MANAGER.name }
            .sumOf { it.amountIqd }

    val totalReceivedFromOther: Long
        get() = visibleReceivedForRole
            .filter { it.source == ReceivedSource.OTHER.name }
            .sumOf { it.amountIqd }

    val totalExpensesAll: Long
        get() = visibleExpensesForRole.sumOf { it.amountIqd }

    val netBalanceIqd: Long
        get() = totalReceivedAll - totalExpensesAll

    val auditedExpensesCount: Int
        get() = visibleExpensesForRole.count { it.isAudited }

    val pendingExpensesCount: Int
        get() = visibleExpensesForRole.count { !it.isAudited }

    val filteredReceivedAmounts: List<ReceivedAmountEntity>
        get() {
            val todayStart = FormatUtils.todayStartMillis()
            val monthStart = FormatUtils.monthStartMillis()
            return visibleReceivedForRole.filter { item ->
                val matchesSource = receivedFilters.sourceFilter == null ||
                    item.source == receivedFilters.sourceFilter.name
                val matchesYard = if (isManager) {
                    receivedFilters.selectedYardId == null || item.yardId == receivedFilters.selectedYardId
                } else {
                    true
                }
                val matchesDate = when (receivedFilters.dateFilter) {
                    DateFilter.TODAY -> item.createdAt >= todayStart
                    DateFilter.MONTH -> item.createdAt >= monthStart
                    DateFilter.ALL -> true
                }
                val matchesAudit = when (receivedFilters.auditFilter) {
                    AuditFilter.ALL -> true
                    AuditFilter.AUDITED -> item.isAudited
                    AuditFilter.PENDING -> !item.isAudited
                }
                matchesSource && matchesYard && matchesDate && matchesAudit
            }
        }

    val filteredExpenses: List<ExpenseEntity>
        get() {
            val todayStart = FormatUtils.todayStartMillis()
            val monthStart = FormatUtils.monthStartMillis()
            val query = expenseFilters.searchQuery.trim().lowercase()

            return visibleExpensesForRole.filter { expense ->
                val matchesDate = when (expenseFilters.dateFilter) {
                    DateFilter.TODAY -> expense.createdAt >= todayStart
                    DateFilter.MONTH -> expense.createdAt >= monthStart
                    DateFilter.ALL -> true
                }
                val matchesYard = if (isManager) {
                    expenseFilters.selectedYardId == null || expense.yardId == expenseFilters.selectedYardId
                } else {
                    true
                }
                val matchesCategory = expenseFilters.selectedCategory == null ||
                    expense.category == expenseFilters.selectedCategory.name
                val matchesWorker = if (isManager) {
                    expenseFilters.selectedWorkerName == null ||
                        expense.userNameSnapshot == expenseFilters.selectedWorkerName
                } else {
                    true
                }
                val matchesAudit = when (expenseFilters.auditFilter) {
                    AuditFilter.ALL -> true
                    AuditFilter.AUDITED -> expense.isAudited
                    AuditFilter.PENDING -> !expense.isAudited
                }
                val matchesQuery = query.isEmpty() ||
                    expense.note.lowercase().contains(query) ||
                    expense.userNameSnapshot.lowercase().contains(query) ||
                    expense.yardNameSnapshot.lowercase().contains(query) ||
                    ExpenseCategory.fromKey(expense.category).arabicLabel.contains(query)

                matchesDate && matchesYard && matchesCategory && matchesWorker && matchesAudit && matchesQuery
            }
        }

    val filteredNotifications: List<NotificationEntity>
        get() = if (notificationYardFilterId == null) {
            notifications
        } else {
            notifications.filter { it.yardId == notificationYardFilterId }
        }

    val filteredCategoryTableExpenses: List<ExpenseEntity>
        get() {
            val todayStart = FormatUtils.todayStartMillis()
            val monthStart = FormatUtils.monthStartMillis()
            val exactDay = categoryTableFilters.exactDateMillis
            val (exactStart, exactEnd) = if (exactDay != null) {
                FormatUtils.dayBoundsMillis(exactDay)
            } else {
                0L to 0L
            }

            return visibleExpensesForRole.filter { expense ->
                val matchesCategory = expense.category == activeTableCategory.name
                val matchesYard = if (isManager) {
                    categoryTableFilters.selectedYardId == null ||
                        expense.yardId == categoryTableFilters.selectedYardId
                } else {
                    true
                }
                val matchesDate = if (exactDay != null) {
                    expense.createdAt in exactStart until exactEnd
                } else {
                    when (categoryTableFilters.dateFilter) {
                        DateFilter.TODAY -> expense.createdAt >= todayStart
                        DateFilter.MONTH -> expense.createdAt >= monthStart
                        DateFilter.ALL -> true
                    }
                }
                val matchesAudit = when (categoryTableFilters.auditFilter) {
                    AuditFilter.ALL -> true
                    AuditFilter.AUDITED -> expense.isAudited
                    AuditFilter.PENDING -> !expense.isAudited
                }
                matchesCategory && matchesYard && matchesDate && matchesAudit
            }
        }

    val unifiedYardSummaries: List<YardUnifiedSummary>
        get() {
            val todayStart = FormatUtils.todayStartMillis()
            val monthStart = FormatUtils.monthStartMillis()
            val exactDay = unifiedYardFilters.exactDateMillis
            val (exactStart, exactEnd) = if (exactDay != null) {
                FormatUtils.dayBoundsMillis(exactDay)
            } else {
                0L to 0L
            }

            fun matchesDate(createdAt: Long): Boolean = if (exactDay != null) {
                createdAt in exactStart until exactEnd
            } else {
                when (unifiedYardFilters.dateFilter) {
                    DateFilter.TODAY -> createdAt >= todayStart
                    DateFilter.MONTH -> createdAt >= monthStart
                    DateFilter.ALL -> true
                }
            }

            val filteredExps = visibleExpensesForRole.filter { expense ->
                val matchesYard = if (isManager) {
                    unifiedYardFilters.selectedYardId == null ||
                        expense.yardId == unifiedYardFilters.selectedYardId
                } else {
                    true
                }
                val matchesAudit = when (unifiedYardFilters.auditFilter) {
                    AuditFilter.ALL -> true
                    AuditFilter.AUDITED -> expense.isAudited
                    AuditFilter.PENDING -> !expense.isAudited
                }
                matchesYard && matchesDate(expense.createdAt) && matchesAudit
            }

            val filteredRecs = visibleReceivedForRole.filter { rec ->
                val matchesYard = if (isManager) {
                    unifiedYardFilters.selectedYardId == null ||
                        rec.yardId == unifiedYardFilters.selectedYardId
                } else {
                    true
                }
                matchesYard && matchesDate(rec.createdAt)
            }

            val activeYards = if (isManager) {
                if (unifiedYardFilters.selectedYardId != null) {
                    yards.filter { it.id == unifiedYardFilters.selectedYardId }
                } else {
                    yards
                }
            } else {
                listOfNotNull(assignedYard)
            }

            val activeIds = activeYards.map { it.id }.toSet()

            fun buildSummary(yardId: Long, yardName: String, isDeleted: Boolean): YardUnifiedSummary {
                val yardExps = filteredExps.filter { it.yardId == yardId }
                    .sortedByDescending { it.createdAt }
                val benzine = yardExps.filter { it.category == ExpenseCategory.BENZINE.name }.sumOf { it.amountIqd }
                val gasOil = yardExps.filter { it.category == ExpenseCategory.GAS_OIL.name }.sumOf { it.amountIqd }
                val food = yardExps.filter { it.category == ExpenseCategory.FOOD.name }.sumOf { it.amountIqd }
                val repair = yardExps.filter { it.category == ExpenseCategory.REPAIR.name }.sumOf { it.amountIqd }
                val receipts = yardExps.filter { it.category == ExpenseCategory.RECEIPTS.name }.sumOf { it.amountIqd }
                // Each independent category (including RECEIPTS) is counted once only
                val total = benzine + gasOil + food + repair + receipts
                val received = filteredRecs.filter { it.yardId == yardId }.sumOf { it.amountIqd }
                return YardUnifiedSummary(
                    yardId = yardId,
                    yardName = yardName,
                    isDeletedYard = isDeleted,
                    benzineTotal = benzine,
                    gasOilTotal = gasOil,
                    foodTotal = food,
                    repairTotal = repair,
                    receiptsTotal = receipts,
                    grandTotal = total,
                    receivedTotal = received,
                    netBalanceIqd = received - total,
                    auditedCount = yardExps.count { it.isAudited },
                    pendingCount = yardExps.count { !it.isAudited },
                    expenses = yardExps,
                )
            }

            val activeSummaries = activeYards.map { buildSummary(it.id, it.name, isDeleted = false) }
            // Preserve historical records (deleted yards for Manager, or past yards for a reassigned Worker)
            val orphanYardIds = (filteredExps.map { it.yardId to it.yardNameSnapshot } +
                filteredRecs.map { it.yardId to it.yardNameSnapshot })
                .filter { (id, _) -> id !in activeIds }
                .distinctBy { it.first }
            val extraSummaries = orphanYardIds.map { (id, name) ->
                val exists = yards.any { it.id == id }
                buildSummary(id, if (exists) name else "$name (ساحة محذوفة)", isDeleted = !exists)
            }
            return activeSummaries + extraSummaries
        }
}

sealed class UiEvent {
    data class ShowMessage(val message: String, val isError: Boolean = false) : UiEvent()
    data class PlayNotificationAlert(val notification: NotificationEntity) : UiEvent()
}

private data class LocalTransientState(
    val isReady: Boolean = false,
    val currentScreen: AppScreen = AppScreen.HOME,
    val selectedHomeYardId: Long? = null,
    val selectedHomeCategory: ExpenseCategory = ExpenseCategory.FOOD,
    val homeAmountInput: String = "",
    val homeIronAmountInput: String = "",
    val homeScrapAmountInput: String = "",
    val homeNoteInput: String = "",
    val loginError: String? = null,
    val isBusy: Boolean = false,
    val expenseFilters: ExpenseFilterState = ExpenseFilterState(),
    val receivedFilters: ReceivedFilterState = ReceivedFilterState(),
    val unifiedYardFilters: UnifiedYardFilterState = UnifiedYardFilterState(),
    val notificationYardFilterId: Long? = null,
    val activeTableCategory: ExpenseCategory = ExpenseCategory.FOOD,
    val categoryTableFilters: CategoryTableFilterState = CategoryTableFilterState(),
)

private data class DataBundle(
    val expenses: List<ExpenseEntity>,
    val receivedAmounts: List<ReceivedAmountEntity>,
    val notifications: List<NotificationEntity>,
    val unreadCount: Int,
    val cloudSyncState: CloudSyncState,
    val employeeChangeLogs: List<EmployeeChangeLogEntity>,
)

private data class SyncControlBundle(
    val isInternetSyncEnabled: Boolean,
    val isNetworkAvailable: Boolean,
    val isSyncingPending: Boolean,
    val pendingUploadCount: Int,
    val syncActivityLogs: List<SyncActivityLogEntity>,
)

class MainViewModel(
    private val repository: YardExpenseRepository,
) : ViewModel() {

    private val transientState = MutableStateFlow(LocalTransientState())

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val _darkTheme = MutableStateFlow(false)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    private val syncControlFlow = combine(
        repository.isInternetSyncEnabledFlow,
        repository.isNetworkAvailableFlow,
        repository.isSyncingPendingFlow,
        repository.pendingUploadCountFlow,
        repository.syncActivityLogsFlow,
    ) { enabled, online, syncing, pending, logs ->
        SyncControlBundle(enabled, online, syncing, pending, logs)
    }

    val uiState: StateFlow<YardExpensesUiState> = combine(
        combine(
            repository.sessionFlow,
            repository.usersFlow,
            repository.yardsFlow,
            repository.employeeChangeLogsFlow,
        ) { session, users, yards, employeeLogs ->
            Pair(Triple(session, users, yards), employeeLogs)
        },
        combine(
            repository.expensesFlow,
            repository.receivedAmountsFlow,
            repository.notificationsFlow,
            repository.unreadNotificationCountFlow,
            repository.cloudSyncStateFlow,
        ) { expenses, received, notifications, unreadCount, cloudSync ->
            DataBundle(expenses, received, notifications, unreadCount, cloudSync, emptyList())
        },
        syncControlFlow,
        transientState,
    ) { (coreTriple, employeeLogs), dataBundle, syncBundle, local ->
        val (session, users, yards) = coreTriple
        val rawUser = session?.let { s -> users.firstOrNull { it.id == s.loggedInUserId } }
        val currentUser = rawUser?.takeIf { it.isActive }
        val managers = users.filter { it.isGeneralManager || it.isExecutiveManager }
        val supervisors = users.filter { it.isSupervisor }
        val workers = users.filter { !it.isManager }

        val effectiveScreen = if (currentUser == null) {
            AppScreen.HOME
        } else if (!currentUser.isManager && (local.currentScreen == AppScreen.NOTIFICATIONS || local.currentScreen == AppScreen.MANAGE)) {
            AppScreen.HOME
        } else {
            local.currentScreen
        }

        val resolvedHomeYardId = when {
            currentUser == null -> null
            !currentUser.isManager -> currentUser.assignedYardId
            local.selectedHomeYardId != null && yards.any { it.id == local.selectedHomeYardId } -> local.selectedHomeYardId
            else -> yards.firstOrNull()?.id
        }

        YardExpensesUiState(
            isReady = local.isReady,
            currentUser = currentUser,
            currentScreen = effectiveScreen,
            yards = yards,
            managers = managers,
            supervisors = supervisors,
            workers = workers,
            allExpenses = dataBundle.expenses,
            allReceivedAmounts = dataBundle.receivedAmounts,
            notifications = dataBundle.notifications,
            employeeChangeLogs = employeeLogs,
            unreadNotificationsCount = dataBundle.unreadCount,
            selectedHomeYardId = resolvedHomeYardId,
            selectedHomeCategory = local.selectedHomeCategory,
            homeAmountInput = local.homeAmountInput,
            homeIronAmountInput = local.homeIronAmountInput,
            homeScrapAmountInput = local.homeScrapAmountInput,
            homeNoteInput = local.homeNoteInput,
            loginError = local.loginError,
            isBusy = local.isBusy,
            expenseFilters = local.expenseFilters,
            receivedFilters = local.receivedFilters.copy(
                selectedYardId = local.receivedFilters.selectedYardId?.takeIf { id ->
                    yards.any { it.id == id }
                },
            ),
            unifiedYardFilters = local.unifiedYardFilters.copy(
                selectedYardId = local.unifiedYardFilters.selectedYardId?.takeIf { id ->
                    yards.any { it.id == id }
                },
            ),
            notificationYardFilterId = local.notificationYardFilterId?.takeIf { id ->
                yards.any { it.id == id }
            },
            activeTableCategory = local.activeTableCategory,
            categoryTableFilters = local.categoryTableFilters.copy(
                selectedYardId = local.categoryTableFilters.selectedYardId?.takeIf { id ->
                    yards.any { it.id == id }
                },
            ),
            cloudSyncState = dataBundle.cloudSyncState,
            isInternetSyncEnabled = syncBundle.isInternetSyncEnabled,
            isNetworkAvailable = syncBundle.isNetworkAvailable,
            isSyncingPending = syncBundle.isSyncingPending,
            pendingUploadCount = syncBundle.pendingUploadCount,
            syncActivityLogs = if (currentUser?.isManager == true) syncBundle.syncActivityLogs else emptyList(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = YardExpensesUiState(),
    )

    init {
        viewModelScope.launch {
            when (val result = repository.initializeLocalSession()) {
                is RepoResult.Success -> {
                    transientState.value = transientState.value.copy(
                        isReady = true,
                        selectedHomeYardId = result.value?.assignedYardId,
                    )
                }

                is RepoResult.Error -> {
                    repository.ensureSeeded()
                    transientState.value = transientState.value.copy(
                        isReady = true,
                    )
                }
            }
        }
    }

    override fun onCleared() {
        repository.stopListening()
        super.onCleared()
    }

    fun toggleTheme() {
        _darkTheme.value = !_darkTheme.value
    }

    fun showMessage(message: String, isError: Boolean = false) {
        _events.tryEmit(UiEvent.ShowMessage(message, isError = isError))
    }

    fun notifyNewExpenseAlert(notification: NotificationEntity) {
        _events.tryEmit(UiEvent.PlayNotificationAlert(notification))
    }

    fun onCloudAuthChanged(successMessage: String? = null) {
        viewModelScope.launch {
            repository.refreshCloudSession()
            if (uiState.value.isInternetSyncEnabled && uiState.value.isNetworkAvailable) {
                repository.syncPendingRecords()
            }
            if (!successMessage.isNullOrBlank()) {
                _events.tryEmit(UiEvent.ShowMessage(successMessage))
            }
        }
    }

    fun shareCloudWithEmail(email: String) {
        val actor = uiState.value.currentUser
        if (actor == null || !actor.isManager) {
            _events.tryEmit(UiEvent.ShowMessage("صلاحية مشاركة السحابة للمدراء والمشرفين فقط", isError = true))
            return
        }
        val cleanEmail = email.trim()
        if (!cleanEmail.contains("@")) {
            _events.tryEmit(UiEvent.ShowMessage("يرجى إدخال بريد إلكتروني صحيح", isError = true))
            return
        }
        viewModelScope.launch {
            _events.tryEmit(UiEvent.ShowMessage("تم إرسال دعوة مشاركة ملف البيانات السحابي إلى ($cleanEmail) بصلاحية محرر بنجاح"))
        }
    }

    fun setNetworkAvailable(isOnline: Boolean) {
        repository.setNetworkAvailable(isOnline)
    }

    fun toggleInternetSync(enabled: Boolean) {
        val actor = uiState.value.currentUser ?: return
        if (!actor.isManager) {
            _events.tryEmit(
                UiEvent.ShowMessage(
                    YardExpenseRepository.SYNC_CONTROL_FORBIDDEN_MESSAGE,
                    isError = true,
                ),
            )
            return
        }
        viewModelScope.launch {
            when (val result = repository.setInternetSyncEnabled(actor, enabled)) {
                is RepoResult.Success -> {
                    val msg = if (enabled) {
                        "تم تشغيل المزامنة بالإنترنت — ستُرفع السجلات المعلقة تلقائياً عند توفر الشبكة"
                    } else {
                        "تم إيقاف المزامنة — يعمل التطبيق محلياً فقط دون حذف أي بيانات"
                    }
                    _events.tryEmit(UiEvent.ShowMessage(msg))
                }
                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun syncPendingNow() {
        val state = uiState.value
        if (!state.isInternetSyncEnabled) {
            _events.tryEmit(UiEvent.ShowMessage("المزامنة متوقفة حالياً — شغّلها أولاً", isError = true))
            return
        }
        if (!state.isNetworkAvailable) {
            _events.tryEmit(UiEvent.ShowMessage("لا يوجد اتصال بالإنترنت حالياً", isError = true))
            return
        }
        viewModelScope.launch {
            val uploaded = repository.syncPendingRecords()
            if (uploaded > 0) {
                _events.tryEmit(UiEvent.ShowMessage("تم رفع $uploaded سجل بنجاح دون تكرار"))
            } else {
                _events.tryEmit(UiEvent.ShowMessage("لا توجد سجلات معلقة للرفع حالياً"))
            }
        }
    }


    fun navigateTo(screen: AppScreen) {
        val user = uiState.value.currentUser ?: return
        if (!user.isManager && (screen == AppScreen.NOTIFICATIONS || screen == AppScreen.MANAGE)) {
            return
        }
        transientState.value = if (screen == AppScreen.LOG && user.isManager) {
            transientState.value.copy(
                currentScreen = screen,
                expenseFilters = transientState.value.expenseFilters.copy(selectedYardId = null),
            )
        } else {
            transientState.value.copy(currentScreen = screen)
        }
    }

    fun navigateBack() {
        transientState.value = transientState.value.copy(currentScreen = AppScreen.HOME)
    }

    fun openCategoryTable(category: ExpenseCategory) {
        if (uiState.value.currentUser == null) return
        transientState.value = transientState.value.copy(
            activeTableCategory = category,
            selectedHomeCategory = category,
            categoryTableFilters = CategoryTableFilterState(),
            currentScreen = AppScreen.CATEGORY_TABLE,
        )
    }

    fun updateCategoryTableYardFilter(yardId: Long?) {
        if (!uiState.value.isManager) return
        val current = transientState.value.categoryTableFilters
        transientState.value = transientState.value.copy(
            categoryTableFilters = current.copy(selectedYardId = yardId),
        )
    }

    fun updateCategoryTableDateFilter(dateFilter: DateFilter) {
        val current = transientState.value.categoryTableFilters
        transientState.value = transientState.value.copy(
            categoryTableFilters = current.copy(
                dateFilter = dateFilter,
                exactDateMillis = null,
            ),
        )
    }

    fun updateCategoryTableExactDate(dayMillis: Long?) {
        val current = transientState.value.categoryTableFilters
        transientState.value = transientState.value.copy(
            categoryTableFilters = current.copy(
                exactDateMillis = dayMillis,
                dateFilter = if (dayMillis == null) current.dateFilter else DateFilter.ALL,
            ),
        )
    }

    fun updateCategoryTableAuditFilter(auditFilter: AuditFilter) {
        val current = transientState.value.categoryTableFilters
        transientState.value = transientState.value.copy(
            categoryTableFilters = current.copy(auditFilter = auditFilter),
        )
    }

    fun loginWithCredentials(username: String, password: String) {
        viewModelScope.launch {
            transientState.value = transientState.value.copy(isBusy = true, loginError = null)
            when (val result = repository.loginWithCredentials(username, password)) {
                is RepoResult.Success -> {
                    transientState.value = LocalTransientState(
                        isReady = true,
                        isBusy = false,
                        selectedHomeYardId = result.value.assignedYardId,
                    )
                }

                is RepoResult.Error -> {
                    transientState.value = transientState.value.copy(
                        isBusy = false,
                        loginError = result.message,
                    )
                }
            }
        }
    }

    fun clearLoginError() {
        if (transientState.value.loginError != null) {
            transientState.value = transientState.value.copy(loginError = null)
        }
    }

    suspend fun prepareLogout() {
        repository.clearLocalSession()
        transientState.value = LocalTransientState(isReady = true)
    }

    fun logout() {
        viewModelScope.launch {
            prepareLogout()
        }
    }

    fun selectHomeYard(yardId: Long) {
        if (!uiState.value.isManager) return
        transientState.value = transientState.value.copy(selectedHomeYardId = yardId)
    }

    fun selectHomeCategory(category: ExpenseCategory) {
        transientState.value = transientState.value.copy(selectedHomeCategory = category)
    }

    fun updateHomeAmount(value: String) {
        // Keep digits (Latin or Arabic) and optional commas only
        val filtered = value.filter { it.isDigit() || it == ',' || it == '،' }
        transientState.value = transientState.value.copy(homeAmountInput = filtered)
    }

    fun updateHomeIronAmount(value: String) {
        val normalized = FormatUtils.convertArabicDigitsToLatin(value)
            .filter { it in '0'..'9' }
            .take(12)
        // Keep RECEIPTS inputs strictly independent from standard category amount input
        transientState.value = transientState.value.copy(
            homeIronAmountInput = normalized,
        )
    }

    fun updateHomeScrapAmount(value: String) {
        val normalized = FormatUtils.convertArabicDigitsToLatin(value)
            .filter { it in '0'..'9' }
            .take(12)
        // Keep RECEIPTS inputs strictly independent from standard category amount input
        transientState.value = transientState.value.copy(
            homeScrapAmountInput = normalized,
        )
    }

    fun updateHomeNote(value: String) {
        transientState.value = transientState.value.copy(homeNoteInput = value)
    }

    fun saveExpense() {
        val state = uiState.value
        val actor = state.currentUser ?: return
        val yard = state.activeHomeYard
        if (yard == null) {
            _events.tryEmit(UiEvent.ShowMessage("لا توجد ساحة مخصصة لتسجيل المصروف", isError = true))
            return
        }
        val isReceiptsCategory = state.selectedHomeCategory == ExpenseCategory.RECEIPTS
        val ironTotal = state.ironTotalIqd
        val scrapTotal = state.scrapTotalIqd
        val receiptsTotal = state.receiptsGrandTotalIqd
        val amount = if (isReceiptsCategory) {
            if (receiptsTotal > 0L) receiptsTotal else FormatUtils.parsePositiveIqd(state.homeAmountInput)
        } else {
            // Never mix iron/scrap receipts amounts into FOOD, REPAIR, BENZINE, or GAS_OIL
            FormatUtils.parsePositiveIqd(state.homeAmountInput)
        }
        if (amount == null || amount < 1L) {
            _events.tryEmit(UiEvent.ShowMessage("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)", isError = true))
            return
        }
        val combinedNote = if (isReceiptsCategory) {
            val breakdownParts = buildList {
                if (ironTotal > 0L) add("الحديد: ${FormatUtils.formatIqd(ironTotal)}")
                if (scrapTotal > 0L) add("العتيك: ${FormatUtils.formatIqd(scrapTotal)}")
            }
            buildString {
                if (breakdownParts.isNotEmpty()) {
                    append(breakdownParts.joinToString(" • "))
                }
                val userNote = state.homeNoteInput.trim()
                if (userNote.isNotEmpty()) {
                    if (isNotEmpty()) append(" • ")
                    append(userNote)
                }
            }
        } else {
            state.homeNoteInput.trim()
        }
        viewModelScope.launch {
            transientState.value = transientState.value.copy(isBusy = true)
            when (
                val result = repository.recordExpense(
                    actor = actor,
                    selectedYardId = yard.id,
                    category = state.selectedHomeCategory,
                    amountIqd = amount,
                    noteRaw = combinedNote,
                )
            ) {
                is RepoResult.Success -> {
                    val cur = transientState.value
                    transientState.value = if (isReceiptsCategory) {
                        cur.copy(
                            isBusy = false,
                            homeIronAmountInput = "",
                            homeScrapAmountInput = "",
                            homeNoteInput = "",
                        )
                    } else {
                        cur.copy(
                            isBusy = false,
                            homeAmountInput = "",
                            homeNoteInput = "",
                        )
                    }
                    _events.tryEmit(
                        UiEvent.ShowMessage(
                            "تم حفظ مصروف ${state.selectedHomeCategory.arabicLabel} (${FormatUtils.formatIqd(amount)}) في ${yard.name}",
                        ),
                    )
                }

                is RepoResult.Error -> {
                    transientState.value = transientState.value.copy(isBusy = false)
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun updateExpense(
        expenseId: Long,
        newCategory: ExpenseCategory,
        newAmountText: String,
        newNote: String,
        newYardId: Long? = null,
    ) {
        val actor = uiState.value.currentUser ?: return
        val amount = FormatUtils.parsePositiveIqd(newAmountText)
        if (amount == null) {
            _events.tryEmit(UiEvent.ShowMessage("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)", isError = true))
            return
        }
        val wasAudited = uiState.value.allExpenses.firstOrNull { it.id == expenseId }?.isAudited == true
        viewModelScope.launch {
            when (
                val result = repository.updateExpense(
                    actor = actor,
                    expenseId = expenseId,
                    newCategory = newCategory,
                    newAmountIqd = amount,
                    newNoteRaw = newNote,
                    newYardId = newYardId,
                )
            ) {
                is RepoResult.Success -> {
                    _events.tryEmit(
                        UiEvent.ShowMessage(
                            if (wasAudited) {
                                "تم تعديل المصروف وإلغاء علامة مدقق لإعادة التدقيق"
                            } else {
                                "تم تعديل المصروف بنجاح"
                            },
                        ),
                    )
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun reassignExpenseYard(expenseId: Long, targetYardId: Long) {
        val actor = uiState.value.currentUser ?: return
        if (!actor.isManager) {
            _events.tryEmit(UiEvent.ShowMessage("نقل المصاريف متاح للمدير فقط", isError = true))
            return
        }
        viewModelScope.launch {
            when (val result = repository.reassignExpenseYard(actor, expenseId, targetYardId)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم نقل المصروف إلى الساحة المحددة"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun deleteExpense(expense: ExpenseEntity) {
        val actor = uiState.value.currentUser ?: return
        if (!actor.isManager && expense.yardId != actor.assignedYardId) {
            _events.tryEmit(UiEvent.ShowMessage("لا يمكنك حذف مصروف يخص ساحة أخرى", isError = true))
            return
        }
        viewModelScope.launch {
            when (val result = repository.deleteExpense(actor, expense)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم حذف المصروف"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun toggleExpenseAudit(expense: ExpenseEntity) {
        val actor = uiState.value.currentUser ?: return
        if (!actor.isManager) {
            _events.tryEmit(UiEvent.ShowMessage("التدقيق متاح للمدير فقط", isError = true))
            return
        }
        val newState = !expense.isAudited
        viewModelScope.launch {
            when (val result = repository.setExpenseAudit(actor, expense.id, newState)) {
                is RepoResult.Success -> {
                    _events.tryEmit(
                        UiEvent.ShowMessage(
                            if (newState) "تم تدقيق المصروف ✓" else "تم إلغاء علامة التدقيق",
                        ),
                    )
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    // Received Amounts (Incoming funds from Exchange / Manager / Other)
    fun recordReceivedAmount(
        selectedYardId: Long,
        source: ReceivedSource,
        amountText: String,
        note: String,
        customSourceTitle: String = "",
    ) {
        val actor = uiState.value.currentUser ?: return
        val cleanCustomTitle = if (source == ReceivedSource.OTHER) customSourceTitle.trim() else ""
        if (source == ReceivedSource.OTHER && cleanCustomTitle.isBlank()) {
            _events.tryEmit(UiEvent.ShowMessage("اكتب عنوان الاستلام", isError = true))
            return
        }
        val amount = FormatUtils.parsePositiveIqd(amountText)
        if (amount == null) {
            _events.tryEmit(UiEvent.ShowMessage("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)", isError = true))
            return
        }
        viewModelScope.launch {
            when (
                val result = repository.recordReceivedAmount(
                    actor = actor,
                    selectedYardId = selectedYardId,
                    source = source,
                    amountIqd = amount,
                    noteRaw = note,
                    customSourceTitleRaw = cleanCustomTitle,
                )
            ) {
                is RepoResult.Success -> {
                    val label = if (source == ReceivedSource.OTHER) cleanCustomTitle else source.arabicLabel
                    _events.tryEmit(
                        UiEvent.ShowMessage(
                            "تم تسجيل مبلغ مستلم ${FormatUtils.formatIqd(amount)} ($label)",
                        ),
                    )
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun updateReceivedAmount(
        receivedId: Long,
        source: ReceivedSource,
        customSourceTitle: String,
        amountText: String,
        note: String,
        newYardId: Long? = null,
    ) {
        val actor = uiState.value.currentUser ?: return
        val cleanCustomTitle = if (source == ReceivedSource.OTHER) customSourceTitle.trim() else ""
        if (source == ReceivedSource.OTHER && cleanCustomTitle.isBlank()) {
            _events.tryEmit(UiEvent.ShowMessage("اكتب عنوان الاستلام", isError = true))
            return
        }
        val amount = FormatUtils.parsePositiveIqd(amountText)
        if (amount == null) {
            _events.tryEmit(UiEvent.ShowMessage("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)", isError = true))
            return
        }
        viewModelScope.launch {
            when (
                val result = repository.updateReceivedAmount(
                    actor = actor,
                    receivedId = receivedId,
                    newSource = source,
                    newCustomSourceTitleRaw = cleanCustomTitle,
                    newAmountIqd = amount,
                    newNoteRaw = note,
                    newYardId = newYardId,
                )
            ) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم تعديل المبلغ المستلم بنجاح"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun toggleReceivedAudit(entity: ReceivedAmountEntity) {
        val actor = uiState.value.currentUser ?: return
        if (!actor.isManager) {
            _events.tryEmit(UiEvent.ShowMessage("التدقيق متاح للمدير فقط", isError = true))
            return
        }
        val newState = !entity.isAudited
        viewModelScope.launch {
            when (val result = repository.setReceivedAmountAudit(actor, entity.id, newState)) {
                is RepoResult.Success -> {
                    _events.tryEmit(
                        UiEvent.ShowMessage(
                            if (newState) "تم تدقيق المبلغ المستلم ✓" else "تم إلغاء علامة التدقيق",
                        ),
                    )
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun deleteReceivedAmount(entity: ReceivedAmountEntity) {
        val actor = uiState.value.currentUser ?: return
        if (!actor.isManager && (entity.yardId != actor.assignedYardId || entity.userId != actor.id)) {
            _events.tryEmit(UiEvent.ShowMessage("لا يمكنك حذف سجل يخص ساحة أخرى", isError = true))
            return
        }
        viewModelScope.launch {
            when (val result = repository.deleteReceivedAmount(actor, entity)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم حذف المبلغ المستلم"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    // Expense Log Filters
    fun updateSearchQuery(query: String) {
        val current = transientState.value.expenseFilters
        transientState.value = transientState.value.copy(
            expenseFilters = current.copy(searchQuery = query),
        )
    }

    fun updateYardFilter(yardId: Long?) {
        val current = transientState.value.expenseFilters
        transientState.value = transientState.value.copy(
            expenseFilters = current.copy(selectedYardId = yardId),
        )
    }

    fun updateCategoryFilter(category: ExpenseCategory?) {
        val current = transientState.value.expenseFilters
        transientState.value = transientState.value.copy(
            expenseFilters = current.copy(selectedCategory = category),
        )
    }

    fun updateWorkerFilter(workerName: String?) {
        val current = transientState.value.expenseFilters
        transientState.value = transientState.value.copy(
            expenseFilters = current.copy(selectedWorkerName = workerName),
        )
    }

    fun updateDateFilter(dateFilter: DateFilter) {
        val current = transientState.value.expenseFilters
        transientState.value = transientState.value.copy(
            expenseFilters = current.copy(dateFilter = dateFilter),
        )
    }

    fun updateAuditFilter(auditFilter: AuditFilter) {
        val current = transientState.value.expenseFilters
        transientState.value = transientState.value.copy(
            expenseFilters = current.copy(auditFilter = auditFilter),
        )
    }

    // Received Amounts Filters
    fun updateReceivedSourceFilter(source: ReceivedSource?) {
        val current = transientState.value.receivedFilters
        transientState.value = transientState.value.copy(
            receivedFilters = current.copy(sourceFilter = source),
        )
    }

    fun updateReceivedYardFilter(yardId: Long?) {
        if (!uiState.value.isManager) return
        val current = transientState.value.receivedFilters
        transientState.value = transientState.value.copy(
            receivedFilters = current.copy(selectedYardId = yardId),
        )
    }

    fun updateReceivedDateFilter(dateFilter: DateFilter) {
        val current = transientState.value.receivedFilters
        transientState.value = transientState.value.copy(
            receivedFilters = current.copy(dateFilter = dateFilter),
        )
    }

    fun updateReceivedAuditFilter(auditFilter: AuditFilter) {
        val current = transientState.value.receivedFilters
        transientState.value = transientState.value.copy(
            receivedFilters = current.copy(auditFilter = auditFilter),
        )
    }

    // Unified Per-Yard Summary Filters
    fun updateUnifiedYardFilter(yardId: Long?) {
        if (!uiState.value.isManager) return
        val current = transientState.value.unifiedYardFilters
        transientState.value = transientState.value.copy(
            unifiedYardFilters = current.copy(selectedYardId = yardId),
        )
    }

    fun updateUnifiedDateFilter(dateFilter: DateFilter) {
        val current = transientState.value.unifiedYardFilters
        transientState.value = transientState.value.copy(
            unifiedYardFilters = current.copy(
                dateFilter = dateFilter,
                exactDateMillis = null,
            ),
        )
    }

    fun updateUnifiedExactDate(dayMillis: Long?) {
        val current = transientState.value.unifiedYardFilters
        transientState.value = transientState.value.copy(
            unifiedYardFilters = current.copy(
                exactDateMillis = dayMillis,
                dateFilter = if (dayMillis == null) current.dateFilter else DateFilter.ALL,
            ),
        )
    }

    fun updateUnifiedAuditFilter(auditFilter: AuditFilter) {
        val current = transientState.value.unifiedYardFilters
        transientState.value = transientState.value.copy(
            unifiedYardFilters = current.copy(auditFilter = auditFilter),
        )
    }

    // Notifications
    fun updateNotificationYardFilter(yardId: Long?) {
        transientState.value = transientState.value.copy(notificationYardFilterId = yardId)
    }

    fun markNotificationRead(id: Long) {
        viewModelScope.launch {
            repository.markNotificationRead(id)
        }
    }

    fun markAllNotificationsRead() {
        viewModelScope.launch {
            repository.markAllNotificationsRead()
            _events.tryEmit(UiEvent.ShowMessage("تم تحديد جميع الإشعارات كمقروءة"))
        }
    }

    // Yards & Workers Management (Manager only)
    fun addYard(name: String) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.addYard(actor, name)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تمت إضافة الساحة بنجاح"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun deleteYard(yard: YardEntity) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.deleteYard(actor, yard)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم حذف ${yard.name}"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun updateYardEmployeeName(yardId: Long, newEmployeeName: String) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.updateYardEmployeeName(actor, yardId, newEmployeeName)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم تحديث اسم موظف الساحة وحفظ السجل بنجاح"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun createYardAccount(
        yardName: String,
        username: String,
        password: String,
        existingYardId: Long? = null,
    ) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.createYardAccount(actor, yardName, username, password, existingYardId)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم إنشاء حساب الساحة بنجاح"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun addWorker(fullName: String, phone: String, password: String, yardId: Long) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.addWorker(actor, fullName, phone, password, yardId)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تمت إضافة حساب الساحة بنجاح"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun updateWorker(
        worker: UserEntity,
        fullName: String,
        phone: String,
        newPassword: String,
        yardId: Long,
        newRole: UserRole = UserRole.WORKER,
    ) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.updateWorker(actor, worker, fullName, phone, newPassword, yardId, newRole)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم تحديث الحساب بنجاح"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun setUserActive(targetUser: UserEntity, isActive: Boolean) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.setUserActive(actor, targetUser, isActive)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage(if (isActive) "تم إعادة تفعيل الحساب بنجاح" else "تم إيقاف الحساب بنجاح"))
                }
                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun toggleUserActive(targetUser: UserEntity) {
        setUserActive(targetUser, !targetUser.isActive)
    }

    fun toggleWorkerActive(user: UserEntity) {
        setUserActive(user, !user.isActive)
    }

    fun updateManagerPassword(targetManager: UserEntity, newPassword: String) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.updateManagerPassword(actor, targetManager, newPassword)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم تحديث رمز ${targetManager.fullName} (${targetManager.roleArabicLabel}) بنجاح"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun addSupervisor(fullName: String, username: String, password: String) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.addSupervisor(actor, fullName, username, password)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم إضافة حساب المشرف بنجاح"))
                }
                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun updateSupervisor(
        supervisor: UserEntity,
        fullName: String,
        username: String,
        password: String,
        newRole: UserRole = UserRole.SUPERVISOR,
        newYardId: Long? = null,
    ) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.updateSupervisor(actor, supervisor, fullName, username, password, newRole, newYardId)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم تحديث بيانات الحساب بنجاح"))
                }
                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun deleteUser(targetUser: UserEntity) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.deleteUser(actor, targetUser)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم حذف الحساب بنجاح"))
                }
                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun deleteWorker(worker: UserEntity) {
        deleteUser(worker)
    }
}
