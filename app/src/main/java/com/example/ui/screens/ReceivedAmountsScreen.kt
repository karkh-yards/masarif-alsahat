package com.example.ui.screens

import android.widget.Toast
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
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AuditFilter
import com.example.data.local.DateFilter
import com.example.data.local.ReceivedAmountEntity
import com.example.data.local.ReceivedSource
import com.example.data.local.YardEntity
import com.example.ui.YardExpensesUiState
import com.example.ui.components.ActionPillButton
import com.example.ui.components.AuditStatusChip
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.PillBadge
import com.example.ui.components.ScreenTopBar
import com.example.ui.theme.DeletePillBackground
import com.example.ui.theme.DeletePillText
import com.example.ui.theme.ExchangeSourceBg
import com.example.ui.theme.ExchangeSourceText
import com.example.ui.theme.ManagerSourceBg
import com.example.ui.theme.ManagerSourceText
import com.example.util.ExpensePdfExporter
import com.example.util.FormatUtils
import com.example.util.ReceivedPdfReportRequest

@Composable
fun ReceivedAmountsScreen(
    uiState: YardExpensesUiState,
    onBack: () -> Unit,
    onRecordReceived: (yardId: Long, source: ReceivedSource, amountText: String, note: String) -> Unit,
    onToggleAudit: (ReceivedAmountEntity) -> Unit,
    onDeleteReceived: (ReceivedAmountEntity) -> Unit,
    onSourceFilterChange: (ReceivedSource?) -> Unit,
    onYardFilterChange: (Long?) -> Unit,
    onDateFilterChange: (DateFilter) -> Unit,
    onAuditFilterChange: (AuditFilter) -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val user = uiState.currentUser ?: return
    val filters = uiState.receivedFilters
    val items = uiState.filteredReceivedAmounts

    var showRecordDialog by remember { mutableStateOf(false) }
    var deletingItem by remember { mutableStateOf<ReceivedAmountEntity?>(null) }

    val subtitle = if (uiState.isManager) {
        "${user.fullName} • كل الساحات والموظفين (البورصة / المدير)"
    } else {
        val yardName = uiState.assignedYard?.name ?: "غير مخصصة"
        "${user.fullName} • وارداتك فقط ($yardName)"
    }

    val buildPdfRequest: () -> ReceivedPdfReportRequest = {
        val sourceLabel = filters.sourceFilter?.arabicLabel ?: "كل الجهات"
        val yardLabel = if (uiState.isManager) {
            uiState.yards.firstOrNull { it.id == filters.selectedYardId }?.name ?: "كل الساحات"
        } else {
            uiState.assignedYard?.name ?: "الساحة المخصصة"
        }
        val dateLabel = when (filters.dateFilter) {
            DateFilter.TODAY -> FormatUtils.todayLabel()
            DateFilter.MONTH -> "هذا الشهر"
            DateFilter.ALL -> "كل التواريخ"
        }
        val auditLabel = when (filters.auditFilter) {
            AuditFilter.ALL -> "كل حالات التدقيق"
            AuditFilter.AUDITED -> "مدقق فقط"
            AuditFilter.PENDING -> "غير مدقق فقط"
        }
        ReceivedPdfReportRequest(
            filterSummary = "$sourceLabel • $yardLabel • $dateLabel • $auditLabel",
            printedByName = user.fullName,
            items = items,
            exchangeTotal = items
                .filter { it.source == ReceivedSource.EXCHANGE.name }
                .sumOf { it.amountIqd },
            managerTotal = items
                .filter { it.source == ReceivedSource.MANAGER.name }
                .sumOf { it.amountIqd },
            netBalanceIqd = uiState.netBalanceIqd,
        )
    }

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
                title = "المبالغ المستلمة",
                subtitle = subtitle,
                onBack = onBack,
                trailing = {
                    PillBadge(
                        text = "${items.size} سجل",
                        leadingIcon = Icons.Rounded.AccountBalanceWallet,
                    )
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Hero Balance Summary Cards
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.primary,
                            shadowElevation = 2.dp,
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = "مجموع المستلم الكلي",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = FormatUtils.formatIqd(uiState.totalReceivedAll),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        val isNegative = uiState.netBalanceIqd < 0L
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(18.dp),
                            color = if (isNegative) DeletePillBackground else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (isNegative) DeletePillText.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outlineVariant,
                            ),
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = "صافي الرصيد المتبقي",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isNegative) DeletePillText else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = FormatUtils.formatIqd(uiState.netBalanceIqd),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = if (isNegative) DeletePillText else MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Source Breakdown Pills: Exchange vs Manager
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SourceSummaryCard(
                            label = "من البورصة",
                            amountIqd = uiState.totalReceivedFromExchange,
                            icon = Icons.Rounded.CurrencyExchange,
                            bgColor = ExchangeSourceBg,
                            contentColor = ExchangeSourceText,
                            isSelected = filters.sourceFilter == ReceivedSource.EXCHANGE,
                            onClick = {
                                onSourceFilterChange(
                                    if (filters.sourceFilter == ReceivedSource.EXCHANGE) null else ReceivedSource.EXCHANGE,
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("filter_source_exchange_card"),
                        )
                        SourceSummaryCard(
                            label = "من المدير",
                            amountIqd = uiState.totalReceivedFromManager,
                            icon = Icons.Rounded.Person,
                            bgColor = ManagerSourceBg,
                            contentColor = ManagerSourceText,
                            isSelected = filters.sourceFilter == ReceivedSource.MANAGER,
                            onClick = {
                                onSourceFilterChange(
                                    if (filters.sourceFilter == ReceivedSource.MANAGER) null else ReceivedSource.MANAGER,
                                )
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("filter_source_manager_card"),
                        )
                    }
                }

                // Primary Record Button
                item {
                    Button(
                        onClick = { showRecordDialog = true },
                        enabled = uiState.isManager || uiState.assignedYard != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("record_received_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(21.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "تسجيل مبلغ مستلم",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                }

                // Filters Grid
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val sourceLabel = filters.sourceFilter?.arabicLabel ?: "كل الجهات"
                            ReceivedFilterDropdown(
                                label = sourceLabel,
                                options = listOf<Pair<String, ReceivedSource?>>("كل الجهات" to null) +
                                    ReceivedSource.entries.map { it.arabicLabel to it },
                                onSelect = onSourceFilterChange,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("received_source_filter"),
                            )

                            if (uiState.isManager) {
                                val yardLabel = uiState.yards
                                    .firstOrNull { it.id == filters.selectedYardId }?.name
                                    ?: stringResource(R.string.all_yards)
                                ReceivedFilterDropdown(
                                    label = yardLabel,
                                    options = listOf<Pair<String, Long?>>(stringResource(R.string.all_yards) to null) +
                                        uiState.yards.map { it.name to it.id },
                                    onSelect = onYardFilterChange,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("received_yard_filter"),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val dateLabel = when (filters.dateFilter) {
                                DateFilter.TODAY -> FormatUtils.todayLabel()
                                DateFilter.MONTH -> stringResource(R.string.filter_month)
                                DateFilter.ALL -> stringResource(R.string.filter_all)
                            }
                            ReceivedFilterDropdown(
                                label = dateLabel,
                                options = listOf(
                                    stringResource(R.string.filter_all) to DateFilter.ALL,
                                    FormatUtils.todayLabel() to DateFilter.TODAY,
                                    stringResource(R.string.filter_month) to DateFilter.MONTH,
                                ),
                                onSelect = onDateFilterChange,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("received_date_filter"),
                            )

                            val auditLabel = when (filters.auditFilter) {
                                AuditFilter.ALL -> "كل حالات التدقيق"
                                AuditFilter.AUDITED -> "مدقق"
                                AuditFilter.PENDING -> "غير مدقق"
                            }
                            ReceivedFilterDropdown(
                                label = auditLabel,
                                options = AuditFilter.entries.map { it.arabicLabel to it },
                                onSelect = onAuditFilterChange,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("received_audit_filter"),
                            )
                        }
                    }
                }

                // PDF Print & Share Row
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    val ok = ExpensePdfExporter.printReceivedReport(context, buildPdfRequest())
                                    if (!ok) {
                                        Toast.makeText(context, "خدمة الطباعة غير متوفرة على هذا الجهاز", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .testTag("print_received_pdf_button"),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primary,
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Print,
                                    contentDescription = "طباعة PDF",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "طباعة PDF",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    ExpensePdfExporter.shareReceivedReportPdf(context, buildPdfRequest())
                                        .onFailure {
                                            Toast.makeText(context, "تعذر إنشاء ملف PDF للمشاركة", Toast.LENGTH_SHORT).show()
                                        }
                                }
                                .testTag("share_received_pdf_button"),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "مشاركة PDF",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "مشاركة PDF",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                // Filtered Counters Header
                if (items.isNotEmpty()) {
                    item {
                        val auditedCount = items.count { it.isAudited }
                        val pendingCount = items.count { !it.isAudited }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "مدقق: $auditedCount • بانتظار التدقيق: $pendingCount",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = FormatUtils.formatIqd(items.sumOf { it.amountIqd }),
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                // List
                if (items.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Rounded.AccountBalance,
                            title = "لا توجد مبالغ مستلمة مطابقة",
                            subtitle = "اضغط على «تسجيل مبلغ مستلم» لإضافة الوارد وتحديد الجهة (البورصة أو المدير).",
                        )
                    }
                } else {
                    items(items, key = { it.id }) { entry ->
                        ReceivedAmountCard(
                            item = entry,
                            isManager = uiState.isManager,
                            onToggleAudit = { onToggleAudit(entry) },
                            onDelete = { deletingItem = entry },
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    if (showRecordDialog) {
        RecordReceivedDialog(
            isManager = uiState.isManager,
            yards = uiState.yards,
            assignedYard = uiState.assignedYard,
            onDismiss = { showRecordDialog = false },
            onSave = { yardId, source, amountText, note ->
                onRecordReceived(yardId, source, amountText, note)
                showRecordDialog = false
            },
        )
    }

    if (uiState.isManager) {
        deletingItem?.let { entity ->
            AlertDialog(
                onDismissRequest = { deletingItem = null },
                title = { Text("تأكيد الحذف") },
                text = { Text("هل انت متأكد من حذف هذا المبلغ المستلم؟") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onDeleteReceived(entity)
                            deletingItem = null
                        },
                        modifier = Modifier.testTag("confirm_delete_received"),
                    ) {
                        Text(
                            text = stringResource(R.string.delete_action),
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { deletingItem = null }) {
                        Text(stringResource(R.string.cancel_action))
                    }
                },
            )
        }
    }
}

@Composable
private fun SourceSummaryCard(
    label: String,
    amountIqd: Long,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    bgColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = if (isSelected) BorderStroke(1.5.dp, contentColor) else BorderStroke(1.dp, contentColor.copy(alpha = 0.2f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = contentColor,
                    maxLines = 1,
                )
                Text(
                    text = FormatUtils.formatIqd(amountIqd),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ReceivedAmountCard(
    item: ReceivedAmountEntity,
    isManager: Boolean,
    onToggleAudit: () -> Unit,
    onDelete: () -> Unit,
) {
    val source = ReceivedSource.fromKey(item.source)
    val isExchange = source == ReceivedSource.EXCHANGE
    val sourceBg = if (isExchange) ExchangeSourceBg else ManagerSourceBg
    val sourceFg = if (isExchange) ExchangeSourceText else ManagerSourceText

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("received_item_${item.id}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(sourceBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isExchange) Icons.Rounded.CurrencyExchange else Icons.Rounded.Person,
                        contentDescription = null,
                        tint = sourceFg,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = item.yardNameSnapshot,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        PillBadge(
                            text = "من ${source.arabicLabel}",
                            containerColor = sourceBg,
                            contentColor = sourceFg,
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "المسجل: ${item.userNameSnapshot} • ${FormatUtils.formatExpenseTimestamp(item.createdAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (item.note.isNotBlank()) {
                        Spacer(modifier = Modifier.height(5.dp))
                        Text(
                            text = item.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = FormatUtils.formatNumber(item.amountIqd),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.currency_iqd),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AuditStatusChip(
                    isAudited = item.isAudited,
                    auditedByName = item.auditedByName,
                    canToggle = isManager,
                    onToggle = onToggleAudit,
                    modifier = Modifier.testTag("received_audit_toggle_${item.id}"),
                )

                if (isManager) {
                    ActionPillButton(
                        text = stringResource(R.string.delete_action),
                        icon = Icons.Rounded.DeleteOutline,
                        onClick = onDelete,
                        containerColor = DeletePillBackground,
                        contentColor = DeletePillText,
                        modifier = Modifier.testTag("delete_received_${item.id}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordReceivedDialog(
    isManager: Boolean,
    yards: List<YardEntity>,
    assignedYard: YardEntity?,
    onDismiss: () -> Unit,
    onSave: (yardId: Long, source: ReceivedSource, amountText: String, note: String) -> Unit,
) {
    var selectedYardId by remember(yards, assignedYard) {
        mutableStateOf(if (isManager) yards.firstOrNull()?.id ?: 0L else assignedYard?.id ?: 0L)
    }
    var source by remember { mutableStateOf(ReceivedSource.EXCHANGE) }
    var amountText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var yardMenuExpanded by remember { mutableStateOf(false) }

    val selectedYardName = if (isManager) {
        yards.firstOrNull { it.id == selectedYardId }?.name ?: "اختر الساحة"
    } else {
        assignedYard?.name ?: "غير مخصصة"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "تسجيل مبلغ مستلم",
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Yard selector (locked for Worker)
                if (isManager) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { yardMenuExpanded = true },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "الساحة: $selectedYardName",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = yardMenuExpanded,
                            onDismissRequest = { yardMenuExpanded = false },
                        ) {
                            yards.forEach { yard ->
                                DropdownMenuItem(
                                    text = { Text(yard.name) },
                                    onClick = {
                                        selectedYardId = yard.id
                                        yardMenuExpanded = false
                                    },
                                )
                            }
                        }
                    }
                } else {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    ) {
                        Text(
                            text = "الساحة: $selectedYardName",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                // Source Toggle: البورصة / المدير
                Text(
                    text = "جهة الاستلام (المصدر):",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReceivedSource.entries.forEach { option ->
                        val isSelected = source == option
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { source = option }
                                .testTag("source_option_${option.name.lowercase()}"),
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center,
                            ) {
                                Icon(
                                    imageVector = if (option == ReceivedSource.EXCHANGE) {
                                        Icons.Rounded.CurrencyExchange
                                    } else {
                                        Icons.Rounded.Person
                                    },
                                    contentDescription = null,
                                    tint = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = option.arabicLabel,
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { value ->
                        amountText = value.filter { it.isDigit() || it == ',' || it == '،' }
                    },
                    label = { Text(stringResource(R.string.amount_label)) },
                    trailingIcon = {
                        Text(
                            text = stringResource(R.string.currency_iqd),
                            modifier = Modifier.padding(end = 10.dp),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("received_amount_input"),
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.note_label)) },
                    minLines = 2,
                    maxLines = 3,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("received_note_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedYardId, source, amountText, note) },
                enabled = selectedYardId > 0L,
                modifier = Modifier.testTag("save_received_button"),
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
private fun <T> ReceivedFilterDropdown(
    label: String,
    options: List<Pair<String, T>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable { expanded = true },
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { (text, value) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}
