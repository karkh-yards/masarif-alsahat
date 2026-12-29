package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddBusiness
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warehouse
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.EmployeeChangeLogEntity
import com.example.data.local.SyncActivityLogEntity
import com.example.data.local.UserEntity
import com.example.data.local.UserRole
import com.example.data.local.YardEntity
import com.example.data.repository.YardExpenseRepository
import com.example.ui.YardExpensesUiState
import com.example.ui.components.ActionPillButton
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.PillBadge
import com.example.ui.components.ScreenTopBar
import com.example.ui.theme.DeletePillBackground
import com.example.ui.theme.DeletePillText
import com.example.ui.theme.EditChipBg
import com.example.ui.theme.EditChipText
import com.example.ui.theme.PendingAuditBg
import com.example.ui.theme.PendingAuditText
import com.example.util.FormatUtils

@Composable
fun ManageScreen(
    uiState: YardExpensesUiState,
    onBack: () -> Unit,
    onAddYard: (String) -> Unit,
    onDeleteYard: (YardEntity) -> Unit,
    onCreateYardAccount: (yardName: String, username: String, password: String, existingYardId: Long?) -> Unit,
    onAddWorker: (fullName: String, phone: String, password: String, yardId: Long) -> Unit,
    onUpdateWorker: (worker: UserEntity, fullName: String, phone: String, newPassword: String, yardId: Long) -> Unit,
    onToggleWorkerActive: (UserEntity) -> Unit,
    onDeleteWorker: (UserEntity) -> Unit,
    onUpdateManagerPassword: (targetManager: UserEntity, newPassword: String) -> Unit = { _, _ -> },
    onUpdateYardEmployeeName: (yardId: Long, newEmployeeName: String) -> Unit = { _, _ -> },
    onAddSupervisor: (fullName: String, username: String, password: String) -> Unit = { _, _, _ -> },
    onUpdateSupervisor: (supervisor: UserEntity, fullName: String, username: String, password: String, newRole: UserRole, newYardId: Long?) -> Unit = { _, _, _, _, _, _ -> },
    onToggleUserActive: (UserEntity) -> Unit = {},
    onDeleteUser: (UserEntity) -> Unit = {},
    onUpdateAccountRole: ((worker: UserEntity, fullName: String, phone: String, newPassword: String, yardId: Long, newRole: UserRole) -> Unit)? = null,
    onToggleInternetSync: (Boolean) -> Unit = {},
    onSyncPendingNow: () -> Unit = {},
    onConnectCloud: () -> Unit = {},
    onShareCloud: (String) -> Unit = {},
) {
    BackHandler(onBack = onBack)

    val user = uiState.currentUser ?: return
    if (!user.isManager) return
    val hasPendingManagerSetup = uiState.managers.any { it.needsPasswordSetup }
    var selectedTab by rememberSaveable { mutableIntStateOf(if (hasPendingManagerSetup) 1 else 0) } // 0 = Yards & Employees, 1 = Accounts

    var showAddYardDialog by rememberSaveable { mutableStateOf(false) }
    var yardToDelete by remember { mutableStateOf<YardEntity?>(null) }
    var yardToEditEmployee by remember { mutableStateOf<YardEntity?>(null) }

    var showCreateAccountDialog by rememberSaveable { mutableStateOf(false) }
    var accountToEdit by remember { mutableStateOf<UserEntity?>(null) }
    var accountToDelete by remember { mutableStateOf<UserEntity?>(null) }
    var managerToEditPassword by remember { mutableStateOf<UserEntity?>(null) }

    var showAddSupervisorDialog by rememberSaveable { mutableStateOf(false) }
    var supervisorToEdit by remember { mutableStateOf<UserEntity?>(null) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp),
        ) {
            ScreenTopBar(
                title = "الإعدادات وإدارة الحسابات",
                subtitle = "${user.roleArabicLabel} • ${user.fullName}",
                onBack = onBack,
            )

            // Segmented Tab Toggle
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SegmentedTabButton(
                        label = "الساحات والموظفون (${uiState.yards.size})",
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("manage_tab_yards"),
                    )
                    SegmentedTabButton(
                        label = "الحسابات (${uiState.workers.size + uiState.supervisors.size})",
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("manage_tab_workers"),
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (selectedTab == 0) {
                    if (user.isManager) {
                        item {
                            CloudSharingManagementCard(
                                cloudSyncState = uiState.cloudSyncState,
                                onConnectCloud = onConnectCloud,
                                onShareCloud = { email ->
                                    onShareCloud(email)
                                },
                            )
                        }
                        item {
                            InternetSyncControlCard(
                                isSyncEnabled = uiState.isInternetSyncEnabled,
                                isNetworkAvailable = uiState.isNetworkAvailable,
                                isSyncingPending = uiState.isSyncingPending,
                                pendingUploadCount = uiState.pendingUploadCount,
                                onToggleSync = onToggleInternetSync,
                                onSyncNow = onSyncPendingNow,
                            )
                        }
                    }
                    item {
                        DashedAddButton(
                            text = stringResource(R.string.add_new_yard),
                            icon = Icons.Rounded.AddBusiness,
                            onClick = { showAddYardDialog = true },
                            modifier = Modifier.testTag("add_yard_button"),
                        )
                    }
                    if (uiState.yards.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Rounded.Warehouse,
                                title = "لا توجد ساحات",
                                subtitle = "أضف أول ساحة للبدء بتسجيل المصاريف.",
                            )
                        }
                    } else {
                        items(uiState.yards, key = { it.id }) { yard ->
                            val currentEmployee = yard.currentEmployeeName.ifBlank {
                                YardExpenseRepository.defaultEmployeeNameForYard(yard.name)
                            }.ifBlank { "غير محدد" }
                            val assignedAccounts = uiState.workers
                                .filter { it.assignedYardId == yard.id }
                                .joinToString("، ") { "${it.username}${if (!it.isActive) " (موقوف)" else ""}" }
                                .ifBlank { "لا يوجد حساب معيّن" }

                            YardManageCard(
                                yard = yard,
                                currentEmployeeName = currentEmployee,
                                responsibleText = "حساب الدخول: $assignedAccounts",
                                canEditEmployee = user.isManager,
                                onEditEmployee = { yardToEditEmployee = yard },
                                onDelete = { yardToDelete = yard },
                            )
                        }
                    }

                    item {
                        Spacer(modifier = Modifier.height(6.dp))
                        EmployeeChangeLogsSectionCard(
                            logs = uiState.employeeChangeLogs,
                        )
                    }
                    if (user.isManager) {
                        item {
                            Spacer(modifier = Modifier.height(6.dp))
                            SyncActivityLogsSectionCard(
                                logs = uiState.syncActivityLogs,
                            )
                        }
                    }
                } else {
                    if (uiState.managers.isNotEmpty()) {
                        item {
                            ManagersSectionCard(
                                managers = uiState.managers,
                                onEditPassword = { manager -> managerToEditPassword = manager },
                            )
                        }
                    }
                    item {
                        SupervisorsSectionCard(
                            supervisors = uiState.supervisors,
                            onAddSupervisor = { showAddSupervisorDialog = true },
                            onEditSupervisor = { sup -> supervisorToEdit = sup },
                            onToggleActive = { sup -> onToggleUserActive(sup) },
                            onDelete = { sup -> accountToDelete = sup },
                        )
                    }
                    item {
                        DashedAddButton(
                            text = "إنشاء حساب ساحة جديد",
                            icon = Icons.Rounded.PersonAdd,
                            onClick = { showCreateAccountDialog = true },
                            modifier = Modifier.testTag("add_worker_button"),
                        )
                    }
                    if (uiState.workers.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Rounded.Person,
                                title = "لا توجد حسابات ساحات",
                                subtitle = "أنشئ حساباً وحدد اسم الساحة واسم المستخدم وكلمة السر لتسجيل الدخول.",
                            )
                        }
                    } else {
                        items(uiState.workers, key = { it.id }) { account ->
                            val yardName = uiState.yards
                                .firstOrNull { it.id == account.assignedYardId }?.name
                                ?: "بدون ساحة"
                            YardAccountManageCard(
                                account = account,
                                yardName = yardName,
                                onEditPassword = { accountToEdit = account },
                                onToggleActive = { onToggleWorkerActive(account) },
                                onDelete = { accountToDelete = account },
                            )
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    if (showAddYardDialog) {
        AddYardDialog(
            onDismiss = { showAddYardDialog = false },
            onAdd = { name ->
                onAddYard(name)
                showAddYardDialog = false
            },
        )
    }

    if (showAddSupervisorDialog) {
        AddSupervisorDialog(
            onDismiss = { showAddSupervisorDialog = false },
            onCreate = { fullName, username, password ->
                onAddSupervisor(fullName, username, password)
                showAddSupervisorDialog = false
            },
        )
    }

    supervisorToEdit?.let { sup ->
        EditSupervisorDialog(
            supervisor = sup,
            yards = uiState.yards,
            onDismiss = { supervisorToEdit = null },
            onSave = { fullName, username, newPassword, newRole, yardId ->
                onUpdateSupervisor(sup, fullName, username, newPassword, newRole, yardId)
                supervisorToEdit = null
            },
        )
    }

    yardToDelete?.let { yard ->
        AlertDialog(
            onDismissRequest = { yardToDelete = null },
            title = { Text("حذف ${yard.name}") },
            text = { Text("سيؤدي حذف الساحة إلى إلغاء ربط حساباتها فقط، بينما تبقى جميع المصاريف والإشعارات المسجلة سابقاً محفوظة بشكل دائم. هل أنت متأكد؟") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteYard(yard)
                        yardToDelete = null
                    },
                ) {
                    Text(
                        text = stringResource(R.string.delete_action),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { yardToDelete = null }) {
                    Text(stringResource(R.string.cancel_action))
                }
            },
        )
    }

    if (showCreateAccountDialog) {
        CreateYardAccountDialog(
            yards = uiState.yards,
            onDismiss = { showCreateAccountDialog = false },
            onCreate = { yardName, username, password, existingYardId ->
                onCreateYardAccount(yardName, username, password, existingYardId)
                showCreateAccountDialog = false
            },
            onCreateSupervisor = { fullName, username, password ->
                onAddSupervisor(fullName, username, password)
                showCreateAccountDialog = false
            },
        )
    }

    accountToEdit?.let { account ->
        EditYardAccountDialog(
            account = account,
            yards = uiState.yards,
            onDismiss = { accountToEdit = null },
            onSave = { displayName, username, newPassword, yardId, newRole ->
                val handler = onUpdateAccountRole
                if (handler != null) {
                    handler(account, displayName, username, newPassword, yardId, newRole)
                } else {
                    onUpdateWorker(account, displayName, username, newPassword, yardId)
                }
                accountToEdit = null
            },
        )
    }

    accountToDelete?.let { account ->
        AlertDialog(
            onDismissRequest = { accountToDelete = null },
            title = { Text("حذف حساب ${account.fullName} (${account.username})") },
            text = { Text("لن يتمكن هذا الحساب من تسجيل الدخول بعد الحذف، لكن جميع المصاريف وسجلات التدقيق المسجلة مسبقاً ستبقى محفوظة.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (account.isSupervisor) {
                            onDeleteUser(account)
                        } else {
                            onDeleteWorker(account)
                        }
                        accountToDelete = null
                    },
                    modifier = Modifier.testTag("confirm_delete_account_button"),
                ) {
                    Text(
                        text = stringResource(R.string.delete_action),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { accountToDelete = null }) {
                    Text(stringResource(R.string.cancel_action))
                }
            },
        )
    }

    managerToEditPassword?.let { mgr ->
        EditManagerPasswordDialog(
            manager = mgr,
            onDismiss = { managerToEditPassword = null },
            onSave = { newPassword ->
                onUpdateManagerPassword(mgr, newPassword)
                managerToEditPassword = null
            },
        )
    }

    yardToEditEmployee?.let { yard ->
        EditYardEmployeeDialog(
            yard = yard,
            onDismiss = { yardToEditEmployee = null },
            onSave = { newEmployeeName ->
                onUpdateYardEmployeeName(yard.id, newEmployeeName)
                yardToEditEmployee = null
            },
        )
    }
}

