package com.rasid.gradescanner.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rasid.gradescanner.data.AppSettings
import com.rasid.gradescanner.data.ArabicTextUtils
import com.rasid.gradescanner.data.GradeSheet

private data class CellEditTarget(val rowIdx: Int, val colIdx: Int, val header: String, val value: String)

@Composable
fun SheetScreen(
    sheet: GradeSheet?,
    settings: AppSettings,
    canUndo: Boolean,
    onUndo: () -> Unit,
    onUpdateCell: (rowIdx: Int, colIdx: Int, value: String) -> Unit,
    onRenameColumn: (colIdx: Int, newName: String) -> Unit,
    onDeleteColumn: (colIdx: Int) -> Unit,
    onAddColumn: (name: String) -> Unit,
    onAddRow: (name: String) -> Unit,
    onDeleteRow: (rowIdx: Int) -> Unit,
    onRenameSheet: (title: String, subject: String, className: String) -> Unit,
    onExportCsv: () -> Unit,
    onExportPdf: () -> Unit,
    onOpenChat: () -> Unit
) {
    if (sheet == null) {
        Box(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "اختر شيتاً من الرئيسية أو امسح شيتاً جديداً للبدء.",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        return
    }

    val fmt: (Double) -> String = { ArabicTextUtils.formatNumber(it, settings.useArabicIndicDigits) }
    val stats = remember(sheet) { sheet.computeQuickStats() }
    val nameColIdx = remember(sheet) { sheet.nameColumnIndex() }
    val hScroll = rememberScrollState()

    var editingCell by remember { mutableStateOf<CellEditTarget?>(null) }
    var editingColIdx by remember { mutableStateOf<Int?>(null) }
    var showAddRowDialog by remember { mutableStateOf(false) }
    var showAddColDialog by remember { mutableStateOf(false) }
    var showRenameSheetDialog by remember { mutableStateOf(false) }
    var rowPendingDelete by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Header bar with sheet title + undo + rename
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { showRenameSheetDialog = true }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = sheet.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        Icons.Rounded.Edit,
                        contentDescription = "تعديل بيانات الشيت",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val meta = listOfNotNull(
                    sheet.subject.takeIf { it.isNotBlank() },
                    sheet.className.takeIf { it.isNotBlank() }?.let { "فصل $it" },
                    sheet.ocrEngineUsed.takeIf { it.isNotBlank() }
                ).joinToString(" • ")
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (canUndo) {
                IconButton(onClick = onUndo) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "تراجع")
                }
            }
            IconButton(onClick = onOpenChat) {
                Icon(
                    Icons.Rounded.ChatBubbleOutline,
                    contentDescription = "المساعد الذكي",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        // Compact KPI Strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            KpiCard("الطلاب", fmt(stats.studentCount.toDouble()), Modifier.weight(1f))
            KpiCard("المتوسط", fmt(stats.overallAverage), Modifier.weight(1f), highlight = true)
            KpiCard("الأعلى", fmt(stats.highestGrade), Modifier.weight(1f))
            KpiCard("الأقل", fmt(stats.lowestGrade), Modifier.weight(1f))
        }

        // Action Bar (Add row/col, Export CSV/PDF)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = { showAddRowDialog = true },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("طالب", style = MaterialTheme.typography.labelMedium)
            }
            FilledTonalButton(
                onClick = { showAddColDialog = true },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Rounded.ViewColumn, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("عمود", style = MaterialTheme.typography.labelMedium)
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.clickable(onClick = onExportCsv)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text("Excel / CSV", style = MaterialTheme.typography.labelMedium)
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.clickable(onClick = onExportPdf)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
                    Text("PDF", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        // Editable RTL Grade Table
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .horizontalScroll(hScroll)
            ) {
                // Header Row
                Row(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.width(38.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "م",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    sheet.headers.forEachIndexed { colIdx, header ->
                        val colWidth = if (colIdx == nameColIdx) 156.dp else 104.dp
                        Box(
                            modifier = Modifier
                                .width(colWidth)
                                .clickable { editingColIdx = colIdx }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = header,
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    Box(modifier = Modifier.width(42.dp))
                }

                // Data Rows
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(sheet.rows) { rowIdx, row ->
                        val bg = if (rowIdx % 2 == 1)
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        else MaterialTheme.colorScheme.surface
                        Row(
                            modifier = Modifier
                                .background(bg)
                                .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier.width(38.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = fmt((rowIdx + 1).toDouble()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            sheet.headers.indices.forEach { colIdx ->
                                val rawVal = row.getOrElse(colIdx) { "" }
                                val num = ArabicTextUtils.parseDouble(rawVal)
                                val displayVal = if (num != null && rawVal.trim().matches(Regex("^[\\d٠-٩.,٫\\-]+$"))) {
                                    fmt(num)
                                } else rawVal.ifEmpty { "—" }
                                val colWidth = if (colIdx == nameColIdx) 156.dp else 104.dp
                                Box(
                                    modifier = Modifier
                                        .width(colWidth)
                                        .clickable {
                                            editingCell = CellEditTarget(
                                                rowIdx = rowIdx,
                                                colIdx = colIdx,
                                                header = sheet.headers[colIdx],
                                                value = rawVal
                                            )
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    contentAlignment = if (colIdx == nameColIdx) Alignment.CenterStart else Alignment.Center
                                ) {
                                    Text(
                                        text = displayVal,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (colIdx == nameColIdx) FontWeight.Medium else FontWeight.Normal,
                                        color = if (rawVal.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                        else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(
                                onClick = { rowPendingDelete = rowIdx },
                                modifier = Modifier.size(36.dp).width(42.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "حذف الطالب",
                                    modifier = Modifier.size(17.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                )
                            }
                        }
                    }
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "اضغط على أي خلية لتعديلها، أو على عنوان العمود لتغيير اسمه",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    // Dialog: Edit cell
    editingCell?.let { target ->
        var text by remember(target) { mutableStateOf(target.value) }
        AlertDialog(
            onDismissRequest = { editingCell = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("تعديل «${target.header}»") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("القيمة") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    val num = ArabicTextUtils.parseDouble(text)
                    val normalized = if (num != null && text.trim().matches(Regex("^[\\d٠-٩.,٫\\-]+$"))) {
                        ArabicTextUtils.formatStorageNumber(num)
                    } else text
                    onUpdateCell(target.rowIdx, target.colIdx, normalized)
                    editingCell = null
                }) { Text("حفظ") }
            },
            dismissButton = {
                TextButton(onClick = { editingCell = null }) { Text("إلغاء") }
            }
        )
    }

    // Dialog: Edit column header
    editingColIdx?.let { colIdx ->
        var colName by remember(colIdx) { mutableStateOf(sheet.headers.getOrElse(colIdx) { "" }) }
        AlertDialog(
            onDismissRequest = { editingColIdx = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("تعديل العمود") },
            text = {
                OutlinedTextField(
                    value = colName,
                    onValueChange = { colName = it },
                    label = { Text("اسم العمود") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameColumn(colIdx, colName)
                    editingColIdx = null
                }) { Text("حفظ") }
            },
            dismissButton = {
                Row {
                    if (sheet.columnCount > 1) {
                        TextButton(
                            onClick = {
                                onDeleteColumn(colIdx)
                                editingColIdx = null
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) { Text("حذف العمود") }
                    }
                    TextButton(onClick = { editingColIdx = null }) { Text("إلغاء") }
                }
            }
        )
    }

    if (showAddRowDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddRowDialog = false },
            shape = RoundedCornerShape(22.dp),
            title = { Text("إضافة طالب جديد") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم الطالب") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onAddRow(name)
                    showAddRowDialog = false
                }) { Text("إضافة") }
            },
            dismissButton = {
                TextButton(onClick = { showAddRowDialog = false }) { Text("إلغاء") }
            }
        )
    }

    if (showAddColDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddColDialog = false },
            shape = RoundedCornerShape(22.dp),
            title = { Text("إضافة عمود جديد") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم العمود (مثال: اختبار عملي)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onAddColumn(name)
                    showAddColDialog = false
                }) { Text("إضافة") }
            },
            dismissButton = {
                TextButton(onClick = { showAddColDialog = false }) { Text("إلغاء") }
            }
        )
    }

    if (showRenameSheetDialog) {
        var title by remember(sheet) { mutableStateOf(sheet.title) }
        var subject by remember(sheet) { mutableStateOf(sheet.subject) }
        var className by remember(sheet) { mutableStateOf(sheet.className) }
        AlertDialog(
            onDismissRequest = { showRenameSheetDialog = false },
            shape = RoundedCornerShape(22.dp),
            title = { Text("بيانات الشيت") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("العنوان") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = subject,
                        onValueChange = { subject = it },
                        label = { Text("المادة") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = className,
                        onValueChange = { className = it },
                        label = { Text("الفصل") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    onRenameSheet(title, subject, className)
                    showRenameSheetDialog = false
                }) { Text("حفظ") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameSheetDialog = false }) { Text("إلغاء") }
            }
        )
    }

    rowPendingDelete?.let { idx ->
        val student = sheet.rows.getOrNull(idx)?.getOrElse(nameColIdx) { "" }.orEmpty()
        AlertDialog(
            onDismissRequest = { rowPendingDelete = null },
            shape = RoundedCornerShape(22.dp),
            title = { Text("حذف صف الطالب؟") },
            text = { Text("سيتم حذف «${student.ifEmpty { "الصف ${idx + 1}" }}» من الشيت.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteRow(idx)
                        rowPendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("حذف") }
            },
            dismissButton = {
                TextButton(onClick = { rowPendingDelete = null }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun KpiCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = if (highlight) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (highlight) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
            else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (highlight) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}
