package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AuditFilter
import com.example.data.local.DateFilter
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.ui.YardExpensesUiState
import com.example.ui.components.EditExpenseDialog
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.PillBadge
import com.example.ui.components.ScreenTopBar
import com.example.ui.components.icon
import com.example.ui.components.tableTitle
import com.example.ui.components.tableTotalPrefix
import com.example.ui.theme.DeletePillBackground
import com.example.ui.theme.DeletePillText
import com.example.ui.theme.EditChipBg
import com.example.ui.theme.EditChipText
import com.example.ui.theme.PendingAuditBg
import com.example.ui.theme.PendingAuditText
import com.example.util.ExpensePdfExporter
import com.example.util.FormatUtils
import com.example.util.PdfReportRequest
import androidx.compose.material.icons.rounded.HourglassEmpty

private val ColDateWidth = 112.dp
private val ColYardWidth = 116.dp
private val ColTypeWidth = 104.dp
private val ColAmountWidth = 116.dp
private val ColNoteWidth = 158.dp
private val ColWorkerWidth = 106.dp
private val ColAuditWidth = 154.dp
private val ColActionWidth = 76.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryTableScreen(
    uiState: YardExpensesUiState,
    onBack: () -> Unit,
    onYardFilterChange: (Long?) -> Unit,
    onDateFilterChange: (DateFilter) -> Unit,
    onExactDateChange: (Long?) -> Unit,
    onAuditFilterChange: (AuditFilter) -> Unit,
    onToggleAudit: (ExpenseEntity) -> Unit,
    onEditExpense: (expenseId: Long, category: ExpenseCategory, amountText: String, note: String) -> Unit,
    onDeleteExpense: (ExpenseEntity) -> Unit,
    onEditExpenseWithYard: ((expenseId: Long, category: ExpenseCategory, amountText: String, note: String, yardId: Long?) -> Unit)? = null,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val user = uiState.currentUser ?: return
    val category = uiState.activeTableCategory
    val filters = uiState.categoryTableFilters
    val rows = uiState.filteredCategoryTableExpenses
    val categoryTotal = rows.sumOf { it.amountIqd }

    val buildPdfRequest: () -> PdfReportRequest = {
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
        PdfReportRequest(
            title = category.tableTitle(),
            totalLabel = category.tableTotalPrefix(),
            filterSummary = "$yardLabel • $dateLabel • $auditLabel",
            printedByName = user.displayNameWithRole,
            expenses = rows,
            fileSlug = category.name.lowercase(),
        )
    }

    var showDatePicker by remember { mutableStateOf(false) }
    var editingExpense by remember { mutableStateOf<ExpenseEntity?>(null) }
    var deletingExpense by remember { mutableStateOf<ExpenseEntity?>(null) }

    val subtitle = if (uiState.isManager) {
        "${user.fullName} (${user.roleArabicLabel}) • كل الساحات والموظفين (${rows.size} سجل)"
    } else {
        val yardName = uiState.assignedYard?.name ?: "غير مخصصة"
        "${user.fullName} • مصاريفك فقط — $yardName (${rows.size} سجل)"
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
                .widthIn(max = 900.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            ScreenTopBar(
                title = category.tableTitle(),
                subtitle = subtitle,
                onBack = onBack,
                trailing = {
                    PillBadge(
                        text = "حفظ دائم",
                        leadingIcon = Icons.Rounded.CheckCircle,
                    )
                },
            )

            // Grand Total Hero Card for this Expense Category
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("category_table_total_card"),
                shape = RoundedCornerShape(20.dp),
                color = Color.Transparent,
                shadowElevation = 2.dp,
            ) {
                Box(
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
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = category.icon(),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${category.tableTotalPrefix()}:",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.92f),
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = FormatUtils.formatIqd(categoryTotal),
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Filter Controls Row: Yard (Manager) + Date Range + Exact Date Picker
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (uiState.isManager) {
                        val selectedYardLabel = uiState.yards
                            .firstOrNull { it.id == filters.selectedYardId }?.name
                            ?: stringResource(R.string.all_yards)
                        TableFilterDropdown(
                            label = selectedYardLabel,
                            options = listOf<Pair<String, Long?>>(stringResource(R.string.all_yards) to null) +
                                uiState.yards.map { it.name to it.id },
                            onSelect = onYardFilterChange,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("table_yard_filter"),
                        )
                    }

                    val dateLabel = when {
                        filters.exactDateMillis != null -> FormatUtils.formatShortDate(filters.exactDateMillis)
                        filters.dateFilter == DateFilter.TODAY -> FormatUtils.todayLabel()
                        filters.dateFilter == DateFilter.MONTH -> stringResource(R.string.filter_month)
                        else -> "كل التواريخ"
                    }
                    TableFilterDropdown(
                        label = dateLabel,
                        options = listOf(
                            "كل التواريخ" to DateFilter.ALL,
                            FormatUtils.todayLabel() to DateFilter.TODAY,
                            stringResource(R.string.filter_month) to DateFilter.MONTH,
                        ),
                        onSelect = onDateFilterChange,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("table_date_filter"),
                    )

                    Surface(
                        modifier = Modifier
                            .height(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { showDatePicker = true }
                            .testTag("table_exact_date_button"),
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

                val auditFilterLabel = "التدقيق: ${filters.auditFilter.arabicLabel}"
                TableFilterDropdown(
                    label = auditFilterLabel,
                    options = AuditFilter.entries.map { it.arabicLabel to it },
                    onSelect = onAuditFilterChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("table_audit_filter"),
                )

                if (filters.exactDateMillis != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onExactDateChange(null) },
                            color = Color.Transparent,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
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

            Spacer(modifier = Modifier.height(10.dp))

            // PDF Print & Share Action Bar (works with all Wi-Fi, Bluetooth, USB & PDF printers)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            val ok = ExpensePdfExporter.printReport(context, buildPdfRequest())
                            if (!ok) {
                                Toast.makeText(context, "خدمة الطباعة غير متوفرة على هذا الجهاز", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .testTag("print_category_pdf_button"),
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
                            ExpensePdfExporter.shareReportPdf(context, buildPdfRequest())
                                .onFailure {
                                    Toast.makeText(context, "تعذر إنشاء ملف PDF للمشاركة", Toast.LENGTH_SHORT).show()
                                }
                        }
                        .testTag("share_category_pdf_button"),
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

            Spacer(modifier = Modifier.height(10.dp))

            // Horizontal Scroll Hint
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Swipe,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "اسحب الجدول جانبياً لعرض جميع الأعمدة",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "${rows.size} سجل",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (rows.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Rounded.TableChart,
                    title = "لا توجد سجلات في ${category.tableTitle()}",
                    subtitle = "عند حفظ أي مصروف من نوع «${category.arabicLabel}» سيظهر فوراً في هذا الجدول ويبقى محفوظاً بشكل دائم.",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            } else {
                val hScrollState = rememberScrollState()
                val headerBg = MaterialTheme.colorScheme.primary
                val headerText = MaterialTheme.colorScheme.onPrimary
                val rowEvenBg = MaterialTheme.colorScheme.surface
                val rowOddBg = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f)
                val dividerColor = MaterialTheme.colorScheme.outlineVariant

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .testTag("category_data_table"),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shadowElevation = 1.dp,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(hScrollState),
                    ) {
                        // Table Header Row (EXACT 6 columns + Manager-only Delete column)
                        Row(
                            modifier = Modifier
                                .background(headerBg)
                                .height(50.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TableHeaderCell("التاريخ والوقت", ColDateWidth, headerText)
                            HeaderDivider(headerText)
                            TableHeaderCell("اسم الساحة", ColYardWidth, headerText)
                            HeaderDivider(headerText)
                            TableHeaderCell("نوع المصروف", ColTypeWidth, headerText)
                            HeaderDivider(headerText)
                            TableHeaderCell("المبلغ (د.ع)", ColAmountWidth, headerText)
                            HeaderDivider(headerText)
                            TableHeaderCell("التفاصيل / الملاحظة", ColNoteWidth, headerText)
                            HeaderDivider(headerText)
                            TableHeaderCell("اسم العامل", ColWorkerWidth, headerText)
                            HeaderDivider(headerText)
                            TableHeaderCell("التدقيق", ColAuditWidth, headerText)
                            HeaderDivider(headerText)
                            TableHeaderCell("تعديل", ColActionWidth, headerText)
                            HeaderDivider(headerText)
                            TableHeaderCell("حذف", ColActionWidth, headerText)
                        }

                        // Data Rows
                        rows.forEachIndexed { index, expense ->
                            val rowBg = if (index % 2 == 0) rowEvenBg else rowOddBg
                            val expenseCategory = ExpenseCategory.fromKey(expense.category)

                            Row(
                                modifier = Modifier
                                    .background(rowBg)
                                    .height(72.dp)
                                    .testTag("table_row_${expense.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TableDataCell(
                                    text = FormatUtils.formatTableDateTime(expense.createdAt),
                                    width = ColDateWidth,
                                )
                                CellVerticalDivider(dividerColor)
                                TableDataCell(
                                    text = expense.yardNameSnapshot,
                                    width = ColYardWidth,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                CellVerticalDivider(dividerColor)
                                TableDataCell(
                                    text = expenseCategory.arabicLabel,
                                    width = ColTypeWidth,
                                )
                                CellVerticalDivider(dividerColor)
                                TableDataCell(
                                    text = FormatUtils.formatIqd(expense.amountIqd),
                                    width = ColAmountWidth,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                                CellVerticalDivider(dividerColor)
                                TableDataCell(
                                    text = expense.note.ifBlank { "—" },
                                    width = ColNoteWidth,
                                    color = if (expense.note.isBlank()) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                CellVerticalDivider(dividerColor)
                                TableDataCell(
                                    text = expense.userNameSnapshot,
                                    width = ColWorkerWidth,
                                    fontWeight = FontWeight.Medium,
                                )
                                // Audit column: both Managers can toggle; Yard sees read-only badge + auditor name & time
                                CellVerticalDivider(dividerColor)
                                Column(
                                    modifier = Modifier
                                        .width(ColAuditWidth)
                                        .padding(horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    val auditBg = if (expense.isAudited) EditChipBg else PendingAuditBg
                                    val auditFg = if (expense.isAudited) EditChipText else PendingAuditText
                                    val auditIcon = if (expense.isAudited) Icons.Rounded.CheckCircle else Icons.Rounded.HourglassEmpty
                                    val auditText = if (expense.isAudited) "مدقق ✓" else if (uiState.isManager) "تأكيد مدقق" else "بانتظار التدقيق"
                                    val auditMeta = if (expense.isAudited) {
                                        buildList {
                                            expense.auditedByName?.takeIf { it.isNotBlank() }?.let { add(it) }
                                            expense.auditedAt?.takeIf { it > 0L }?.let {
                                                add(FormatUtils.formatTableDateTime(it).replace("\n", " "))
                                            }
                                        }.joinToString(" • ")
                                    } else {
                                        ""
                                    }
                                    if (uiState.isManager) {
                                        Surface(
                                            modifier = Modifier
                                                .height(48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { onToggleAudit(expense) }
                                                .testTag("table_audit_toggle_${expense.id}"),
                                            color = Color.Transparent,
                                            shape = RoundedCornerShape(10.dp),
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Row(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(50))
                                                        .background(auditBg)
                                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                ) {
                                                    Icon(
                                                        imageVector = auditIcon,
                                                        contentDescription = if (expense.isAudited) "إلغاء التدقيق" else "تدقيق المصروف",
                                                        tint = auditFg,
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                    Text(
                                                        text = auditText,
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                        color = auditFg,
                                                        maxLines = 1,
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(auditBg)
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Icon(
                                                imageVector = auditIcon,
                                                contentDescription = if (expense.isAudited) "مدقق" else "بانتظار التدقيق",
                                                tint = auditFg,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = auditText,
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                                color = auditFg,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                    if (auditMeta.isNotEmpty()) {
                                        Text(
                                            text = auditMeta,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                // Edit & Delete available for Manager on all expenses and Yard on its own yard
                                CellVerticalDivider(dividerColor)
                                val canModify = uiState.isManager || expense.yardId == user.assignedYardId
                                Box(
                                    modifier = Modifier.width(ColActionWidth),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (canModify) {
                                        IconButton(
                                            onClick = { editingExpense = expense },
                                            modifier = Modifier.testTag("table_edit_expense_${expense.id}"),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(EditChipBg),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Edit,
                                                    contentDescription = "تعديل المصروف",
                                                    tint = EditChipText,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                                CellVerticalDivider(dividerColor)
                                Box(
                                    modifier = Modifier.width(ColActionWidth),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (canModify) {
                                        IconButton(
                                            onClick = { deletingExpense = expense },
                                            modifier = Modifier.testTag("table_delete_expense_${expense.id}"),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(34.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(DeletePillBackground),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "حذف المصروف",
                                                    tint = DeletePillText,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            if (index < rows.lastIndex) {
                                HorizontalDivider(thickness = 1.dp, color = dividerColor)
                            }
                        }

                        // Table Totals Footer Row
                        HorizontalDivider(thickness = 1.5.dp, color = MaterialTheme.colorScheme.primary)
                        Row(
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f))
                                .height(48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(ColDateWidth + ColYardWidth + ColTypeWidth + 2.dp)
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                Text(
                                    text = "${category.tableTotalPrefix()} (${rows.size} سجل):",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            CellVerticalDivider(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                            TableDataCell(
                                text = FormatUtils.formatIqd(categoryTotal),
                                width = ColAmountWidth,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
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

    editingExpense?.let { expense ->
        EditExpenseDialog(
            expense = expense,
            onDismiss = { editingExpense = null },
            onSave = { newCat, newAmountText, newNote ->
                onEditExpense(expense.id, newCat, newAmountText, newNote)
                editingExpense = null
            },
            availableYardsForManager = if (uiState.isManager) uiState.yards else emptyList(),
            onSaveWithYard = if (uiState.isManager && onEditExpenseWithYard != null) {
                { newCat, newAmountText, newNote, yardId ->
                    onEditExpenseWithYard(expense.id, newCat, newAmountText, newNote, yardId)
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
                    modifier = Modifier.testTag("confirm_table_delete_expense"),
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
private fun TableHeaderCell(
    title: String,
    width: Dp,
    textColor: Color,
) {
    Box(
        modifier = Modifier
            .width(width)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = textColor,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HeaderDivider(color: Color) {
    VerticalDivider(
        modifier = Modifier.height(28.dp),
        thickness = 1.dp,
        color = color.copy(alpha = 0.25f),
    )
}

@Composable
private fun CellVerticalDivider(color: Color) {
    VerticalDivider(
        modifier = Modifier.height(48.dp),
        thickness = 1.dp,
        color = color,
    )
}

@Composable
private fun TableDataCell(
    text: String,
    width: Dp,
    color: Color = MaterialTheme.colorScheme.onSurface,
    fontWeight: FontWeight = FontWeight.Normal,
) {
    Box(
        modifier = Modifier
            .width(width)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = fontWeight),
            color = color,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun <T> TableFilterDropdown(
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
