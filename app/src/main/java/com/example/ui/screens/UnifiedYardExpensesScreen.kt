package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Assessment
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.OilBarrel
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Warehouse
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AuditFilter
import com.example.data.local.DateFilter
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.ui.YardExpensesUiState
import com.example.ui.YardUnifiedSummary
import com.example.ui.components.AuditStatusChip
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.PillBadge
import com.example.ui.components.ScreenTopBar
import com.example.ui.components.icon
import com.example.ui.theme.DeletePillBackground
import com.example.ui.theme.DeletePillText
import com.example.util.ExpensePdfExporter
import com.example.util.FormatUtils
import com.example.util.UnifiedPdfReportRequest
import com.example.util.UnifiedYardPdfSummaryRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedYardExpensesScreen(
    uiState: YardExpensesUiState,
    onBack: () -> Unit,
    onYardFilterChange: (Long?) -> Unit,
    onDateFilterChange: (DateFilter) -> Unit,
    onExactDateChange: (Long?) -> Unit,
    onAuditFilterChange: (AuditFilter) -> Unit,
    onToggleAudit: (ExpenseEntity) -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val user = uiState.currentUser ?: return
    val filters = uiState.unifiedYardFilters
    val summaries = uiState.unifiedYardSummaries

    val grandTotalAll = summaries.sumOf { it.grandTotal }
    val grandBenzine = summaries.sumOf { it.benzineTotal }
    val grandGasOil = summaries.sumOf { it.gasOilTotal }
    val grandFood = summaries.sumOf { it.foodTotal }
    val grandRepair = summaries.sumOf { it.repairTotal }
    val grandReceipts = summaries.sumOf { it.receiptsTotal }

    var showDatePicker by remember { mutableStateOf(false) }
    val expandedYardIds = remember { mutableStateMapOf<Long, Boolean>() }

    val subtitle = if (uiState.isManager) {
        "${user.roleArabicLabel} • ${user.fullName} • كل الساحات (${summaries.size} ساحة)"
    } else {
        val yardName = uiState.assignedYard?.name ?: "غير مخصصة"
        "${user.fullName} • مصاريفك فقط ($yardName)"
    }

    val buildPdfRequest: () -> UnifiedPdfReportRequest = {
        val yardLabel = if (uiState.isManager) {
            uiState.yards.firstOrNull { it.id == filters.selectedYardId }?.name ?: "كل الساحات"
        } else {
            uiState.assignedYard?.name ?: "الساحة المخصصة"
        }
        val dateLabel = when {
            filters.exactDateMillis != null -> FormatUtils.formatShortDate(filters.exactDateMillis)
            filters.dateFilter == DateFilter.TODAY -> FormatUtils.todayLabel()
            filters.dateFilter == DateFilter.MONTH -> "هذا الشهر"
            else -> "كل التواريخ"
        }
        val auditLabel = when (filters.auditFilter) {
            AuditFilter.ALL -> "كل حالات التدقيق"
            AuditFilter.AUDITED -> "مدقق فقط"
            AuditFilter.PENDING -> "غير مدقق فقط"
        }
        UnifiedPdfReportRequest(
            title = if (uiState.isManager) {
                "المصاريف الموحدة لكل ساحة (الكل)"
            } else {
                "مجموع مصاريف الموظف (${user.fullName})"
            },
            filterSummary = "$yardLabel • $dateLabel • $auditLabel",
            printedByName = user.displayNameWithRole,
            summaries = summaries.map { s ->
                UnifiedYardPdfSummaryRow(
                    yardName = s.yardName,
                    benzineTotal = s.benzineTotal,
                    gasOilTotal = s.gasOilTotal,
                    foodTotal = s.foodTotal,
                    repairTotal = s.repairTotal,
                    receiptsTotal = s.receiptsTotal,
                    grandTotal = s.grandTotal,
                    auditedCount = s.auditedCount,
                    pendingCount = s.pendingCount,
                )
            },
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
                .widthIn(max = 650.dp),
        ) {
            ScreenTopBar(
                title = if (uiState.isManager) "المصاريف الموحدة للساحات" else "مجموع مصاريفي بالتفاصيل",
                subtitle = subtitle,
                onBack = onBack,
                trailing = {
                    PillBadge(
                        text = "${summaries.sumOf { it.expenses.size }} سجل",
                        leadingIcon = Icons.Rounded.Assessment,
                    )
                },
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Overall Grand Total + 4-Category Combined Strip
                item {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("unified_grand_total_card"),
                        shape = RoundedCornerShape(20.dp),
                        color = Color.Transparent,
                        shadowElevation = 2.dp,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.86f),
                                        ),
                                    ),
                                )
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column {
                                    Text(
                                        text = if (uiState.isManager) {
                                            "مجموع المصاريف الموحد (الكل)"
                                        } else {
                                            "مجموع مصاريفك فقط"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = FormatUtils.formatIqd(grandTotalAll),
                                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f),
                                ) {
                                    Text(
                                        text = "بانزين+كاز+طعام+تصليح+وصولات",
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                HeroCategoryMini(
                                    label = "بانزين",
                                    amountIqd = grandBenzine,
                                    modifier = Modifier.weight(1f),
                                )
                                HeroCategoryMini(
                                    label = "كاز",
                                    amountIqd = grandGasOil,
                                    modifier = Modifier.weight(1f),
                                )
                                HeroCategoryMini(
                                    label = "أكل وشرب",
                                    amountIqd = grandFood,
                                    modifier = Modifier.weight(1f),
                                )
                                HeroCategoryMini(
                                    label = "تصليح",
                                    amountIqd = grandRepair,
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            HeroCategoryMini(
                                label = "مجموع الوصولات",
                                amountIqd = grandReceipts,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("unified_hero_receipts_total"),
                            )
                        }
                    }
                }

                // Filters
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
                                UnifiedFilterDropdown(
                                    label = selectedYardLabel,
                                    options = listOf<Pair<String, Long?>>(stringResource(R.string.all_yards) to null) +
                                        uiState.yards.map { it.name to it.id },
                                    onSelect = onYardFilterChange,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("unified_yard_filter"),
                                )
                            }

                            val dateLabel = when {
                                filters.exactDateMillis != null -> FormatUtils.formatShortDate(filters.exactDateMillis)
                                filters.dateFilter == DateFilter.TODAY -> FormatUtils.todayLabel()
                                filters.dateFilter == DateFilter.MONTH -> stringResource(R.string.filter_month)
                                else -> "كل التواريخ"
                            }
                            UnifiedFilterDropdown(
                                label = dateLabel,
                                options = listOf(
                                    "كل التواريخ" to DateFilter.ALL,
                                    FormatUtils.todayLabel() to DateFilter.TODAY,
                                    stringResource(R.string.filter_month) to DateFilter.MONTH,
                                ),
                                onSelect = onDateFilterChange,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("unified_date_filter"),
                            )

                            Surface(
                                modifier = Modifier
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { showDatePicker = true }
                                    .testTag("unified_exact_date_button"),
                                shape = RoundedCornerShape(14.dp),
                                color = if (filters.exactDateMillis != null) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (filters.exactDateMillis != null) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CalendarMonth,
                                        contentDescription = "اختر تاريخ محدد",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(19.dp),
                                    )
                                    Text(
                                        text = "تاريخ",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }

                        val auditLabel = "التدقيق: ${filters.auditFilter.arabicLabel}"
                        UnifiedFilterDropdown(
                            label = auditLabel,
                            options = AuditFilter.entries.map { it.arabicLabel to it },
                            onSelect = onAuditFilterChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("unified_audit_filter"),
                        )

                        if (filters.exactDateMillis != null) {
                            Surface(
                                modifier = Modifier
                                    .height(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onExactDateChange(null) },
                                color = Color.Transparent,
                            ) {
                                Box(contentAlignment = Alignment.CenterStart) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(
                                                text = "عرض يوم: ${FormatUtils.formatShortDate(filters.exactDateMillis)}",
                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "إلغاء تحديد التاريخ",
                                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.size(15.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // PDF Print & Share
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
                                    val ok = ExpensePdfExporter.printUnifiedReport(context, buildPdfRequest())
                                    if (!ok) {
                                        Toast.makeText(context, "خدمة الطباعة غير متوفرة على هذا الجهاز", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .testTag("print_unified_pdf_button"),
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
                                    contentDescription = "طباعة التقرير الموحد PDF",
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
                                    ExpensePdfExporter.shareUnifiedReportPdf(context, buildPdfRequest())
                                        .onFailure {
                                            Toast.makeText(context, "تعذر إنشاء ملف PDF للمشاركة", Toast.LENGTH_SHORT).show()
                                        }
                                }
                                .testTag("share_unified_pdf_button"),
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

                // Per-Yard Detailed Cards
                if (summaries.isEmpty()) {
                    item {
                        EmptyStateCard(
                            icon = Icons.Rounded.Warehouse,
                            title = "لا توجد ساحات مطابقة",
                            subtitle = "غيّر خيارات التصفية لعرض المصاريف الموحدة للساحات.",
                        )
                    }
                } else {
                    items(summaries, key = { "${it.yardId}_${it.isDeletedYard}" }) { summary ->
                        val isExpanded = expandedYardIds[summary.yardId] ?: (summaries.size == 1)
                        YardUnifiedCard(
                            summary = summary,
                            isManager = uiState.isManager,
                            isExpanded = isExpanded,
                            onToggleExpand = { expandedYardIds[summary.yardId] = !isExpanded },
                            onToggleAudit = onToggleAudit,
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = filters.exactDateMillis ?: System.currentTimeMillis(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        onExactDateChange(datePickerState.selectedDateMillis)
                        showDatePicker = false
                    },
                ) {
                    Text(stringResource(R.string.confirm_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.cancel_action))
                }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

@Composable
private fun HeroCategoryMini(
    label: String,
    amountIqd: Long,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = FormatUtils.formatNumber(amountIqd),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun YardUnifiedCard(
    summary: YardUnifiedSummary,
    isManager: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleAudit: (ExpenseEntity) -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("unified_yard_card_${summary.yardId}"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Card Header: Yard Name + Grand Total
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
                        text = summary.yardName,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${summary.expenses.size} سجل • مدقق: ${summary.auditedCount} • غير مدقق: ${summary.pendingCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "المجموع",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = FormatUtils.formatIqd(summary.grandTotal),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // 2x2 Category Breakdown Grid (بانزين، كاز، أكل وشرب، تصليح)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CategoryBreakdownTile(
                        title = "بانزين",
                        amountIqd = summary.benzineTotal,
                        icon = Icons.Rounded.LocalGasStation,
                        modifier = Modifier.weight(1f),
                    )
                    CategoryBreakdownTile(
                        title = "كاز",
                        amountIqd = summary.gasOilTotal,
                        icon = Icons.Rounded.OilBarrel,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CategoryBreakdownTile(
                        title = "أكل وشرب",
                        amountIqd = summary.foodTotal,
                        icon = Icons.Rounded.Restaurant,
                        modifier = Modifier.weight(1f),
                    )
                    CategoryBreakdownTile(
                        title = "تصليح",
                        amountIqd = summary.repairTotal,
                        icon = Icons.Rounded.Build,
                        modifier = Modifier.weight(1f),
                    )
                }
                CategoryBreakdownTile(
                    title = "مجموع الوصولات",
                    amountIqd = summary.receiptsTotal,
                    icon = Icons.Rounded.ReceiptLong,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("unified_yard_receipts_tile_${summary.yardId}"),
                )
            }

            // Compact Received vs Net Balance Strip for this yard
            if (summary.receivedTotal > 0L) {
                val isNegative = summary.netBalanceIqd < 0L
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = if (isNegative) DeletePillBackground else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "المستلم للساحة: ${FormatUtils.formatIqd(summary.receivedTotal)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isNegative) DeletePillText else MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = "المتبقي: ${FormatUtils.formatIqd(summary.netBalanceIqd)}",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (isNegative) DeletePillText else MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // Expand/Collapse Detailed Records Button
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onToggleExpand)
                    .testTag("toggle_yard_details_${summary.yardId}"),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (isExpanded) {
                            "إخفاء التفاصيل (${summary.expenses.size})"
                        } else {
                            "عرض التفاصيل الكاملة (${summary.expenses.size} مصروف)"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // Detailed Expense List inside this Yard
            AnimatedVisibility(visible = isExpanded) {
                if (summary.expenses.isEmpty()) {
                    Text(
                        text = "لا توجد مصاريف مسجلة في هذه الساحة ضمن التصفية الحالية.",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        summary.expenses.forEachIndexed { idx, expense ->
                            if (idx > 0) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            UnifiedExpenseDetailRow(
                                expense = expense,
                                isManager = isManager,
                                onToggleAudit = { onToggleAudit(expense) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryBreakdownTile(
    title: String,
    amountIqd: Long,
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    text = FormatUtils.formatIqd(amountIqd),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun UnifiedExpenseDetailRow(
    expense: ExpenseEntity,
    isManager: Boolean,
    onToggleAudit: () -> Unit,
) {
    val category = ExpenseCategory.fromKey(expense.category)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = category.icon(),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = category.arabicLabel,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${expense.userNameSnapshot} • ${FormatUtils.formatExpenseTimestamp(expense.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = FormatUtils.formatIqd(expense.amountIqd),
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (expense.note.isNotBlank()) {
            Text(
                text = expense.note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                modifier = Modifier.padding(start = 26.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            AuditStatusChip(
                isAudited = expense.isAudited,
                auditedByName = expense.auditedByName,
                auditedAt = expense.auditedAt,
                canToggle = isManager,
                onToggle = onToggleAudit,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag("unified_audit_toggle_${expense.id}"),
            )
        }
    }
}

@Composable
private fun <T> UnifiedFilterDropdown(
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
