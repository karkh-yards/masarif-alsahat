package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.ReceivedAmountEntity
import com.example.data.local.ReceivedSource
import java.io.File
import java.io.FileOutputStream

data class PdfReportRequest(
    val title: String,
    val totalLabel: String,
    val filterSummary: String,
    val printedByName: String,
    val expenses: List<ExpenseEntity>,
    val yardBreakdown: List<Pair<String, Long>> = emptyList(),
    val fileSlug: String = "expenses_report",
)

data class ReceivedPdfReportRequest(
    val title: String = "تقرير المبالغ المستلمة (الوارد)",
    val totalLabel: String = "مجموع المبالغ المستلمة",
    val filterSummary: String,
    val printedByName: String,
    val items: List<ReceivedAmountEntity>,
    val exchangeTotal: Long,
    val managerTotal: Long,
    val otherTotal: Long = 0L,
    val netBalanceIqd: Long,
    val fileSlug: String = "received_amounts_report",
)

data class UnifiedYardPdfSummaryRow(
    val yardName: String,
    val benzineTotal: Long,
    val gasOilTotal: Long,
    val foodTotal: Long,
    val repairTotal: Long,
    val receiptsTotal: Long = 0L,
    val grandTotal: Long,
    val auditedCount: Int,
    val pendingCount: Int,
)

data class UnifiedPdfReportRequest(
    val title: String = "التقرير الموحد لمصاريف الساحات",
    val filterSummary: String,
    val printedByName: String,
    val summaries: List<UnifiedYardPdfSummaryRow>,
    val fileSlug: String = "unified_yards_report",
)

object ExpensePdfExporter {

    // A4 Landscape in PDF points (1/72 inch) — ideal for the 7-column Arabic RTL reports
    private const val PAGE_WIDTH_PT = 842
    private const val PAGE_HEIGHT_PT = 595
    private const val MARGIN_X = 28f
    private const val MARGIN_TOP = 24f
    private const val MARGIN_BOTTOM = 28f
    private const val TABLE_HEADER_HEIGHT = 28f
    private const val ROW_MIN_HEIGHT = 28f
    private const val FOOTER_RESERVED = 22f

    private val EMERALD = Color.rgb(0, 107, 46)
    private val MINT_BG = Color.rgb(232, 246, 234)
    private val ZEBRA_BG = Color.rgb(245, 250, 245)
    private val BORDER_COLOR = Color.rgb(200, 218, 200)
    private val TEXT_DARK = Color.rgb(18, 28, 20)
    private val TEXT_MUTED = Color.rgb(83, 102, 86)
    private val AMBER_TEXT = Color.rgb(138, 83, 0)

    // Right-to-left column widths summing to (PAGE_WIDTH_PT - 2 * MARGIN_X) = 786f
    private data class ColumnSpec(val title: String, val width: Float)

    private data class InternalPdfSpec(
        val title: String,
        val totalLabel: String,
        val filterSummary: String,
        val printedByName: String,
        val fileSlug: String,
        val columns: List<ColumnSpec>,
        val rows: List<List<String>>,
        val totalAmount: Long,
        val auditedCount: Int,
        val pendingCount: Int,
        val breakdownLine: String?,
        val emptyMessage: String,
        val boldColumnIndex: Int = 1,
        val amountColumnIndex: Int = 3,
    )

    private val expenseColumns = listOf(
        ColumnSpec("التاريخ والوقت", 104f),
        ColumnSpec("اسم الساحة", 104f),
        ColumnSpec("نوع المصروف", 86f),
        ColumnSpec("المبلغ (د.ع)", 100f),
        ColumnSpec("التفاصيل / الملاحظة", 204f),
        ColumnSpec("اسم العامل", 96f),
        ColumnSpec("التدقيق", 92f),
    )

    private val receivedColumns = listOf(
        ColumnSpec("التاريخ والوقت", 112f),
        ColumnSpec("اسم الساحة", 112f),
        ColumnSpec("الجهة (المصدر)", 116f),
        ColumnSpec("المبلغ (د.ع)", 108f),
        ColumnSpec("التفاصيل / الملاحظة", 158f),
        ColumnSpec("المسجل", 90f),
        ColumnSpec("التدقيق", 90f),
    )

