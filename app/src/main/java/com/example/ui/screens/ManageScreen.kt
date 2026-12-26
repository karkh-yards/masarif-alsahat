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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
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
import com.example.data.local.UserEntity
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
                        label = "الحسابات (${uiState.workers.size})",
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
        )
    }

    accountToEdit?.let { account ->
        EditYardAccountDialog(
            account = account,
            yards = uiState.yards,
            onDismiss = { accountToEdit = null },
            onSave = { displayName, username, newPassword, yardId ->
                onUpdateWorker(account, displayName, username, newPassword, yardId)
                accountToEdit = null
            },
        )
    }

    accountToDelete?.let { account ->
        AlertDialog(
            onDismissRequest = { accountToDelete = null },
            title = { Text("حذف حساب ${account.username}") },
            text = { Text("لن يتمكن هذا الحساب من تسجيل الدخول بعد الحذف، لكن جميع المصاريف المسجلة مسبقاً ستبقى محفوظة في السجل وتظهر للمدير.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteWorker(account)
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
) {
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
        title = { Text("إنشاء حساب ساحة جديد") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("اسم المستخدم (فريد)") },
                    placeholder = { Text("مثال: yard_dawra") },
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
            val yardValid = if (createNewYard) newYardName.trim().length >= 2 else selectedYardId > 0L
            Button(
                onClick = {
                    if (createNewYard) {
                        onCreate(newYardName, username, password, null)
                    } else {
                        onCreate(selectedYardName, username, password, selectedYardId)
                    }
                },
                enabled = yardValid && username.trim().length >= 2 && password.length >= 4,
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
    onSave: (displayName: String, username: String, newPassword: String, yardId: Long) -> Unit,
) {
    var displayName by remember(account) { mutableStateOf(account.fullName) }
    var username by remember(account) { mutableStateOf(account.username) }
    var newPassword by remember(account) { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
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
        },
        confirmButton = {
            val passwordValid = newPassword.isEmpty() || newPassword.length >= 4
            Button(
                onClick = { onSave(displayName, username, newPassword, selectedYardId) },
                enabled = displayName.trim().length >= 2 && username.trim().length >= 2 && passwordValid && selectedYardId > 0L,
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
