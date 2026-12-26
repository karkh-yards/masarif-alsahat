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
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.firebase.FirebaseService
import com.example.data.local.AppDatabase
import com.example.data.repository.YardExpenseRepository
import com.example.ui.AppScreen
import com.example.ui.MainViewModel
import com.example.ui.UiEvent
import com.example.ui.screens.CategoryTableScreen
import com.example.ui.screens.ExpenseLogScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ManageScreen
import com.example.ui.screens.NotificationsScreen
import com.example.ui.screens.ReceivedAmountsScreen
import com.example.ui.screens.UnifiedYardExpensesScreen
import com.example.ui.screens.YardLoginScreen
import com.example.ui.theme.YardExpensesTheme
import kotlinx.coroutines.flow.collectLatest

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.example.data.firebase.CloudAuthResult
import com.example.data.firebase.GoogleCloudAuthHelper
import com.example.util.FormatUtils
import com.example.util.NotificationAlertPlayer
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { FirebaseService.ensureInitialized(this) }
        runCatching { enableEdgeToEdge() }
        setContent {
            var darkTheme by remember { mutableStateOf(false) }

            YardExpensesTheme(darkTheme = darkTheme) {
                YardExpensesApp(
                    darkTheme = darkTheme,
                    onToggleTheme = { darkTheme = !darkTheme },
                )
            }
        }
    }
}

@Composable
private fun YardExpensesApp(
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewModel: MainViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val repo = YardExpenseRepository(
                    database = AppDatabase.getInstance(app),
                    firestore = runCatching { FirebaseService.getFirestoreOrNull(app) }.getOrNull(),
                    auth = runCatching { FirebaseService.getAuthOrNull(app) }.getOrNull(),
                    requireCloudSync = true,
                    onNewNotificationAlert = { notification ->
                        NotificationAlertPlayer.playNewExpenseSound(app)
                    },
                )
                MainViewModel(repo)
            }
        },
    )

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var lastMessageIsError by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collectLatest { event ->
            when (event) {
                is UiEvent.ShowMessage -> {
                    lastMessageIsError = event.isError
                    snackbarHostState.showSnackbar(
                        message = event.message,
                        duration = SnackbarDuration.Short,
                    )
                }
                is UiEvent.PlayNotificationAlert -> {
                    NotificationAlertPlayer.playNewExpenseSound(context)
                    lastMessageIsError = false
                    snackbarHostState.showSnackbar(
                        message = "مصروف جديد: ${FormatUtils.formatIqd(event.notification.amountIqd)} من ${event.notification.yardName} (${event.notification.userName})",
                        duration = SnackbarDuration.Short,
                    )
                }
            }
        }
    }

    val connectCloudAccount: () -> Unit = {
        val auth = runCatching { FirebaseService.getAuthOrNull(context) }.getOrNull()
        if (auth == null) {
            viewModel.showMessage(
                FirebaseService.getLastInitError() ?: "تعذر تهيئة خدمة المصادقة السحابية Firebase",
                isError = true,
            )
        } else {
            scope.launch {
                when (val res = GoogleCloudAuthHelper.signInWithGoogle(context, auth)) {
                    is CloudAuthResult.Success -> {
                        val label = res.user.email ?: "حساب Google"
                        viewModel.onCloudAuthChanged("تم ربط المزامنة السحابية بنجاح ($label)")
                    }
                    is CloudAuthResult.Error -> {
                        if (!res.cancelled) {
                            viewModel.showMessage(res.message, isError = true)
                        }
                    }
                }
            }
        }
    }

    val handleLogout: () -> Unit = {
        viewModel.logout()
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
        } else if (uiState.currentUser == null) {
            YardLoginScreen(
                isBusy = uiState.isBusy,
                errorMessage = uiState.loginError,
                onLogin = viewModel::loginWithCredentials,
                onClearError = viewModel::clearLoginError,
            )
        } else {
            AnimatedContent(
                targetState = uiState.currentScreen.name,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "screen_transition",
            ) { key ->
                when (key) {
                    AppScreen.HOME.name -> HomeScreen(
                        uiState = uiState,
                        darkTheme = darkTheme,
                        onToggleTheme = onToggleTheme,
                        onOpenLog = { viewModel.navigateTo(AppScreen.LOG) },
                        onOpenReceived = { viewModel.navigateTo(AppScreen.RECEIVED) },
                        onOpenUnifiedYards = { viewModel.navigateTo(AppScreen.UNIFIED_YARDS) },
                        onOpenNotifications = { viewModel.navigateTo(AppScreen.NOTIFICATIONS) },
                        onOpenManage = { viewModel.navigateTo(AppScreen.MANAGE) },
                        onLogout = handleLogout,
                        onSelectYard = viewModel::selectHomeYard,
                        onSelectCategory = viewModel::selectHomeCategory,
                        onOpenCategoryTable = viewModel::openCategoryTable,
                        onAmountChange = viewModel::updateHomeAmount,
                        onIronAmountChange = viewModel::updateHomeIronAmount,
                        onScrapAmountChange = viewModel::updateHomeScrapAmount,
                        onNoteChange = viewModel::updateHomeNote,
                        onSaveExpense = viewModel::saveExpense,
                        onConnectCloud = connectCloudAccount,
                    )

                    AppScreen.CATEGORY_TABLE.name -> CategoryTableScreen(
                        uiState = uiState,
                        onBack = viewModel::navigateBack,
                        onYardFilterChange = viewModel::updateCategoryTableYardFilter,
                        onDateFilterChange = viewModel::updateCategoryTableDateFilter,
                        onExactDateChange = viewModel::updateCategoryTableExactDate,
                        onAuditFilterChange = viewModel::updateCategoryTableAuditFilter,
                        onToggleAudit = viewModel::toggleExpenseAudit,
                        onEditExpense = { id, cat, amount, note ->
                            viewModel.updateExpense(id, cat, amount, note)
                        },
                        onEditExpenseWithYard = { id, cat, amount, note, yardId ->
                            viewModel.updateExpense(id, cat, amount, note, yardId)
                        },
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
                        onEditExpense = { id, cat, amount, note ->
                            viewModel.updateExpense(id, cat, amount, note)
                        },
                        onEditExpenseWithYard = { id, cat, amount, note, yardId ->
                            viewModel.updateExpense(id, cat, amount, note, yardId)
                        },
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
                        onCreateYardAccount = viewModel::createYardAccount,
                        onAddWorker = viewModel::addWorker,
                        onUpdateWorker = viewModel::updateWorker,
                        onToggleWorkerActive = viewModel::toggleWorkerActive,
                        onDeleteWorker = viewModel::deleteWorker,
                        onUpdateManagerPassword = viewModel::updateManagerPassword,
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
