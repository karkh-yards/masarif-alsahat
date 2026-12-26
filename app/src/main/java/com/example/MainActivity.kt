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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.firebase.FirebaseService
import com.example.data.firebase.authStateFlow
import com.example.data.firebase.signOutGoogle
import com.example.data.local.AppDatabase
import com.example.data.repository.YardExpenseRepository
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
import com.example.ui.screens.YardLoginScreen
import com.example.ui.theme.YardExpensesTheme
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startupError = runCatching {
            val app = FirebaseService.ensureInitialized(this)
            if (app == null) FirebaseService.getLastInitError() else null
        }.getOrElse { t ->
            "تعذر تهيئة Firebase: ${t.localizedMessage ?: t.javaClass.simpleName}"
        }
        runCatching { enableEdgeToEdge() }
        setContent {
            var darkTheme by remember { mutableStateOf(false) }

            YardExpensesTheme(darkTheme = darkTheme) {
                AuthGatedRoot(
                    startupError = startupError,
                    darkTheme = darkTheme,
                    onToggleTheme = { darkTheme = !darkTheme },
                )
            }
        }
    }
}

@Composable
private fun AuthGatedRoot(
    startupError: String?,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
) {
    val context = LocalContext.current
    var retryCount by remember { mutableIntStateOf(0) }
    var runtimeError by remember(retryCount) { mutableStateOf<String?>(null) }

    val authResult = remember(context, retryCount) {
        runCatching {
            val auth = FirebaseService.getAuthOrNull(context)
            val err = if (auth == null) {
                FirebaseService.getLastInitError()
                    ?: startupError
                    ?: "تعذر الاتصال بخدمة Firebase حالياً. تأكد من الاتصال بالإنترنت وإعدادات المشروع."
            } else {
                null
            }
            auth to err
        }.getOrElse { t ->
            null to "تعذر تشغيل خدمة المصادقة: ${t.localizedMessage ?: t.javaClass.simpleName}"
        }
    }

    val auth = authResult.first
    val initError = runtimeError ?: authResult.second

    if (auth == null) {
        LoginScreen(
            initialErrorMessage = initError,
            onRetryConnection = {
                runtimeError = null
                retryCount++
            },
        )
        return
    }

    val authUserFlow = remember(auth) {
        auth.authStateFlow().catch { t ->
            runtimeError = "تعذر الاتصال بخدمة المصادقة: ${t.localizedMessage ?: t.javaClass.simpleName}"
            emit(null)
        }
    }
    val initialUser = remember(auth) {
        runCatching { auth.currentUser }.getOrNull()
    }
    val currentUser by authUserFlow.collectAsStateWithLifecycle(initialValue = initialUser)
    val user = currentUser

    if (user == null) {
        LoginScreen(
            initialErrorMessage = initError,
            onRetryConnection = if (initError != null) {
                {
                    runtimeError = null
                    retryCount++
                }
            } else {
                null
            },
        )
    } else {
        key(user.uid) {
            AuthenticatedYardExpensesApp(
                firebaseUser = user,
                firebaseAuth = auth,
                darkTheme = darkTheme,
                onToggleTheme = onToggleTheme,
                onFatalInitError = { msg ->
                    runtimeError = msg
                },
            )
        }
    }
}

@Composable
private fun AuthenticatedYardExpensesApp(
    firebaseUser: FirebaseUser,
    firebaseAuth: FirebaseAuth,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onFatalInitError: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) {
        runCatching { CredentialManager.create(context) }.getOrNull()
    }

    var dbRetry by remember { mutableIntStateOf(0) }
    val dbResult = remember(context, dbRetry) {
        runCatching { FirebaseService.getFirestoreOrNull(context) }.getOrNull()
    }
    if (dbResult == null) {
        val errMsg = FirebaseService.getLastInitError()
            ?: "تعذر الاتصال بقاعدة بيانات Firestore حالياً."
        LoginScreen(
            initialErrorMessage = errMsg,
            onRetryConnection = {
                dbRetry++
                onFatalInitError(errMsg)
            },
        )
        return
    }

    val firestore: FirebaseFirestore = dbResult
    val viewModel: MainViewModel = viewModel(
        key = firebaseUser.uid,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val repo = YardExpenseRepository(
                    database = AppDatabase.getInstance(app),
                    firestore = firestore,
                    auth = firebaseAuth,
                )
                MainViewModel(repo, firebaseUser)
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
            }
        }
    }

    val handleLogout: () -> Unit = {
        viewModel.logout()
    }

    val handleSwitchGoogleAccount: () -> Unit = {
        scope.launch {
            viewModel.prepareLogout()
            signOutGoogle(credentialManager, scope, firebaseAuth = firebaseAuth)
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
        } else if (uiState.currentUser == null) {
            YardLoginScreen(
                isBusy = uiState.isBusy,
                errorMessage = uiState.loginError,
                onLogin = viewModel::loginWithCredentials,
                onClearError = viewModel::clearLoginError,
                onSwitchGoogleAccount = handleSwitchGoogleAccount,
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