@Composable
private fun ManagersSectionCard(
    managers: List<UserEntity>,
    onEditPassword: (UserEntity) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("managers_section_card"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AdminPanelSettings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "حسابات الإدارة (صلاحيات كاملة وتدقيق)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            managers.forEach { manager ->
                val needsSetup = manager.needsPasswordSetup
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manage_manager_${manager.id}"),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        1.dp,
                        if (needsSetup) PendingAuditText.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = manager.fullName,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    PillBadge(
                                        text = manager.roleArabicLabel,
                                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    if (needsSetup) {
                                        PillBadge(
                                            text = "بانتظار تعيين الرمز",
                                            containerColor = PendingAuditBg,
                                            contentColor = PendingAuditText,
                                        )
                                    }
                                }
                                Text(
                                    text = if (needsSetup) {
                                        "اسم المستخدم: ${manager.username} • يرجى تعيين رمز الدخول الآن"
                                    } else {
                                        "اسم المستخدم: ${manager.username} • الرمز مشفر"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (needsSetup) PendingAuditText else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            ActionPillButton(
                                text = if (needsSetup) "تعيين الرمز" else "تغيير الرمز",
                                icon = Icons.Rounded.LockReset,
                                onClick = { onEditPassword(manager) },
                                containerColor = if (needsSetup) PendingAuditBg else EditChipBg,
                                contentColor = if (needsSetup) PendingAuditText else EditChipText,
                                modifier = Modifier.testTag("edit_manager_password_${manager.id}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditManagerPasswordDialog(
    manager: UserEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var newPassword by remember(manager) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (manager.needsPasswordSetup) {
                    "تعيين رمز ${manager.fullName} (${manager.roleArabicLabel})"
                } else {
                    "تغيير رمز ${manager.fullName} (${manager.roleArabicLabel})"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "اسم المستخدم: ${manager.username}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    label = { Text("الرمز الجديد") },
                    placeholder = { Text("4 أحرف أو أرقام على الأقل") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = stringResource(R.string.cd_toggle_password),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_manager_password_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(newPassword) },
                enabled = newPassword.length >= 4,
                modifier = Modifier.testTag("confirm_edit_manager_password_button"),
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}

@Composable
private fun SupervisorsSectionCard(
    supervisors: List<UserEntity>,
    onAddSupervisor: () -> Unit,
    onEditSupervisor: (UserEntity) -> Unit,
    onToggleActive: (UserEntity) -> Unit,
    onDelete: (UserEntity) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("supervisors_section_card"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AdminPanelSettings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "حسابات المشرفين",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                ActionPillButton(
                    text = "إضافة مشرف",
                    icon = Icons.Rounded.PersonAdd,
                    onClick = onAddSupervisor,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.testTag("add_supervisor_button"),
                )
            }

            if (supervisors.isEmpty()) {
                Text(
                    text = "لا توجد حسابات مشرفين مضافة حالياً. يمكنك إضافة مشرف جديد لصلاحيات الإدارة والتدقيق.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                supervisors.forEach { sup ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("manage_supervisor_${sup.id}"),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = sup.fullName,
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        PillBadge(
                                            text = sup.roleArabicLabel,
                                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        )
                                        if (!sup.isActive) {
                                            PillBadge(
                                                text = "موقوف",
                                                containerColor = DeletePillBackground,
                                                contentColor = DeletePillText,
                                            )
                                        }
                                    }
                                    Text(
                                        text = "اسم المستخدم: ${sup.username}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ActionPillButton(
                                        text = if (sup.isActive) "إيقاف" else "تفعيل",
                                        icon = if (sup.isActive) Icons.Rounded.Block else Icons.Rounded.CheckCircle,
                                        onClick = { onToggleActive(sup) },
                                        containerColor = if (sup.isActive) DeletePillBackground else PendingAuditBg,
                                        contentColor = if (sup.isActive) DeletePillText else PendingAuditText,
                                    )
                                    ActionPillButton(
                                        text = "تعديل",
                                        icon = Icons.Rounded.Edit,
                                        onClick = { onEditSupervisor(sup) },
                                        containerColor = EditChipBg,
                                        contentColor = EditChipText,
                                    )
                                    ActionPillButton(
                                        text = "حذف",
                                        icon = Icons.Rounded.DeleteOutline,
                                        onClick = { onDelete(sup) },
                                        containerColor = DeletePillBackground,
                                        contentColor = DeletePillText,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddSupervisorDialog(
    onDismiss: () -> Unit,
    onCreate: (fullName: String, username: String, password: String) -> Unit,
) {
    var fullName by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("إضافة مشرف جديد") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text("الاسم الكامل للمشرف") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("اسم المستخدم (فريد لتسجيل الدخول)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("كلمة السر (4 أحرف أو أرقام على الأقل)") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(fullName, username, password) },
                enabled = fullName.trim().length >= 2 && username.trim().length >= 2 && password.length >= 4,
                modifier = Modifier.testTag("confirm_add_supervisor_button"),
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}

@Composable
private fun EditSupervisorDialog(
    supervisor: UserEntity,
    yards: List<YardEntity>,
    onDismiss: () -> Unit,
    onSave: (fullName: String, username: String, newPassword: String, newRole: UserRole, yardId: Long?) -> Unit,
) {
    var fullName by remember(supervisor) { mutableStateOf(supervisor.fullName) }
    var username by remember(supervisor) { mutableStateOf(supervisor.username) }
    var newPassword by remember(supervisor) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var selectedRole by remember(supervisor) {
        mutableStateOf(if (supervisor.isSupervisor) UserRole.SUPERVISOR else UserRole.WORKER)
    }
    var selectedYardId by remember(supervisor, yards) {
        mutableStateOf(
            supervisor.assignedYardId?.takeIf { id -> yards.any { it.id == id } }
                ?: yards.firstOrNull()?.id
                ?: 0L,
        )
    }
    var yardDropdownExpanded by remember { mutableStateOf(false) }
    val selectedYardName = yards.firstOrNull { it.id == selectedYardId }?.name ?: "اختر الساحة"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل حساب: ${supervisor.fullName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "الصلاحية",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SegmentedTabButton(
                        label = "مشرف",
                        selected = selectedRole == UserRole.SUPERVISOR,
                        onClick = { selectedRole = UserRole.SUPERVISOR },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("role_option_supervisor"),
                    )
                    SegmentedTabButton(
                        label = "حساب ساحة",
                        selected = selectedRole == UserRole.WORKER,
                        onClick = { selectedRole = UserRole.WORKER },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("role_option_worker"),
                    )
                }
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text("الاسم الكامل") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("اسم المستخدم") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    label = { Text("كلمة سر جديدة (اتركه فارغاً للإبقاء)") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = stringResource(R.string.cd_toggle_password),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (selectedRole == UserRole.WORKER) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { yardDropdownExpanded = true },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = selectedYardName,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = yardDropdownExpanded,
                            onDismissRequest = { yardDropdownExpanded = false },
                        ) {
                            yards.forEach { yard ->
                                DropdownMenuItem(
                                    text = { Text(yard.name) },
                                    onClick = {
                                        selectedYardId = yard.id
                                        yardDropdownExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val passValid = newPassword.isEmpty() || newPassword.length >= 4
            val yardValid = selectedRole == UserRole.SUPERVISOR || selectedYardId > 0L
            Button(
                onClick = {
                    onSave(
                        fullName,
                        username,
                        newPassword,
                        selectedRole,
                        if (selectedRole == UserRole.WORKER) selectedYardId else null,
                    )
                },
                enabled = fullName.trim().length >= 2 && username.trim().length >= 2 && passValid && yardValid,
                modifier = Modifier.testTag("confirm_edit_supervisor_button"),
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}

@Composable
private fun SegmentedTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun DashedAddButton(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strokeColor = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surface)
            .drawBehind {
                drawRoundRect(
                    color = strokeColor,
                    cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                    style = Stroke(
                        width = 1.6.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f), 0f),
                    ),
                )
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun YardManageCard(
    yard: YardEntity,
    currentEmployeeName: String,
    responsibleText: String,
    canEditEmployee: Boolean,
    onEditEmployee: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("manage_yard_${yard.id}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warehouse,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = yard.name,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "الموظف الحالي: $currentEmployeeName",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = responsibleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canEditEmployee) {
                    ActionPillButton(
                        text = "تعديل الموظف",
                        icon = Icons.Rounded.Edit,
                        onClick = onEditEmployee,
                        containerColor = EditChipBg,
                        contentColor = EditChipText,
                        modifier = Modifier.testTag("edit_yard_employee_${yard.id}"),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                ActionPillButton(
                    text = stringResource(R.string.delete_action),
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = onDelete,
                    containerColor = DeletePillBackground,
                    contentColor = DeletePillText,
                    modifier = Modifier.testTag("delete_yard_${yard.id}"),
                )
            }
        }
    }
}

@Composable
private fun EmployeeChangeLogsSectionCard(
    logs: List<EmployeeChangeLogEntity>,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("employee_change_logs_section"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "سجل تغييرات أسماء الموظفين (${logs.size})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (logs.isEmpty()) {
                Text(
                    text = "لا توجد تغييرات مسجلة بعد. عند تغيير اسم موظف أي ساحة سيُحفظ السجل هنا بالاسم القديم والجديد ومن قام بالتعديل والتاريخ والوقت.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                logs.forEach { log ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("employee_change_log_item_${log.id}"),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = log.yardName,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${FormatUtils.formatShortDate(log.createdAt)} • ${FormatUtils.formatExpenseTimestamp(log.createdAt)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "من: ${log.oldName} ← إلى: ${log.newName}",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "عدّله: ${log.changedByName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InternetSyncControlCard(
    isSyncEnabled: Boolean,
    isNetworkAvailable: Boolean,
    isSyncingPending: Boolean,
    pendingUploadCount: Int,
    onToggleSync: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
) {
    val statusBadgeText = when {
        !isSyncEnabled -> "موقوفة (محلي فقط)"
        !isNetworkAvailable -> "بانتظار الشبكة"
        isSyncingPending -> "جارٍ الرفع..."
        pendingUploadCount > 0 -> "بانتظار الرفع ($pendingUploadCount)"
        else -> "مفعّلة ومرتبطة"
    }
    val badgeBg = when {
        !isSyncEnabled -> MaterialTheme.colorScheme.surfaceContainerHighest
        !isNetworkAvailable || pendingUploadCount > 0 -> PendingAuditBg
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val badgeFg = when {
        !isSyncEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
        !isNetworkAvailable || pendingUploadCount > 0 -> PendingAuditText
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val statusIcon = when {
        !isSyncEnabled -> Icons.Rounded.CloudOff
        !isNetworkAvailable || pendingUploadCount > 0 -> Icons.Rounded.CloudUpload
        else -> Icons.Rounded.CloudDone
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("internet_sync_control_card"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.2.dp,
            if (isSyncEnabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(badgeBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = statusIcon,
                            contentDescription = null,
                            tint = badgeFg,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "المزامنة بالإنترنت",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        PillBadge(
                            text = statusBadgeText,
                            containerColor = badgeBg,
                            contentColor = badgeFg,
                        )
                    }
                }

                Switch(
                    checked = isSyncEnabled,
                    onCheckedChange = onToggleSync,
                    modifier = Modifier.testTag("internet_sync_switch"),
                )
            }

            Text(
                text = if (isSyncEnabled) {
                    "تُرفع البيانات وتُستلم تلقائياً عند توفر الإنترنت. إذا انقطع النت يستمر العمل وتُحفظ السجلات بحالة «بانتظار الرفع» ثم تُرفع وحدها بدون تكرار."
                } else {
                    "المزامنة مطفأة حالياً: يعمل البرنامج بدون إنترنت وتُحفظ البيانات بالموبايل فقط دون رفعها ودون حذف أي بيانات سابقة."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isSyncEnabled && isNetworkAvailable && pendingUploadCount > 0) {
                ActionPillButton(
                    text = if (isSyncingPending) "جارٍ رفع السجلات..." else "مزامنة السجلات المعلقة الآن ($pendingUploadCount)",
                    icon = Icons.Rounded.Sync,
                    onClick = onSyncNow,
                    containerColor = PendingAuditBg,
                    contentColor = PendingAuditText,
                    modifier = Modifier.testTag("sync_pending_now_button"),
                )
            }
        }
    }
}

@Composable
private fun SyncActivityLogsSectionCard(
    logs: List<SyncActivityLogEntity>,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sync_activity_logs_section"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "سجل نشاط المزامنة (${logs.size})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (logs.isEmpty()) {
                Text(
                    text = "لا توجد تغييرات مسجلة على المزامنة بعد. عند تشغيل أو إيقاف المزامنة سيظهر هنا اسم المدير أو المشرف والتاريخ والوقت ونوع الإجراء.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                logs.forEach { log ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sync_activity_log_item_${log.id}"),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PillBadge(
                                    text = if (log.enabled) "تشغيل المزامنة" else "إيقاف المزامنة",
                                    containerColor = if (log.enabled) MaterialTheme.colorScheme.primaryContainer else PendingAuditBg,
                                    contentColor = if (log.enabled) MaterialTheme.colorScheme.onPrimaryContainer else PendingAuditText,
                                )
                                Text(
                                    text = "${FormatUtils.formatShortDate(log.createdAt)} • ${FormatUtils.formatExpenseTimestamp(log.createdAt)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "بواسطة: ${log.changedByName}",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun EditYardEmployeeDialog(
    yard: YardEntity,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val currentName = yard.currentEmployeeName.ifBlank {
        YardExpenseRepository.defaultEmployeeNameForYard(yard.name)
    }
    var newName by remember(yard) { mutableStateOf(currentName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل موظف ${yard.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "الموظف الحالي: ${currentName.ifBlank { "غير محدد" }}\nتغيير الاسم يحدث المصاريف والإشعارات الجديدة فقط ولا يغيّر اسم المستخدم أو الرمز.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("اسم الموظف الجديد") },
                    placeholder = { Text("أدخل اسم الموظف أو البديل") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_yard_employee_input"),
                )
            }
        },
        confirmButton = {
            val trimmed = newName.trim()
            Button(
                onClick = { onSave(trimmed) },
                enabled = trimmed.length >= 2 && trimmed != currentName.trim(),
                modifier = Modifier.testTag("confirm_edit_yard_employee_button"),
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}

@Composable
private fun YardAccountManageCard(
    account: UserEntity,
    yardName: String,
    onEditPassword: () -> Unit,
    onToggleActive: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("manage_worker_${account.id}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (account.isActive) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.error.copy(alpha = 0.4f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (account.isActive) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                DeletePillBackground
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warehouse,
                        contentDescription = null,
                        tint = if (account.isActive) MaterialTheme.colorScheme.primary else DeletePillText,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = yardName,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "اسم المستخدم: ${account.username} • كلمة السر مشفرة",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PillBadge(
                    text = if (account.isActive) "نشط" else "موقوف",
                    containerColor = if (account.isActive) EditChipBg else DeletePillBackground,
                    contentColor = if (account.isActive) EditChipText else DeletePillText,
                    leadingIcon = if (account.isActive) Icons.Rounded.CheckCircle else Icons.Rounded.Block,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ActionPillButton(
                    text = "كلمة السر / تعديل",
                    icon = Icons.Rounded.LockReset,
                    onClick = onEditPassword,
                    containerColor = EditChipBg,
                    contentColor = EditChipText,
                    modifier = Modifier.testTag("edit_account_${account.id}"),
                )
                Spacer(modifier = Modifier.width(4.dp))
                ActionPillButton(
                    text = if (account.isActive) "إيقاف" else "تفعيل",
                    icon = if (account.isActive) Icons.Rounded.Block else Icons.Rounded.CheckCircle,
                    onClick = onToggleActive,
                    containerColor = if (account.isActive) PendingAuditBg else EditChipBg,
                    contentColor = if (account.isActive) PendingAuditText else EditChipText,
                    modifier = Modifier.testTag("toggle_active_account_${account.id}"),
                )
                Spacer(modifier = Modifier.width(4.dp))
                ActionPillButton(
                    text = stringResource(R.string.delete_action),
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = onDelete,
                    containerColor = DeletePillBackground,
                    contentColor = DeletePillText,
                    modifier = Modifier.testTag("delete_account_${account.id}"),
                )
            }
        }
    }
}

@Composable
private fun AddYardDialog(
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_new_yard)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("اسم الساحة") },
                placeholder = { Text("مثال: ساحة الدورة") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("new_yard_name_input"),
            )
        },
        confirmButton = {
            Button(
                onClick = { onAdd(name) },
                enabled = name.trim().length >= 2,
                modifier = Modifier.testTag("confirm_add_yard_button"),
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}

@Composable
private fun CreateYardAccountDialog(
    yards: List<YardEntity>,
    onDismiss: () -> Unit,
    onCreate: (yardName: String, username: String, password: String, existingYardId: Long?) -> Unit,
    onCreateSupervisor: (fullName: String, username: String, password: String) -> Unit = { _, _, _ -> },
) {
    var selectedRole by remember { mutableStateOf(UserRole.WORKER) }
    var supervisorFullName by remember { mutableStateOf("") }
    var createNewYard by remember { mutableStateOf(yards.isEmpty()) }
    var newYardName by remember { mutableStateOf("") }
    var selectedYardId by remember(yards) { mutableStateOf(yards.firstOrNull()?.id ?: 0L) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var yardDropdownExpanded by remember { mutableStateOf(false) }

    val selectedYardName = yards.firstOrNull { it.id == selectedYardId }?.name ?: "اختر الساحة"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (selectedRole == UserRole.SUPERVISOR) "إضافة حساب مشرف جديد" else "إنشاء حساب ساحة جديد") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "الصلاحية",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SegmentedTabButton(
                        label = "حساب ساحة",
                        selected = selectedRole == UserRole.WORKER,
                        onClick = { selectedRole = UserRole.WORKER },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("create_role_worker"),
                    )
                    SegmentedTabButton(
                        label = "مشرف",
                        selected = selectedRole == UserRole.SUPERVISOR,
                        onClick = { selectedRole = UserRole.SUPERVISOR },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("create_role_supervisor"),
                    )
                }

                if (selectedRole == UserRole.SUPERVISOR) {
                    OutlinedTextField(
                        value = supervisorFullName,
                        onValueChange = { supervisorFullName = it },
                        label = { Text("الاسم الكامل للمشرف") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("create_supervisor_fullname_input"),
                    )
                } else {
                    if (yards.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SegmentedTabButton(
                                label = "ساحة موجودة",
                                selected = !createNewYard,
                                onClick = { createNewYard = false },
                                modifier = Modifier.weight(1f),
                            )
                            SegmentedTabButton(
                                label = "ساحة جديدة",
                                selected = createNewYard,
                                onClick = { createNewYard = true },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    if (createNewYard) {
                        OutlinedTextField(
                            value = newYardName,
                            onValueChange = { newYardName = it },
                            label = { Text("اسم الساحة الجديدة") },
                            placeholder = { Text("مثال: ساحة الدورة") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("account_yard_name_input"),
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { yardDropdownExpanded = true },
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = selectedYardName,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.KeyboardArrowDown,
                                        contentDescription = null,
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = yardDropdownExpanded,
                                onDismissRequest = { yardDropdownExpanded = false },
                            ) {
                                yards.forEach { yard ->
                                    DropdownMenuItem(
                                        text = { Text(yard.name) },
                                        onClick = {
                                            selectedYardId = yard.id
                                            yardDropdownExpanded = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("اسم المستخدم (فريد)") },
                    placeholder = { Text(if (selectedRole == UserRole.SUPERVISOR) "مثال: supervisor1" else "مثال: yard_dawra") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("account_username_input"),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("كلمة السر") },
                    placeholder = { Text("4 أحرف أو أرقام على الأقل") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = stringResource(R.string.cd_toggle_password),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("account_password_input"),
                )
            }
        },
        confirmButton = {
            val roleSpecificValid = if (selectedRole == UserRole.SUPERVISOR) {
                supervisorFullName.trim().length >= 2
            } else {
                if (createNewYard) newYardName.trim().length >= 2 else selectedYardId > 0L
            }
            Button(
                onClick = {
                    if (selectedRole == UserRole.SUPERVISOR) {
                        onCreateSupervisor(supervisorFullName, username, password)
                    } else if (createNewYard) {
                        onCreate(newYardName, username, password, null)
                    } else {
                        onCreate(selectedYardName, username, password, selectedYardId)
                    }
                },
                enabled = roleSpecificValid && username.trim().length >= 2 && password.length >= 4,
                modifier = Modifier.testTag("confirm_create_account_button"),
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}

@Composable
private fun EditYardAccountDialog(
    account: UserEntity,
    yards: List<YardEntity>,
    onDismiss: () -> Unit,
    onSave: (displayName: String, username: String, newPassword: String, yardId: Long, newRole: UserRole) -> Unit,
) {
    var displayName by remember(account) { mutableStateOf(account.fullName) }
    var username by remember(account) { mutableStateOf(account.username) }
    var newPassword by remember(account) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var selectedRole by remember(account) {
        mutableStateOf(if (account.isSupervisor) UserRole.SUPERVISOR else UserRole.WORKER)
    }
    var selectedYardId by remember(account, yards) {
        mutableStateOf(
            account.assignedYardId?.takeIf { id -> yards.any { it.id == id } }
                ?: yards.firstOrNull()?.id
                ?: 0L,
        )
    }
    var yardDropdownExpanded by remember { mutableStateOf(false) }
    val selectedYardName = yards.firstOrNull { it.id == selectedYardId }?.name ?: "اختر الساحة"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("تعديل حساب ${account.username}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "الصلاحية",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SegmentedTabButton(
                        label = "حساب ساحة",
                        selected = selectedRole == UserRole.WORKER,
                        onClick = { selectedRole = UserRole.WORKER },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("edit_role_worker"),
                    )
                    SegmentedTabButton(
                        label = "مشرف",
                        selected = selectedRole == UserRole.SUPERVISOR,
                        onClick = { selectedRole = UserRole.SUPERVISOR },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("edit_role_supervisor"),
                    )
                }
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("اسم الحساب") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("اسم المستخدم (فريد)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    label = { Text("كلمة سر جديدة (اتركه فارغاً للإبقاء)") },
                    placeholder = { Text("لا تُعرض كلمة السر الحالية للأمان") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = stringResource(R.string.cd_toggle_password),
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_account_password_input"),
                )
                if (selectedRole == UserRole.WORKER) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { yardDropdownExpanded = true },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = selectedYardName,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = yardDropdownExpanded,
                            onDismissRequest = { yardDropdownExpanded = false },
                        ) {
                            yards.forEach { yard ->
                                DropdownMenuItem(
                                    text = { Text(yard.name) },
                                    onClick = {
                                        selectedYardId = yard.id
                                        yardDropdownExpanded = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val passwordValid = newPassword.isEmpty() || newPassword.length >= 4
            val yardValid = selectedRole == UserRole.SUPERVISOR || selectedYardId > 0L
            Button(
                onClick = { onSave(displayName, username, newPassword, selectedYardId, selectedRole) },
                enabled = displayName.trim().length >= 2 && username.trim().length >= 2 && passwordValid && yardValid,
                modifier = Modifier.testTag("confirm_edit_account_button"),
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        },
    )
}


@Composable
private fun CloudSharingManagementCard(
    cloudSyncState: com.example.data.repository.CloudSyncState,
    onConnectCloud: () -> Unit,
    onShareCloud: (String) -> Unit,
) {
    var showShareDialog by remember { mutableStateOf(false) }
    var recipientEmail by remember { mutableStateOf("") }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cloud_sharing_management_card"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDone,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "مشاركة السحابة وربط الحسابات",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        PillBadge(
                            text = if (cloudSyncState.userEmail != null) "مرتبط: ${cloudSyncState.userEmail}" else "غير مرتبط",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }

            Text(
                text = "يمكنك ربط السحابة بحساب Google الخاص بك، أو مشاركة ملف البيانات مع بريد مدير آخر بصلاحية محرر (Editor) ليرى نفس المصاريف والساحات دون الحاجة لإدخال بريدك الشخصي على جهازه.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onConnectCloud,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("manage_connect_cloud_button"),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudUpload,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (cloudSyncState.userEmail != null) "تبديل الحساب" else "ربط السحابة (Google)",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    )
                }

                ActionPillButton(
                    text = "مشاركة السحابة",
                    icon = Icons.Rounded.PersonAdd,
                    onClick = { showShareDialog = true },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.testTag("open_share_cloud_dialog_button"),
                )
            }
        }
    }

    if (showShareDialog) {
        AlertDialog(
            onDismissRequest = { showShareDialog = false },
            title = { Text("مشاركة السحابة مع مدير آخر") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "أدخل بريد Google الخاص بالمدير أو المشرف المراد مشاركة ملف البيانات معه. سيحصل على صلاحية تحرير البيانات ومزامنتها مباشرة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = recipientEmail,
                        onValueChange = { recipientEmail = it },
                        label = { Text("البريد الإلكتروني لـ Google") },
                        placeholder = { Text("example@gmail.com") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("share_cloud_email_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val email = recipientEmail.trim()
                        if (email.contains("@")) {
                            onShareCloud(email)
                            recipientEmail = ""
                            showShareDialog = false
                        }
                    },
                    enabled = recipientEmail.trim().contains("@"),
                    modifier = Modifier.testTag("confirm_share_cloud_button"),
                ) {
                    Text("مشاركة وإرسال الدعوة")
                }
            },
            dismissButton = {
                TextButton(onClick = { showShareDialog = false }) {
                    Text("إلغاء")
                }
            },
        )
    }
}
