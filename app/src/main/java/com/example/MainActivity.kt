package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.AppScreen
import com.example.ui.MainViewModel
import com.example.ui.UiEvent
import com.example.ui.screens.CategoryTableScreen
import com.example.ui.screens.ExpenseLogScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.LoginScreen
import com.example.ui.screens.ManageScreen
import com.example.ui.screens.NotificationsScreen
import com.example.ui.screens.ReceivedAmountsScreen
import com.example.ui.screens.UnifiedYardExpensesScreen
import com.example.ui.theme.YardExpensesTheme
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: MainViewModel = viewModel()
            val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()

            YardExpensesTheme(darkTheme = darkTheme) {
                YardExpensesApp(
                    viewModel = viewModel,
                    darkTheme = darkTheme,
                )
            }
        }
    }
}

@Composable
private fun YardExpensesApp(
    viewModel: MainViewModel,
    darkTheme: Boolean,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var lastMessageIsError by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is UiEvent.ShowMessage -> {
                    lastMessageIsError = event.isError
                    snackbarHostState.showSnackbar(
                        message = event.message,
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (!uiState.isReady) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else {
            val routeKey = if (uiState.currentUser == null) {
                "LOGIN"
            } else {
                uiState.currentScreen.name
            }

            AnimatedContent(
                targetState = routeKey,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "screen_transition",
            ) { key ->
                when (key) {
                    "LOGIN" -> LoginScreen(
                        yards = uiState.yards,
                        workers = uiState.workers,
                        isBusy = uiState.isBusy,
                        errorMessage = uiState.loginError,
                        onClearError = viewModel::clearLoginError,
                        onLogin = viewModel::login,
                    )

                    AppScreen.HOME.name -> HomeScreen(
                        uiState = uiState,
                        darkTheme = darkTheme,
                        onToggleTheme = viewModel::toggleTheme,
                        onOpenLog = { viewModel.navigateTo(AppScreen.LOG) },
                        onOpenReceived = { viewModel.navigateTo(AppScreen.RECEIVED) },
                        onOpenUnifiedYards = { viewModel.navigateTo(AppScreen.UNIFIED_YARDS) },
                        onOpenNotifications = { viewModel.navigateTo(AppScreen.NOTIFICATIONS) },
                        onOpenManage = { viewModel.navigateTo(AppScreen.MANAGE) },
                        onLogout = viewModel::logout,
                        onSelectYard = viewModel::selectHomeYard,
                        onSelectCategory = viewModel::selectHomeCategory,
                        onOpenCategoryTable = viewModel::openCategoryTable,
                        onAmountChange = viewModel::updateHomeAmount,
                        onNoteChange = viewModel::updateHomeNote,
                        onSaveExpense = viewModel::saveExpense,
                    )

                    AppScreen.CATEGORY_TABLE.name -> CategoryTableScreen(
                        uiState = uiState,
                        onBack = viewModel::navigateBack,
                        onYardFilterChange = viewModel::updateCategoryTableYardFilter,
                        onDateFilterChange = viewModel::updateCategoryTableDateFilter,
                        onExactDateChange = viewModel::updateCategoryTableExactDate,
                        onAuditFilterChange = viewModel::updateCategoryTableAuditFilter,
                        onToggleAudit = viewModel::toggleExpenseAudit,
                        onEditExpense = viewModel::updateExpense,
                        onDeleteExpense = viewModel::deleteExpense,
                    )

                    AppScreen.LOG.name -> ExpenseLogScreen(
                        uiState = uiState,
                        onBack = viewModel::navigateBack,
                        onSearchChange = viewModel::updateSearchQuery,
                        onYardFilterChange = viewModel::updateYardFilter,
                        onCategoryFilterChange = viewModel::updateCategoryFilter,
                        onWorkerFilterChange = viewModel::updateWorkerFilter,
                        onDateFilterChange = viewModel::updateDateFilter,
                        onAuditFilterChange = viewModel::updateAuditFilter,
                        onToggleAudit = viewModel::toggleExpenseAudit,
                        onOpenReceived = { viewModel.navigateTo(AppScreen.RECEIVED) },
                        onOpenUnifiedYards = { viewModel.navigateTo(AppScreen.UNIFIED_YARDS) },
                        onEditExpense = viewModel::updateExpense,
                        onDeleteExpense = viewModel::deleteExpense,
                    )

                    AppScreen.RECEIVED.name -> ReceivedAmountsScreen(
                        uiState = uiState,
                        onBack = viewModel::navigateBack,
                        onRecordReceived = viewModel::recordReceivedAmount,
                        onToggleAudit = viewModel::toggleReceivedAudit,
                        onDeleteReceived = viewModel::deleteReceivedAmount,
                        onSourceFilterChange = viewModel::updateReceivedSourceFilter,
                        onYardFilterChange = viewModel::updateReceivedYardFilter,
                        onDateFilterChange = viewModel::updateReceivedDateFilter,
                        onAuditFilterChange = viewModel::updateReceivedAuditFilter,
                    )

                    AppScreen.UNIFIED_YARDS.name -> UnifiedYardExpensesScreen(
                        uiState = uiState,
                        onBack = viewModel::navigateBack,
                        onYardFilterChange = viewModel::updateUnifiedYardFilter,
                        onDateFilterChange = viewModel::updateUnifiedDateFilter,
                        onExactDateChange = viewModel::updateUnifiedExactDate,
                        onAuditFilterChange = viewModel::updateUnifiedAuditFilter,
                        onToggleAudit = viewModel::toggleExpenseAudit,
                    )

                    AppScreen.NOTIFICATIONS.name -> NotificationsScreen(
                        uiState = uiState,
                        onBack = viewModel::navigateBack,
                        onFilterYard = viewModel::updateNotificationYardFilter,
                        onMarkRead = viewModel::markNotificationRead,
                        onMarkAllRead = viewModel::markAllNotificationsRead,
                    )

                    AppScreen.MANAGE.name -> ManageScreen(
                        uiState = uiState,
                        onBack = viewModel::navigateBack,
                        onAddYard = viewModel::addYard,
                        onDeleteYard = viewModel::deleteYard,
                        onAddWorker = viewModel::addWorker,
                        onUpdateWorker = viewModel::updateWorker,
                        onDeleteWorker = viewModel::deleteWorker,
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = RoundedCornerShape(14.dp),
                containerColor = if (lastMessageIsError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
                contentColor = if (lastMessageIsError) {
                    MaterialTheme.colorScheme.onError
                } else {
                    MaterialTheme.colorScheme.onPrimary
                },
            )
        }
    }
}
