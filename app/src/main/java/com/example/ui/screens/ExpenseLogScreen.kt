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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AuditFilter
import com.example.data.local.DateFilter
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.SyncStatus
import com.example.ui.YardExpensesUiState
import com.example.ui.components.ActionPillButton
import com.example.ui.components.AuditStatusChip
import com.example.ui.components.EditExpenseDialog
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.PillBadge
import com.example.ui.components.ScreenTopBar
import com.example.ui.components.icon
import com.example.ui.theme.DeletePillBackground
import com.example.ui.theme.DeletePillText
import com.example.ui.theme.EditChipBg
import com.example.ui.theme.EditChipText
import com.example.ui.theme.PendingAuditBg
import com.example.ui.theme.PendingAuditText
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Assessment
import com.example.util.ExpensePdfExporter
import com.example.util.FormatUtils
import com.example.util.PdfReportRequest

@Composable
fun ExpenseLogScreen(
    uiState: YardExpensesUiState,
    onBack: () -> Unit,
    onSearchChange: (String) -> Unit,
    onYardFilterChange: (Long?) -> Unit,
    onCategoryFilterChange: (ExpenseCategory?) -> Unit,
    onWorkerFilterChange: (String?) -> Unit,
    onDateFilterChange: (DateFilter) -> Unit,
    onAuditFilterChange: (AuditFilter) -> Unit,
    onToggleAudit: (ExpenseEntity) -> Unit,
    onOpenReceived: () -> Unit,
    onOpenUnifiedYards: () -> Unit,
    onEditExpense: (expenseId: Long, category: ExpenseCategory, amountText: String, note: String) -> Unit,
    onDeleteExpense: (ExpenseEntity) -> Unit,
    onEditExpenseWithYard: ((expenseId: Long, category: ExpenseCategory, amountText: String, note: String, yardId: Long?) -> Unit)? = null,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val user = uiState.currentUser ?: return
    val filters = uiState.expenseFilters
    var editingExpense by remember { mutableStateOf<ExpenseEntity?>(null) }
    var deletingExpense by remember { mutableStateOf<ExpenseEntity?>(null) }

    val subtitle = if (uiState.isManager) {
        "${user.fullName} • ${user.roleArabicLabel} (كل الساحات والمصاريف)"
    } else {
        val yardName = uiState.assignedYard?.name ?: "غير مخصصة"
        "$yardName • مصاريف الساحة فقط"
    }

    val filteredExpenses = uiState.filteredExpenses
    val filteredTotal = filteredExpenses.sumOf { it.amountIqd }

    val buildLogPdfRequest: () -> PdfReportRequest = {
        val yardLabel = if (uiState.isManager) {
            uiState.yards.firstOrNull { it.id == filters.selectedYardId }?.name ?: "كل الساحات"
        } else {
            uiState.assignedYard?.name ?: "الساحة المخصصة"
        }
        val typeLabel = filters.selectedCategory?.arabicLabel ?: "كل الأنواع"
        val dateLabel = when (filters.dateFilter) {
            DateFilter.TODAY -> FormatUtils.todayLabel()
            DateFilter.MONTH -> "هذا الشهر"
            DateFilter.ALL -> "كل التواريخ"
        }
        val breakdown = if (uiState.isManager) {
            uiState.yards.map { yard ->
                yard.name to filteredExpenses.filter { it.yardId == yard.id }.sumOf { it.amountIqd }
            }
        } else {
            emptyList()
        }
        val auditLabel = when (filters.auditFilter) {
            AuditFilter.ALL -> "كل حالات التدقيق"
            AuditFilter.AUDITED -> "مدقق فقط"
            AuditFilter.PENDING -> "غير مدقق فقط"
        }
        PdfReportRequest(
            title = "سجل المصاريف الشامل",
            totalLabel = "المجموع الكلي",
            filterSummary = "$yardLabel • $typeLabel • $dateLabel • $auditLabel",
            printedByName = user.displayNameWithRole,
            expenses = filteredExpenses,
            yardBreakdown = breakdown,
            fileSlug = "expense_log",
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
                title = stringResource(R.string.expense_log_title),
                subtitle = subtitle,
                onBack = onBack,
                trailing = {
                    val liveCloud = uiState.isCloudConnected
                    PillBadge(
                        text = if (liveCloud) "مباشر • سحابي" else "غير متصل",
                        leadingIcon = Icons.Rounded.CheckCircle,
                        containerColor = if (liveCloud) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                        contentColor = if (liveCloud) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                    )
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Summary Cards Row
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
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = if (uiState.isManager) {
                                        stringResource(R.string.today_grand_total)
                                    } else {
                                        "مجموع مصاريفك اليوم"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = FormatUtils.formatIqd(uiState.todayGrandTotal),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = stringResource(R.string.monthly_total),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = FormatUtils.formatIqd(uiState.monthlyGrandTotal),
                                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                // Per-Yard Today Breakdown directly under Grand Total (Manager only)
                if (uiState.isManager && uiState.yards.isNotEmpty()) {
                    item {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("log_per_yard_totals_card"),
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                uiState.yards.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        pair.forEach { yard ->
                                            val amount = uiState.todayTotalsByYard[yard.id] ?: 0L
                                            val isSelected = filters.selectedYardId == yard.id
                                            Surface(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable {
                                                        onYardFilterChange(if (isSelected) null else yard.id)
                                                    }
                                                    .testTag("log_per_yard_item_${yard.id}"),
                                                shape = RoundedCornerShape(12.dp),
                                                color = if (isSelected) {
                                                    MaterialTheme.colorScheme.primaryContainer
                                                } else {
                                                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.6f)
                                                },
                                                border = if (isSelected) {
                                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                                } else {
                                                    null
                                                },
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .padding(horizontal = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Text(
                                                        text = "${yard.shortArabicName}:",
                                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Spacer(modifier = Modifier.width(4.dp))
                                                    Text(
                                                        text = FormatUtils.formatIqd(amount),
                                                        style = MaterialTheme.typography.labelMedium.copy(
                                                            fontWeight = FontWeight.Bold,
                                                        ),
                                                        color = MaterialTheme.colorScheme.primary,
                                                        maxLines = 1,
                                                    )
                                                }
                                            }
                                        }
                                        if (pair.size == 1) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Independent 5-Category Totals Strip (includes مجموع الوصولات separately)
                item {
                    val categoryTotals = uiState.totalsByCategory
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("log_category_totals_strip"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ExpenseCategory.entries.forEach { cat ->
                            val isSelected = filters.selectedCategory == cat
                            val isReceipts = cat == ExpenseCategory.RECEIPTS
                            Surface(
                                modifier = Modifier
                                    .widthIn(min = 104.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        onCategoryFilterChange(if (isSelected) null else cat)
                                    },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else if (isReceipts) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected || isReceipts) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = if (isReceipts) "مجموع الوصولات" else cat.arabicLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                    )
                                    Text(
                                        text = FormatUtils.formatIqd(categoryTotals[cat] ?: 0L),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        },
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                // Received Amounts & Balance quick bar
                item {
                    val isNegative = uiState.netBalanceIqd < 0L
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onOpenReceived)
                            .testTag("log_open_received_button"),
                        shape = RoundedCornerShape(14.dp),
                        color = if (isNegative) {
                            DeletePillBackground
                        } else {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isNegative) DeletePillText.copy(alpha = 0.35f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AccountBalanceWallet,
                                    contentDescription = null,
                                    tint = if (isNegative) DeletePillText else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "المستلم: ${FormatUtils.formatIqd(uiState.totalReceivedAll)}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (isNegative) DeletePillText else MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "المتبقي: ${FormatUtils.formatIqd(uiState.netBalanceIqd)}",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (isNegative) DeletePillText else MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        }
                    }
                }

                // Quick link to Unified Per-Yard Report
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(onClick = onOpenUnifiedYards)
                            .testTag("log_open_unified_yards_button"),
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Assessment,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (uiState.isManager) {
                                    "مصاريف موحدة لكل ساحة (بانزين+كاز+طعام+تصليح+وصولات)"
                                } else {
                                    "مجموع مصاريفك (بانزين+كاز+طعام+تصليح+وصولات)"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                // Search Field
                item {
                    OutlinedTextField(
                        value = filters.searchQuery,
                        onValueChange = onSearchChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("search_expenses_input"),
                        placeholder = {
                            Text(
                                text = stringResource(R.string.search_expenses_hint),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        trailingIcon = {
                            if (filters.searchQuery.isNotEmpty()) {
                                IconButton(onClick = { onSearchChange("") }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Clear,
                                        contentDescription = "مسح البحث",
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        ),
                    )
                }

                // Filter Dropdown Grid
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (uiState.isManager) {
                                val selectedYardLabel = uiState.yards
                                    .firstOrNull { it.id == filters.selectedYardId }?.name
                                    ?: stringResource(R.string.all_yards)
                                FilterDropdownPill(
                                    label = selectedYardLabel,
                                    modifier = Modifier.weight(1f),
                                    options = listOf<Pair<String, Long?>>(stringResource(R.string.all_yards) to null) +
                                        uiState.yards.map { it.name to it.id },
                                    onSelect = onYardFilterChange,
                                )
                            }

                            val selectedTypeLabel = filters.selectedCategory?.arabicLabel
                                ?: stringResource(R.string.all_types)
                            FilterDropdownPill(
                                label = selectedTypeLabel,
                                modifier = Modifier.weight(1f),
                                options = listOf<Pair<String, ExpenseCategory?>>(stringResource(R.string.all_types) to null) +
                                    ExpenseCategory.entries.map { it.arabicLabel to it },
                                onSelect = onCategoryFilterChange,
                            )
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
                            FilterDropdownPill(
                                label = dateLabel,
                                modifier = Modifier.weight(1f),
                                options = listOf(
                                    FormatUtils.todayLabel() to DateFilter.TODAY,
                                    stringResource(R.string.filter_month) to DateFilter.MONTH,
                                    stringResource(R.string.filter_all) to DateFilter.ALL,
                                ),
                                onSelect = onDateFilterChange,
                            )

                            if (uiState.isManager) {
                                val workerNames = remember(uiState.allExpenses, uiState.workers, uiState.currentUser) {
                                    buildList {
                                        add(user.fullName)
                                        addAll(uiState.workers.map { it.fullName })
                                        addAll(uiState.allExpenses.map { it.userNameSnapshot })
                                    }.distinct()
                                }
                                FilterDropdownPill(
                                    label = filters.selectedWorkerName ?: stringResource(R.string.all_workers),
                                    modifier = Modifier.weight(1f),
                                    options = listOf<Pair<String, String?>>(stringResource(R.string.all_workers) to null) +
                                        workerNames.map { it to it },
                                    onSelect = onWorkerFilterChange,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val auditLabel = "التدقيق: ${filters.auditFilter.arabicLabel}"
                            FilterDropdownPill(
                                label = auditLabel,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("log_audit_filter"),
                                options = AuditFilter.entries.map { it.arabicLabel to it },
                                onSelect = onAuditFilterChange,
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
                                    val ok = ExpensePdfExporter.printReport(context, buildLogPdfRequest())
                                    if (!ok) {
                                        Toast.makeText(context, "خدمة الطباعة غير متوفرة على هذا الجهاز", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .testTag("print_log_pdf_button"),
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
                                    contentDescription = "طباعة السجل PDF",
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(19.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "طباعة السجل PDF",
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
                                    ExpensePdfExporter.shareReportPdf(context, buildLogPdfRequest())
                                        .onFailure {
                                            Toast.makeText(context, "تعذر إنشاء ملف PDF للمشاركة", Toast.LENGTH_SHORT).show()
                                        }
                                }
                                .testTag("share_log_pdf_button"),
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

                // Filtered count / audit summary / subtotal header
                if (filteredExpenses.isNotEmpty()) {
                    item {
                        val auditedCount = filteredExpenses.count { it.isAudited }
                        val pendingCount = filteredExpenses.count { !it.isAudited }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    text = "النتائج (${filteredExpenses.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "مدقق: $auditedCount • بانتظار التدقيق: $pendingCount",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "المجموع: ${FormatUtils.formatIqd(filteredTotal)}",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }

                if (filteredExpenses.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Rounded.ReceiptLong,
                            title = "لا توجد مصاريف مطابقة",
                            subtitle = "ابدأ بتسجيل مصروف من الشاشة الرئيسية أو غيّر خيارات التصفية لعرض نتائج أخرى.",
                        )
                    }
                } else {
                    items(filteredExpenses, key = { it.id }) { expense ->
                        val canEdit = uiState.isManager || (expense.yardId == user.assignedYardId && expense.userId == user.id)
                        ExpenseLogCard(
                            expense = expense,
                            isManager = uiState.isManager,
                            canEditExpense = canEdit,
                            canDeleteExpense = canEdit,
                            onToggleAudit = { onToggleAudit(expense) },
                            onEdit = { editingExpense = expense },
                            onDelete = { deletingExpense = expense },
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    editingExpense?.let { expense ->
        EditExpenseDialog(
            expense = expense,
            onDismiss = { editingExpense = null },
            onSave = { category, amountText, note ->
                onEditExpense(expense.id, category, amountText, note)
                editingExpense = null
            },
            availableYardsForManager = if (uiState.isManager) uiState.yards else emptyList(),
            onSaveWithYard = if (uiState.isManager && onEditExpenseWithYard != null) {
                { category, amountText, note, yardId ->
                    onEditExpenseWithYard(expense.id, category, amountText, note, yardId)
                    editingExpense = null
                }
            } else {
                null
            },
        )
    }

    deletingExpense?.let { expense ->
        AlertDialog(
            onDismissRequest = { deletingExpense = null },
            title = { Text("تأكيد الحذف") },
            text = {
                Text("هل انت متأكد من حذف هذا المصروف؟")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteExpense(expense)
                        deletingExpense = null
                    },
                    modifier = Modifier.testTag("confirm_delete_expense"),
                ) {
                    Text(
                        text = stringResource(R.string.delete_action),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingExpense = null }) {
                    Text(stringResource(R.string.cancel_action))
                }
            },
        )
    }
}

@Composable
private fun <T> FilterDropdownPill(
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
                    text = {
                        Text(
                            text = text,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

@Composable
private fun ExpenseLogCard(
    expense: ExpenseEntity,
    isManager: Boolean,
    canEditExpense: Boolean,
    canDeleteExpense: Boolean,
    onToggleAudit: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val category = ExpenseCategory.fromKey(expense.category)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("expense_item_${expense.id}"),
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
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = category.icon(),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${category.arabicLabel} — ${expense.yardNameSnapshot}",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "بواسطة ${expense.userNameSnapshot} • ${FormatUtils.formatExpenseTimestamp(expense.createdAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (expense.syncStatus == SyncStatus.PENDING_UPLOAD.name || expense.syncStatus == SyncStatus.LOCAL_ONLY.name) {
                        val isPending = expense.syncStatus == SyncStatus.PENDING_UPLOAD.name
                        Spacer(modifier = Modifier.height(4.dp))
                        PillBadge(
                            text = if (isPending) "بانتظار الرفع" else "محلي فقط",
                            containerColor = if (isPending) PendingAuditBg else MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = if (isPending) PendingAuditText else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (expense.note.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = expense.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = FormatUtils.formatNumber(expense.amountIqd),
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

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AuditStatusChip(
                    isAudited = expense.isAudited,
                    auditedByName = expense.auditedByName,
                    auditedAt = expense.auditedAt,
                    canToggle = isManager,
                    onToggle = onToggleAudit,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .testTag("audit_toggle_expense_${expense.id}"),
                )

                if (canEditExpense || canDeleteExpense) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (canEditExpense) {
                            ActionPillButton(
                                text = stringResource(R.string.edit_action),
                                icon = Icons.Rounded.Edit,
                                onClick = onEdit,
                                containerColor = EditChipBg,
                                contentColor = EditChipText,
                                modifier = Modifier.testTag("edit_expense_${expense.id}"),
                            )
                        }
                        // Delete button strictly visible ONLY for Manager
                        if (canDeleteExpense) {
                            Spacer(modifier = Modifier.width(4.dp))
                            ActionPillButton(
                                text = stringResource(R.string.delete_action),
                                icon = Icons.Rounded.DeleteOutline,
                                onClick = onDelete,
                                containerColor = DeletePillBackground,
                                contentColor = DeletePillText,
                                modifier = Modifier.testTag("delete_expense_${expense.id}"),
                            )
                        }
                    }
                }
            }
        }
    }
}