    private val unifiedColumns = listOf(
        ColumnSpec("اسم الساحة", 110f),
        ColumnSpec("بانزين (د.ع)", 92f),
        ColumnSpec("كاز (د.ع)", 92f),
        ColumnSpec("أكل وشرب (د.ع)", 92f),
        ColumnSpec("تصليح (د.ع)", 92f),
        ColumnSpec("وصولات (د.ع)", 96f),
        ColumnSpec("المجموع الكلي (د.ع)", 114f),
        ColumnSpec("التدقيق", 98f),
    )

    /**
     * Opens the native Android Print Manager supporting Wi-Fi, Bluetooth, USB, Mopria printers,
     * and "Save as PDF".
     */
    fun printReport(context: Context, request: PdfReportRequest): Boolean {
        return printSpec(context, request.toSpec())
    }

    fun printReceivedReport(context: Context, request: ReceivedPdfReportRequest): Boolean {
        return printSpec(context, request.toSpec())
    }

    fun printUnifiedReport(context: Context, request: UnifiedPdfReportRequest): Boolean {
        return printSpec(context, request.toSpec())
    }

    private fun printSpec(context: Context, spec: InternalPdfSpec): Boolean {
        val printManager = context.getSystemService(PrintManager::class.java) ?: return false
        val jobName = "مصاريف الساحات - ${spec.title}"
        val adapter = GenericPrintDocumentAdapter(context.applicationContext, spec)
        val attributes = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4.asLandscape())
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
            .build()
        printManager.print(jobName, adapter, attributes)
        return true
    }

    /**
     * Writes a formatted multi-page PDF to app cache and opens the system share sheet.
     */
    fun shareReportPdf(context: Context, request: PdfReportRequest): Result<Unit> {
        return shareSpecPdf(context, request.toSpec())
    }

    fun shareReceivedReportPdf(context: Context, request: ReceivedPdfReportRequest): Result<Unit> {
        return shareSpecPdf(context, request.toSpec())
    }

    fun shareUnifiedReportPdf(context: Context, request: UnifiedPdfReportRequest): Result<Unit> {
        return shareSpecPdf(context, request.toSpec())
    }

    private fun shareSpecPdf(context: Context, spec: InternalPdfSpec): Result<Unit> {
        return runCatching {
            val reportsDir = File(context.cacheDir, "reports").apply { mkdirs() }
            reportsDir.listFiles()?.filter { it.extension.equals("pdf", ignoreCase = true) }?.forEach {
                if (System.currentTimeMillis() - it.lastModified() > 24 * 60 * 60 * 1000L) {
                    it.delete()
                }
            }
            val safeSlug = spec.fileSlug.replace(Regex("[^a-zA-Z0-9_]"), "_")
            val file = File(reportsDir, "${safeSlug}_${System.currentTimeMillis()}.pdf")
            val pdf = buildPdfDocument(context, spec)
            try {
                FileOutputStream(file).use { out ->
                    pdf.writeTo(out)
                }
            } finally {
                pdf.close()
            }

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "مصاريف الساحات - ${spec.title}")
                putExtra(Intent.EXTRA_TEXT, "${spec.totalLabel}: ${FormatUtils.formatIqd(spec.totalAmount)}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(shareIntent, "مشاركة ملف PDF"),
            )
        }
    }

    private fun PdfReportRequest.toSpec(): InternalPdfSpec {
        val breakdownText = if (yardBreakdown.isNotEmpty()) {
            yardBreakdown.joinToString("   |   ") { (name, sum) ->
                "$name: ${FormatUtils.formatIqd(sum)}"
            }
        } else {
            null
        }
        return InternalPdfSpec(
            title = title,
            totalLabel = totalLabel,
            filterSummary = filterSummary,
            printedByName = printedByName,
            fileSlug = fileSlug,
            columns = expenseColumns,
            rows = expenses.map { expense ->
                val auditLabel = if (expense.isAudited) {
                    val auditor = expense.auditedByName?.takeIf { it.isNotBlank() }
                    val timeText = expense.auditedAt?.takeIf { it > 0L }?.let {
                        FormatUtils.formatTableDateTime(it).replace("\n", " ")
                    }
                    buildList {
                        add("مدقق ✓")
                        if (auditor != null) add(auditor)
                        if (timeText != null) add(timeText)
                    }.joinToString("\n")
                } else {
                    "غير مدقق"
                }
                listOf(
                    FormatUtils.formatTableDateTime(expense.createdAt).replace("\n", " • "),
                    expense.yardNameSnapshot,
                    ExpenseCategory.fromKey(expense.category).arabicLabel,
                    FormatUtils.formatIqd(expense.amountIqd),
                    expense.note.ifBlank { "—" },
                    expense.userNameSnapshot,
                    auditLabel,
                )
            },
            totalAmount = expenses.sumOf { it.amountIqd },
            auditedCount = expenses.count { it.isAudited },
            pendingCount = expenses.count { !it.isAudited },
            breakdownLine = breakdownText,
            emptyMessage = "لا توجد مصاريف مسجلة ضمن التصفية الحالية",
        )
    }

    private fun ReceivedPdfReportRequest.toSpec(): InternalPdfSpec {
        val summaryLine =
            "البورصة: ${FormatUtils.formatIqd(exchangeTotal)}   |   " +
                "المدير: ${FormatUtils.formatIqd(managerTotal)}   |   " +
                "أخرى: ${FormatUtils.formatIqd(otherTotal)}   |   " +
                "الصافي: ${FormatUtils.formatIqd(netBalanceIqd)}"
        return InternalPdfSpec(
            title = title,
            totalLabel = totalLabel,
            filterSummary = filterSummary,
            printedByName = printedByName,
            fileSlug = fileSlug,
            columns = receivedColumns,
            rows = items.map { entry ->
                val auditLabel = if (entry.isAudited) {
                    val auditor = entry.auditedByName?.takeIf { it.isNotBlank() }
                    val timeText = entry.auditedAt?.takeIf { it > 0L }?.let {
                        FormatUtils.formatTableDateTime(it).replace("\n", " ")
                    }
                    buildList {
                        add("مدقق ✓")
                        if (auditor != null) add(auditor)
                        if (timeText != null) add(timeText)
                    }.joinToString("\n")
                } else {
                    "غير مدقق"
                }
                listOf(
                    FormatUtils.formatTableDateTime(entry.createdAt).replace("\n", " • "),
                    entry.yardNameSnapshot,
                    entry.effectiveSourceLabel,
                    FormatUtils.formatIqd(entry.amountIqd),
                    entry.note.ifBlank { "—" },
                    entry.userNameSnapshot,
                    auditLabel,
                )
            },
            totalAmount = items.sumOf { it.amountIqd },
            auditedCount = items.count { it.isAudited },
            pendingCount = items.count { !it.isAudited },
            breakdownLine = summaryLine,
            emptyMessage = "لا توجد مبالغ مستلمة ضمن التصفية الحالية",
        )
    }

    private fun UnifiedPdfReportRequest.toSpec(): InternalPdfSpec {
        val totalBenzine = summaries.sumOf { it.benzineTotal }
        val totalGasOil = summaries.sumOf { it.gasOilTotal }
        val totalFood = summaries.sumOf { it.foodTotal }
        val totalRepair = summaries.sumOf { it.repairTotal }
        val totalReceipts = summaries.sumOf { it.receiptsTotal }
        val grandTotal = summaries.sumOf { it.grandTotal }
        val summaryLine =
            "بانزين: ${FormatUtils.formatIqd(totalBenzine)}   |   " +
                "كاز: ${FormatUtils.formatIqd(totalGasOil)}   |   " +
                "أكل وشرب: ${FormatUtils.formatIqd(totalFood)}   |   " +
                "تصليح: ${FormatUtils.formatIqd(totalRepair)}   |   " +
                "وصولات: ${FormatUtils.formatIqd(totalReceipts)}"
        return InternalPdfSpec(
            title = title,
            totalLabel = "المجموع الكلي لجميع الساحات",
            filterSummary = filterSummary,
            printedByName = printedByName,
            fileSlug = fileSlug,
            columns = unifiedColumns,
            rows = summaries.map { row ->
                listOf(
                    row.yardName,
                    FormatUtils.formatIqd(row.benzineTotal),
                    FormatUtils.formatIqd(row.gasOilTotal),
                    FormatUtils.formatIqd(row.foodTotal),
                    FormatUtils.formatIqd(row.repairTotal),
                    FormatUtils.formatIqd(row.receiptsTotal),
                    FormatUtils.formatIqd(row.grandTotal),
                    "مدقق: ${row.auditedCount} / غير: ${row.pendingCount}",
                )
            },
            totalAmount = grandTotal,
            auditedCount = summaries.sumOf { it.auditedCount },
            pendingCount = summaries.sumOf { it.pendingCount },
            breakdownLine = summaryLine,
            emptyMessage = "لا توجد مصاريف ضمن التصفية الحالية",
            boldColumnIndex = 0,
            amountColumnIndex = 6,
        )
    }

    private fun buildPdfDocument(context: Context, spec: InternalPdfSpec): PdfDocument {
        val baseTypeface = ResourcesCompat.getFont(context, R.font.cairo) ?: Typeface.DEFAULT
        val boldTypeface = Typeface.create(baseTypeface, Typeface.BOLD)
        val regularTypeface = Typeface.create(baseTypeface, Typeface.NORMAL)

        val pdf = PdfDocument()
        val columns = spec.columns
        val tableWidth = columns.sumOf { it.width.toDouble() }.toFloat()
        val tableLeft = MARGIN_X
        val tableRight = tableLeft + tableWidth

        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = 9f
            typeface = regularTypeface
        }
        val boldBodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = 9f
            typeface = boldTypeface
        }
        val amountPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = EMERALD
            textSize = 9f
            typeface = boldTypeface
        }
        val pendingAuditPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AMBER_TEXT
            textSize = 8.5f
            typeface = boldTypeface
        }

        data class MeasuredRow(val cells: List<String>, val height: Float)

        val measuredRows = spec.rows.map { cells ->
            var maxCellHeight = ROW_MIN_HEIGHT
            cells.forEachIndexed { idx, value ->
                val colWidth = (columns[idx].width - 10f).toInt().coerceAtLeast(24)
                val layout = StaticLayout.Builder
                    .obtain(value, 0, value.length, bodyPaint, colWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setTextDirection(TextDirectionHeuristics.RTL)
                    .setLineSpacing(1f, 1.05f)
                    .build()
                val h = layout.height + 12f
                if (h > maxCellHeight) maxCellHeight = h
            }
            MeasuredRow(cells, maxCellHeight.coerceAtMost(84f))
        }

        val firstPageHeaderHeight = if (!spec.breakdownLine.isNullOrBlank()) 142f else 112f
        val subsequentPageHeaderHeight = 46f
        val maxY = PAGE_HEIGHT_PT - MARGIN_BOTTOM - FOOTER_RESERVED

        val pages = mutableListOf<List<MeasuredRow>>()
        var remaining = measuredRows
        var pageIndex = 0
        while (true) {
            val startY = MARGIN_TOP + (if (pageIndex == 0) firstPageHeaderHeight else subsequentPageHeaderHeight) + TABLE_HEADER_HEIGHT
            var cursorY = startY
            val currentPageRows = mutableListOf<MeasuredRow>()
            var taken = 0
            for (row in remaining) {
                val reserveFooterRow = if (taken == remaining.lastIndex) 32f else 0f
                if (currentPageRows.isNotEmpty() && cursorY + row.height + reserveFooterRow > maxY) {
                    break
                }
                currentPageRows.add(row)
                cursorY += row.height
                taken++
            }
            pages.add(currentPageRows)
            remaining = remaining.drop(taken)
            if (remaining.isEmpty()) break
            pageIndex++
        }

        val totalPages = pages.size

        pages.forEachIndexed { idx, pageRows ->
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH_PT, PAGE_HEIGHT_PT, idx + 1).create()
            val page = pdf.startPage(pageInfo)
            val canvas = page.canvas

            val isFirstPage = idx == 0
            val isLastPage = idx == totalPages - 1

            var y = MARGIN_TOP
            if (isFirstPage) {
                y = drawFirstPageHeader(canvas, spec, boldTypeface, regularTypeface, tableLeft, tableRight, y)
            } else {
                y = drawSubsequentPageHeader(canvas, spec.title, boldTypeface, tableLeft, tableRight, y)
            }

            y = drawTableHeader(canvas, columns, boldTypeface, tableLeft, tableRight, y)

            if (pageRows.isEmpty()) {
                drawEmptyRow(canvas, spec.emptyMessage, regularTypeface, tableLeft, tableRight, y)
                y += 38f
            } else {
                pageRows.forEachIndexed { rowIdx, row ->
                    val bgColor = if (rowIdx % 2 == 0) Color.WHITE else ZEBRA_BG
                    drawTableRow(
                        canvas = canvas,
                        columns = columns,
                        cells = row.cells,
                        rowHeight = row.height,
                        backgroundColor = bgColor,
                        regularPaint = bodyPaint,
                        boldPaint = boldBodyPaint,
                        amountPaint = amountPaint,
                        pendingAuditPaint = pendingAuditPaint,
                        boldColumnIndex = spec.boldColumnIndex,
                        amountColumnIndex = spec.amountColumnIndex,
                        tableLeft = tableLeft,
                        tableRight = tableRight,
                        topY = y,
                    )
                    y += row.height
                }
            }

            if (isLastPage) {
                drawTotalsFooterRow(
                    canvas = canvas,
                    columns = columns,
                    amountColumnIndex = spec.amountColumnIndex,
                    label = "${spec.totalLabel} (${spec.rows.size} سجل):",
                    amountText = FormatUtils.formatIqd(spec.totalAmount),
                    boldTypeface = boldTypeface,
                    tableLeft = tableLeft,
                    tableRight = tableRight,
                    topY = y,
                )
            }

            drawPageFooter(
                canvas = canvas,
                pageNumber = idx + 1,
                totalPages = totalPages,
                regularTypeface = regularTypeface,
                tableLeft = tableLeft,
                tableRight = tableRight,
            )

            pdf.finishPage(page)
        }

        return pdf
    }

    private fun drawFirstPageHeader(
        canvas: Canvas,
        spec: InternalPdfSpec,
        boldTypeface: Typeface,
        regularTypeface: Typeface,
        left: Float,
        right: Float,
        startY: Float,
    ): Float {
        val barRect = RectF(left, startY, right, startY + 52f)
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = EMERALD }
        canvas.drawRoundRect(barRect, 10f, 10f, barPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            typeface = boldTypeface
            textAlign = Paint.Align.RIGHT
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 255, 255, 255)
            textSize = 10f
            typeface = regularTypeface
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText("مصاريف الساحات — ${spec.title}", right - 16f, startY + 25f, titlePaint)
        val printedAt = FormatUtils.formatTableDateTime(System.currentTimeMillis()).replace("\n", " • ")
        canvas.drawText(
            "التصفية: ${spec.filterSummary}  |  طُبع بواسطة: ${spec.printedByName}  |  تاريخ الطباعة: $printedAt",
            right - 16f,
            startY + 42f,
            subtitlePaint,
        )

        var y = startY + 60f

        val summaryRect = RectF(left, y, right, y + 38f)
        val mintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MINT_BG }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = EMERALD
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawRoundRect(summaryRect, 8f, 8f, mintPaint)
        canvas.drawRoundRect(summaryRect, 8f, 8f, borderPaint)

        val totalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = EMERALD
            textSize = 13.5f
            typeface = boldTypeface
            textAlign = Paint.Align.RIGHT
        }
        val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = 10.5f
            typeface = boldTypeface
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(
            "${spec.totalLabel}: ${FormatUtils.formatIqd(spec.totalAmount)}",
            right - 16f,
            y + 24f,
            totalPaint,
        )
        canvas.drawText(
            "عدد السجلات: ${spec.rows.size}  |  مدقق: ${spec.auditedCount}  |  غير مدقق: ${spec.pendingCount}",
            left + 16f,
            y + 24f,
            countPaint,
        )
        y += 46f

        val breakdownLine = spec.breakdownLine
        if (!breakdownLine.isNullOrBlank()) {
            val breakdownRect = RectF(left, y, right, y + 24f)
            val softPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ZEBRA_BG }
            val softBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = BORDER_COLOR
                style = Paint.Style.STROKE
                strokeWidth = 0.8f
            }
            canvas.drawRoundRect(breakdownRect, 6f, 6f, softPaint)
            canvas.drawRoundRect(breakdownRect, 6f, 6f, softBorder)

            val yardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = TEXT_DARK
                textSize = 9.2f
                typeface = boldTypeface
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(breakdownLine, (left + right) / 2f, y + 16f, yardPaint)
            y += 32f
        } else {
            y += 6f
        }
        return y
    }

    private fun drawSubsequentPageHeader(
        canvas: Canvas,
        title: String,
        boldTypeface: Typeface,
        left: Float,
        right: Float,
        startY: Float,
    ): Float {
        val barRect = RectF(left, startY, right, startY + 34f)
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = EMERALD }
        canvas.drawRoundRect(barRect, 8f, 8f, barPaint)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 13f
            typeface = boldTypeface
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText("مصاريف الساحات — $title (تابع)", right - 14f, startY + 22f, paint)
        return startY + 46f
    }

    private fun drawTableHeader(
        canvas: Canvas,
        columns: List<ColumnSpec>,
        boldTypeface: Typeface,
        left: Float,
        right: Float,
        topY: Float,
    ): Float {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = EMERALD }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 9.5f
            typeface = boldTypeface
            textAlign = Paint.Align.CENTER
        }
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 255, 255, 255)
            strokeWidth = 0.8f
        }

        canvas.drawRect(left, topY, right, topY + TABLE_HEADER_HEIGHT, bgPaint)

        var colRight = right
        columns.forEachIndexed { idx, col ->
            val colLeft = colRight - col.width
            canvas.drawText(col.title, (colLeft + colRight) / 2f, topY + 18f, textPaint)
            if (idx < columns.lastIndex) {
                canvas.drawLine(colLeft, topY + 5f, colLeft, topY + TABLE_HEADER_HEIGHT - 5f, dividerPaint)
            }
            colRight = colLeft
        }
        return topY + TABLE_HEADER_HEIGHT
    }

    private fun drawTableRow(
        canvas: Canvas,
        columns: List<ColumnSpec>,
        cells: List<String>,
        rowHeight: Float,
        backgroundColor: Int,
        regularPaint: TextPaint,
        boldPaint: TextPaint,
        amountPaint: TextPaint,
        pendingAuditPaint: TextPaint,
        boldColumnIndex: Int,
        amountColumnIndex: Int,
        tableLeft: Float,
        tableRight: Float,
        topY: Float,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = backgroundColor }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BORDER_COLOR
            strokeWidth = 0.7f
            style = Paint.Style.STROKE
        }
        canvas.drawRect(tableLeft, topY, tableRight, topY + rowHeight, bgPaint)
        canvas.drawRect(tableLeft, topY, tableRight, topY + rowHeight, borderPaint)

        var colRight = tableRight
        cells.forEachIndexed { idx, text ->
            val colWidth = columns[idx].width
            val colLeft = colRight - colWidth
            val paint = when {
                idx == amountColumnIndex -> amountPaint
                idx == boldColumnIndex -> boldPaint
                idx == cells.lastIndex && text.startsWith("مدقق:") -> regularPaint
                idx == cells.lastIndex -> if (text.startsWith("مدقق")) amountPaint else pendingAuditPaint
                else -> regularPaint
            }
            val layout = StaticLayout.Builder
                .obtain(text, 0, text.length, paint, (colWidth - 10f).toInt().coerceAtLeast(20))
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setTextDirection(TextDirectionHeuristics.RTL)
                .setLineSpacing(1f, 1.05f)
                .build()

            canvas.save()
            val textY = topY + (rowHeight - layout.height) / 2f
            canvas.translate(colLeft + 5f, textY)
            layout.draw(canvas)
            canvas.restore()

            if (idx < cells.lastIndex) {
                canvas.drawLine(colLeft, topY, colLeft, topY + rowHeight, borderPaint)
            }
            colRight = colLeft
        }
    }

    private fun drawEmptyRow(
        canvas: Canvas,
        emptyMessage: String,
        regularTypeface: Typeface,
        tableLeft: Float,
        tableRight: Float,
        topY: Float,
    ) {
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = BORDER_COLOR
            strokeWidth = 0.8f
            style = Paint.Style.STROKE
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 11f
            typeface = regularTypeface
            textAlign = Paint.Align.CENTER
        }
        canvas.drawRect(tableLeft, topY, tableRight, topY + 38f, borderPaint)
        canvas.drawText(emptyMessage, (tableLeft + tableRight) / 2f, topY + 23f, paint)
    }

    private fun drawTotalsFooterRow(
        canvas: Canvas,
        columns: List<ColumnSpec>,
        amountColumnIndex: Int,
        label: String,
        amountText: String,
        boldTypeface: Typeface,
        tableLeft: Float,
        tableRight: Float,
        topY: Float,
    ) {
        val rowHeight = 28f
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MINT_BG }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = EMERALD
            strokeWidth = 1f
            style = Paint.Style.STROKE
        }
        canvas.drawRect(tableLeft, topY, tableRight, topY + rowHeight, bgPaint)
        canvas.drawRect(tableLeft, topY, tableRight, topY + rowHeight, borderPaint)

        val precedingWidth = columns.take(amountColumnIndex).sumOf { it.width.toDouble() }.toFloat()
        val amountColRight = tableRight - precedingWidth
        val amountColLeft = amountColRight - columns[amountColumnIndex].width

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_DARK
            textSize = 10.5f
            typeface = boldTypeface
            textAlign = Paint.Align.RIGHT
        }
        val totalAmountPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = EMERALD
            textSize = 11f
            typeface = boldTypeface
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(label, tableRight - 12f, topY + 18f, labelPaint)
        canvas.drawText(amountText, (amountColLeft + amountColRight) / 2f, topY + 18f, totalAmountPaint)
    }

    private fun drawPageFooter(
        canvas: Canvas,
        pageNumber: Int,
        totalPages: Int,
        regularTypeface: Typeface,
        tableLeft: Float,
        tableRight: Float,
    ) {
        val footerY = PAGE_HEIGHT_PT - 14f
        val leftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 8.5f
            typeface = regularTypeface
            textAlign = Paint.Align.LEFT
        }
        val rightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT_MUTED
            textSize = 8.5f
            typeface = regularTypeface
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText("صفحة $pageNumber من $totalPages", tableLeft, footerY, leftPaint)
        canvas.drawText("تطبيق مصاريف الساحات — جميع المبالغ بالدينار العراقي (د.ع)", tableRight, footerY, rightPaint)
    }

    private class GenericPrintDocumentAdapter(
        private val context: Context,
        private val spec: InternalPdfSpec,
    ) : PrintDocumentAdapter() {

        private var generatedPdf: PdfDocument? = null

        override fun onLayout(
            oldAttributes: PrintAttributes?,
            newAttributes: PrintAttributes,
            cancellationSignal: CancellationSignal?,
            callback: LayoutResultCallback,
            extras: Bundle?,
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            generatedPdf?.close()
            generatedPdf = buildPdfDocument(context, spec)
            val safeName = "yard_expenses_${spec.fileSlug}.pdf"
            val info = PrintDocumentInfo.Builder(safeName)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(generatedPdf?.pages?.size ?: 1)
                .build()
            callback.onLayoutFinished(info, true)
        }

        override fun onWrite(
            pages: Array<out PageRange>,
            destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal?,
            callback: WriteResultCallback,
        ) {
            val pdf = generatedPdf
            if (pdf == null || cancellationSignal?.isCanceled == true) {
                callback.onWriteCancelled()
                return
            }
            try {
                FileOutputStream(destination.fileDescriptor).use { out ->
                    pdf.writeTo(out)
                }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback.onWriteFailed(e.message)
            }
        }

        override fun onFinish() {
            generatedPdf?.close()
            generatedPdf = null
        }
    }
}
