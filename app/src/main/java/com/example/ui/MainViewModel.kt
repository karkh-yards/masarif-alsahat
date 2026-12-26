package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AuditFilter
import com.example.data.local.DateFilter
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.NotificationEntity
import com.example.data.local.ReceivedAmountEntity
import com.example.data.local.ReceivedSource
import com.example.data.local.UserEntity
import com.example.data.local.YardEntity
import com.example.data.repository.RepoResult
import com.example.data.repository.YardExpenseRepository
import com.example.util.FormatUtils
import com.google.firebase.auth.FirebaseUser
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
    val workers: List<UserEntity> = emptyList(),
    val allExpenses: List<ExpenseEntity> = emptyList(),
    val allReceivedAmounts: List<ReceivedAmountEntity> = emptyList(),
    val notifications: List<NotificationEntity> = emptyList(),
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
) {
    val isManager: Boolean get() = currentUser?.isManager == true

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
            return if (isManager) {
                allExpenses
            } else {
                // Worker strictly sees ONLY their own recorded expenses
                allExpenses.filter {
                    it.userId == user.id ||
                        it.userNameSnapshot.trim().equals(user.fullName.trim(), ignoreCase = true)
                }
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
            return if (isManager) {
                allReceivedAmounts
            } else {
                // Worker strictly sees ONLY their own recorded received amounts
                allReceivedAmounts.filter {
                    it.userId == user.id ||
                        it.userNameSnapshot.trim().equals(user.fullName.trim(), ignoreCase = true)
                }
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
                val total = benzine + gasOil + food + repair
                val received = filteredRecs.filter { it.yardId == yardId }.sumOf { it.amountIqd }
                return YardUnifiedSummary(
                    yardId = yardId,
                    yardName = yardName,
                    isDeletedYard = isDeleted,
                    benzineTotal = benzine,
                    gasOilTotal = gasOil,
                    foodTotal = food,
                    repairTotal = repair,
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
)

class MainViewModel(
    private val repository: YardExpenseRepository,
    private val firebaseUser: FirebaseUser,
) : ViewModel() {

    private val transientState = MutableStateFlow(LocalTransientState())

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    private val _darkTheme = MutableStateFlow(false)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    val uiState: StateFlow<YardExpensesUiState> = combine(
        combine(
            repository.sessionFlow,
            repository.usersFlow,
            repository.yardsFlow,
        ) { session, users, yards -> Triple(session, users, yards) },
        combine(
            repository.expensesFlow,
            repository.receivedAmountsFlow,
            repository.notificationsFlow,
            repository.unreadNotificationCountFlow,
        ) { expenses, received, notifications, unreadCount ->
            DataBundle(expenses, received, notifications, unreadCount)
        },
        transientState,
    ) { (session, users, yards), dataBundle, local ->
        val currentUser = session?.let { s -> users.firstOrNull { it.id == s.loggedInUserId } }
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
            workers = workers,
            allExpenses = dataBundle.expenses,
            allReceivedAmounts = dataBundle.receivedAmounts,
            notifications = dataBundle.notifications,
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
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = YardExpensesUiState(),
    )

    init {
        viewModelScope.launch {
            when (val result = repository.syncGoogleUserSession(firebaseUser)) {
                is RepoResult.Success -> {
                    transientState.value = transientState.value.copy(
                        isReady = true,
                        selectedHomeYardId = result.value.assignedYardId,
                    )
                }

                is RepoResult.Error -> {
                    repository.ensureSeeded(firebaseUser)
                    transientState.value = transientState.value.copy(
                        isReady = true,
                        loginError = result.message,
                    )
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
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

    fun navigateTo(screen: AppScreen) {
        val user = uiState.value.currentUser ?: return
        if (!user.isManager && (screen == AppScreen.NOTIFICATIONS || screen == AppScreen.MANAGE)) {
            return
        }
        transientState.value = transientState.value.copy(currentScreen = screen)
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
        val current = transientState.value
        val combined = FormatUtils.parseNonNegativeIqd(normalized) +
            FormatUtils.parseNonNegativeIqd(current.homeScrapAmountInput)
        transientState.value = current.copy(
            homeIronAmountInput = normalized,
            homeAmountInput = if (combined > 0L) combined.toString() else "",
        )
    }

    fun updateHomeScrapAmount(value: String) {
        val normalized = FormatUtils.convertArabicDigitsToLatin(value)
            .filter { it in '0'..'9' }
            .take(12)
        val current = transientState.value
        val combined = FormatUtils.parseNonNegativeIqd(current.homeIronAmountInput) +
            FormatUtils.parseNonNegativeIqd(normalized)
        transientState.value = current.copy(
            homeScrapAmountInput = normalized,
            homeAmountInput = if (combined > 0L) combined.toString() else "",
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
        val ironTotal = state.ironTotalIqd
        val scrapTotal = state.scrapTotalIqd
        val receiptsTotal = state.receiptsGrandTotalIqd
        val amount = if (receiptsTotal > 0L) {
            receiptsTotal
        } else {
            FormatUtils.parsePositiveIqd(state.homeAmountInput)
        }
        if (amount == null || amount < 1L) {
            _events.tryEmit(UiEvent.ShowMessage("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)", isError = true))
            return
        }
        val breakdownParts = buildList {
            if (ironTotal > 0L) add("الحديد: ${FormatUtils.formatIqd(ironTotal)}")
            if (scrapTotal > 0L) add("العتيك: ${FormatUtils.formatIqd(scrapTotal)}")
        }
        val combinedNote = buildString {
            if (breakdownParts.isNotEmpty()) {
                append(breakdownParts.joinToString(" • "))
            }
            val userNote = state.homeNoteInput.trim()
            if (userNote.isNotEmpty()) {
                if (isNotEmpty()) append(" • ")
                append(userNote)
            }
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
                    transientState.value = transientState.value.copy(
                        isBusy = false,
                        homeAmountInput = "",
                        homeIronAmountInput = "",
                        homeScrapAmountInput = "",
                        homeNoteInput = "",
                    )
                    _events.tryEmit(
                        UiEvent.ShowMessage(
                            "تم حفظ مصروف ${FormatUtils.formatIqd(amount)} في ${yard.name}",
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
    ) {
        val actor = uiState.value.currentUser ?: return
        val amount = FormatUtils.parsePositiveIqd(newAmountText)
        if (amount == null) {
            _events.tryEmit(UiEvent.ShowMessage("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)", isError = true))
            return
        }
        viewModelScope.launch {
            when (val result = repository.updateExpense(actor, expenseId, newCategory, amount, newNote)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم تعديل المصروف بنجاح"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun deleteExpense(expense: ExpenseEntity) {
        val actor = uiState.value.currentUser ?: return
        if (!actor.isManager) {
            _events.tryEmit(UiEvent.ShowMessage("الحذف مسموح للمدير خضير فقط", isError = true))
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

    // Received Amounts (Incoming funds from Exchange / Manager)
    fun recordReceivedAmount(
        selectedYardId: Long,
        source: ReceivedSource,
        amountText: String,
        note: String,
    ) {
        val actor = uiState.value.currentUser ?: return
        val amount = FormatUtils.parsePositiveIqd(amountText)
        if (amount == null) {
            _events.tryEmit(UiEvent.ShowMessage("يرجى إدخال مبلغ صحيح (1 د.ع فأكثر)", isError = true))
            return
        }
        viewModelScope.launch {
            when (val result = repository.recordReceivedAmount(actor, selectedYardId, source, amount, note)) {
                is RepoResult.Success -> {
                    _events.tryEmit(
                        UiEvent.ShowMessage(
                            "تم تسجيل مبلغ مستلم ${FormatUtils.formatIqd(amount)} (${source.arabicLabel})",
                        ),
                    )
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
        if (!actor.isManager) {
            _events.tryEmit(UiEvent.ShowMessage("الحذف مسموح للمدير خضير فقط", isError = true))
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

    fun addWorker(fullName: String, phone: String, password: String, yardId: Long) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.addWorker(actor, fullName, phone, password, yardId)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تمت إضافة العامل بنجاح"))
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
    ) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.updateWorker(actor, worker, fullName, phone, newPassword, yardId)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم تحديث بيانات العامل"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }

    fun deleteWorker(worker: UserEntity) {
        val actor = uiState.value.currentUser ?: return
        viewModelScope.launch {
            when (val result = repository.deleteWorker(actor, worker)) {
                is RepoResult.Success -> {
                    _events.tryEmit(UiEvent.ShowMessage("تم حذف حساب ${worker.fullName}"))
                }

                is RepoResult.Error -> {
                    _events.tryEmit(UiEvent.ShowMessage(result.message, isError = true))
                }
            }
        }
    }
}
