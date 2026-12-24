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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Warehouse
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.UserEntity
import com.example.data.local.YardEntity
import com.example.ui.YardExpensesUiState
import com.example.ui.components.ActionPillButton
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.ScreenTopBar
import com.example.ui.theme.DeletePillBackground
import com.example.ui.theme.DeletePillText
import com.example.ui.theme.EditChipBg
import com.example.ui.theme.EditChipText

@Composable
fun ManageScreen(
    uiState: YardExpensesUiState,
    onBack: () -> Unit,
    onAddYard: (String) -> Unit,
    onDeleteYard: (YardEntity) -> Unit,
    onAddWorker: (fullName: String, phone: String, password: String, yardId: Long) -> Unit,
    onUpdateWorker: (worker: UserEntity, fullName: String, phone: String, newPassword: String, yardId: Long) -> Unit,
    onDeleteWorker: (UserEntity) -> Unit,
) {
    BackHandler(onBack = onBack)

    val user = uiState.currentUser ?: return
    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Yards, 1 = Workers

    var showAddYardDialog by rememberSaveable { mutableStateOf(false) }
    var yardToDelete by remember { mutableStateOf<YardEntity?>(null) }

    var showAddWorkerDialog by rememberSaveable { mutableStateOf(false) }
    var workerToEdit by remember { mutableStateOf<UserEntity?>(null) }
    var workerToDelete by remember { mutableStateOf<UserEntity?>(null) }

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
                title = stringResource(R.string.manage_yards_workers),
                subtitle = stringResource(R.string.manager_permissions, user.fullName),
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
                        label = "الساحات (${uiState.yards.size})",
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("manage_tab_yards"),
                    )
                    SegmentedTabButton(
                        label = "العمال (${uiState.workers.size})",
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
                            val assignedWorkers = uiState.workers
                                .filter { it.assignedYardId == yard.id }
                                .joinToString("، ") { it.fullName }
                                .ifBlank { "لا يوجد عامل معيّن" }

                            YardManageCard(
                                yard = yard,
                                responsibleText = "المسؤول: $assignedWorkers",
                                onDelete = { yardToDelete = yard },
                            )
                        }
                    }
                } else {
                    item {
                        DashedAddButton(
                            text = stringResource(R.string.add_new_worker),
                            icon = Icons.Rounded.PersonAdd,
                            onClick = { showAddWorkerDialog = true },
                            modifier = Modifier.testTag("add_worker_button"),
                        )
                    }
                    if (uiState.workers.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Rounded.Person,
                                title = "لا يوجد عمال",
                                subtitle = "أضف عاملاً وحدد له الساحة وكلمة السر لتسجيل الدخول.",
                            )
                        }
                    } else {
                        items(uiState.workers, key = { it.id }) { worker ->
                            val yardName = uiState.yards
                                .firstOrNull { it.id == worker.assignedYardId }?.name
                                ?: "بدون ساحة"
                            WorkerManageCard(
                                worker = worker,
                                yardName = yardName,
                                onEdit = { workerToEdit = worker },
                                onDelete = { workerToDelete = worker },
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
            text = { Text("سيؤدي حذف الساحة إلى إلغاء ربط عمالها فقط، بينما تبقى جميع المصاريف والإشعارات المسجلة سابقاً محفوظة بشكل دائم. هل أنت متأكد؟") },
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

    if (showAddWorkerDialog && uiState.yards.isNotEmpty()) {
        WorkerFormDialog(
            title = stringResource(R.string.add_new_worker),
            yards = uiState.yards,
            existingWorker = null,
            onDismiss = { showAddWorkerDialog = false },
            onSave = { name, phone, password, yardId ->
                onAddWorker(name, phone, password, yardId)
                showAddWorkerDialog = false
            },
        )
    }

    workerToEdit?.let { worker ->
        WorkerFormDialog(
            title = "تعديل بيانات ${worker.fullName}",
            yards = uiState.yards,
            existingWorker = worker,
            onDismiss = { workerToEdit = null },
            onSave = { name, phone, password, yardId ->
                onUpdateWorker(worker, name, phone, password, yardId)
                workerToEdit = null
            },
        )
    }

    workerToDelete?.let { worker ->
        AlertDialog(
            onDismissRequest = { workerToDelete = null },
            title = { Text("حذف حساب ${worker.fullName}") },
            text = { Text("لن يتمكن العامل من تسجيل الدخول بعد الحذف، لكن المصاريف المسجلة مسبقاً ستبقى محفوظة في السجل.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteWorker(worker)
                        workerToDelete = null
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
                TextButton(onClick = { workerToDelete = null }) {
                    Text(stringResource(R.string.cancel_action))
                }
            },
        )
    }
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
    responsibleText: String,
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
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
                    text = responsibleText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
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

@Composable
private fun WorkerManageCard(
    worker: UserEntity,
    yardName: String,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("manage_worker_${worker.id}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = worker.fullName,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$yardName • ${worker.phone}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ActionPillButton(
                    text = stringResource(R.string.edit_action),
                    icon = Icons.Rounded.Edit,
                    onClick = onEdit,
                    containerColor = EditChipBg,
                    contentColor = EditChipText,
                )
                Spacer(modifier = Modifier.width(4.dp))
                ActionPillButton(
                    text = stringResource(R.string.delete_action),
                    icon = Icons.Rounded.DeleteOutline,
                    onClick = onDelete,
                    containerColor = DeletePillBackground,
                    contentColor = DeletePillText,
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
private fun WorkerFormDialog(
    title: String,
    yards: List<YardEntity>,
    existingWorker: UserEntity?,
    onDismiss: () -> Unit,
    onSave: (fullName: String, phone: String, password: String, yardId: Long) -> Unit,
) {
    var fullName by remember(existingWorker) { mutableStateOf(existingWorker?.fullName ?: "") }
    var phone by remember(existingWorker) { mutableStateOf(existingWorker?.phone ?: "") }
    var password by remember(existingWorker) { mutableStateOf("") }
    var selectedYardId by remember(existingWorker, yards) {
        mutableStateOf(
            existingWorker?.assignedYardId?.takeIf { id -> yards.any { it.id == id } }
                ?: yards.firstOrNull()?.id
                ?: 0L,
        )
    }
    var yardDropdownExpanded by remember { mutableStateOf(false) }
    val selectedYardName = yards.firstOrNull { it.id == selectedYardId }?.name ?: "اختر الساحة"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = fullName,
                    onValueChange = { fullName = it },
                    label = { Text("اسم العامل") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("رقم الهاتف") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = {
                        Text(
                            if (existingWorker == null) "كلمة السر" else "كلمة سر جديدة (اختياري)",
                        )
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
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
            val passwordValid = if (existingWorker == null) password.length >= 4 else (password.isEmpty() || password.length >= 4)
            Button(
                onClick = { onSave(fullName, phone, password, selectedYardId) },
                enabled = fullName.trim().length >= 2 && phone.trim().length >= 4 && passwordValid && selectedYardId > 0L,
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
