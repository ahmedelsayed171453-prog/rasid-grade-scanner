package com.rasid.gradescanner.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rasid.gradescanner.data.AppSettings
import com.rasid.gradescanner.data.ChatMessage
import com.rasid.gradescanner.data.ChatRole
import com.rasid.gradescanner.data.GradeSheet
import com.rasid.gradescanner.data.OcrMode
import com.rasid.gradescanner.data.OcrTableParser
import com.rasid.gradescanner.data.SheetExporter
import com.rasid.gradescanner.data.SheetFileParser
import com.rasid.gradescanner.data.SheetRepository
import com.rasid.gradescanner.data.SheetSource
import com.rasid.gradescanner.engine.ArabicCommandEngine
import com.rasid.gradescanner.ocr.GeminiVisionClient
import com.rasid.gradescanner.ocr.PdfPageRenderer
import com.rasid.gradescanner.ocr.TesseractOcrEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class RasidTab { HOME, SHEET, CHAT, SETTINGS }

data class ScanPreviewState(
    val isScanning: Boolean = false,
    val statusMessage: String = "",
    val rawText: String = "",
    val confidencePercent: Int? = null,
    val engineLabel: String = "",
    val errorMessage: String? = null,
    val resultingSheet: GradeSheet? = null
)

data class RasidUiState(
    val currentTab: RasidTab = RasidTab.HOME,
    val sheets: List<GradeSheet> = emptyList(),
    val activeSheetId: String? = null,
    val chatsBySheet: Map<String, List<ChatMessage>> = emptyMap(),
    val settings: AppSettings = AppSettings(),
    val undoStack: Map<String, List<GradeSheet>> = emptyMap(),
    val isChatBusy: Boolean = false,
    val scanState: ScanPreviewState = ScanPreviewState(),
    val toastMessage: String? = null
) {
    val activeSheet: GradeSheet?
        get() = sheets.firstOrNull { it.id == activeSheetId } ?: sheets.firstOrNull()

    val activeChat: List<ChatMessage>
        get() = activeSheet?.let { chatsBySheet[it.id] }.orEmpty()

    val canUndo: Boolean
        get() = activeSheet?.let { undoStack[it.id]?.isNotEmpty() == true } ?: false
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val repo = SheetRepository(application)
    private val tesseract = TesseractOcrEngine(application)

    private val _state = MutableStateFlow(RasidUiState())
    val state: StateFlow<RasidUiState> = _state.asStateFlow()

    init {
        val loadedSheets = repo.loadSheets()
        val loadedChats = repo.loadChats().toMutableMap()
        val settings = repo.loadSettings()

        // Ensure first sheet has a friendly Arabic welcome message in chat
        loadedSheets.firstOrNull()?.let { first ->
            if (loadedChats[first.id].isNullOrEmpty()) {
                loadedChats[first.id] = listOf(welcomeMessageFor(first))
            }
        }

        _state.value = RasidUiState(
            sheets = loadedSheets,
            activeSheetId = loadedSheets.firstOrNull()?.id,
            chatsBySheet = loadedChats,
            settings = settings
        )
    }

    fun selectTab(tab: RasidTab) {
        _state.update { it.copy(currentTab = tab) }
    }

    fun openSheet(sheetId: String, goToTab: RasidTab = RasidTab.SHEET) {
        _state.update { state ->
            val sheet = state.sheets.firstOrNull { it.id == sheetId } ?: return@update state
            val updatedChats = state.chatsBySheet.toMutableMap()
            if (updatedChats[sheetId].isNullOrEmpty()) {
                updatedChats[sheetId] = listOf(welcomeMessageFor(sheet))
            }
            state.copy(
                activeSheetId = sheetId,
                chatsBySheet = updatedChats,
                currentTab = goToTab
            )
        }
    }

    fun createBlankSheet(title: String, subject: String, className: String) {
        val sheet = GradeSheet(
            title = title.trim().ifEmpty { "شيت تقييم جديد" },
            subject = subject.trim(),
            className = className.trim(),
            headers = listOf("اسم الطالب", "الواجبات", "التقييم الأسبوعي", "اختبار الشهر"),
            rows = listOf(
                listOf("طالب 1", "", "", ""),
                listOf("طالب 2", "", "", "")
            ),
            source = SheetSource.MANUAL,
            ocrEngineUsed = "إدخال يدوي"
        )
        addAndOpenSheet(sheet)
    }

    fun deleteSheet(sheetId: String) {
        _state.update { state ->
            val remaining = state.sheets.filterNot { it.id == sheetId }
            val nextActive = if (state.activeSheetId == sheetId) remaining.firstOrNull()?.id else state.activeSheetId
            val chats = state.chatsBySheet.toMutableMap().apply { remove(sheetId) }
            repo.saveSheets(remaining)
            repo.saveChats(chats)
            state.copy(
                sheets = remaining,
                activeSheetId = nextActive,
                chatsBySheet = chats,
                toastMessage = "تم حذف الشيت"
            )
        }
    }

    fun updateSettings(newSettings: AppSettings) {
        repo.saveSettings(newSettings)
        _state.update { it.copy(settings = newSettings, toastMessage = "تم حفظ الإعدادات") }
    }

    fun clearToast() {
        _state.update { it.copy(toastMessage = null) }
    }

    fun dismissScanDialog() {
        _state.update { it.copy(scanState = ScanPreviewState()) }
    }

    fun acceptScannedSheet() {
        val sheet = _state.value.scanState.resultingSheet ?: return
        addAndOpenSheet(sheet)
        _state.update {
            it.copy(
                scanState = ScanPreviewState(),
                currentTab = RasidTab.SHEET,
                toastMessage = "تم حفظ الشيت بنجاح (${sheet.rowCount} صف)"
            )
        }
    }

    // ---- Sheet Editing ----

    fun updateCell(rowIndex: Int, colIndex: Int, value: String) {
        mutateActiveSheet(saveUndo = true) { sheet ->
            val newRows = sheet.rows.mapIndexed { r, row ->
                if (r == rowIndex) {
                    row.toMutableList().apply {
                        if (colIndex in indices) set(colIndex, value.trim())
                    }
                } else row
            }
            sheet.copy(rows = newRows, updatedAt = System.currentTimeMillis())
        }
    }

    fun renameColumn(colIndex: Int, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        mutateActiveSheet(saveUndo = true) { sheet ->
            val newHeaders = sheet.headers.toMutableList().apply {
                if (colIndex in indices) set(colIndex, clean)
            }
            sheet.copy(headers = newHeaders, updatedAt = System.currentTimeMillis())
        }
    }

    fun deleteColumn(colIndex: Int) {
        mutateActiveSheet(saveUndo = true) { sheet ->
            if (sheet.headers.size <= 1) return@mutateActiveSheet sheet
            val newHeaders = sheet.headers.filterIndexed { i, _ -> i != colIndex }
            val newRows = sheet.rows.map { row -> row.filterIndexed { i, _ -> i != colIndex } }
            sheet.copy(headers = newHeaders, rows = newRows, updatedAt = System.currentTimeMillis())
        }
    }

    fun addColumn(columnName: String) {
        val clean = columnName.trim().ifEmpty { "تقييم جديد" }
        mutateActiveSheet(saveUndo = true) { sheet ->
            sheet.copy(
                headers = sheet.headers + clean,
                rows = sheet.rows.map { it + "" },
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    fun addRow(studentName: String) {
        mutateActiveSheet(saveUndo = true) { sheet ->
            val nameIdx = sheet.nameColumnIndex()
            val newRow = MutableList(sheet.columnCount) { "" }.apply {
                if (nameIdx in indices) set(nameIdx, studentName.trim().ifEmpty { "طالب ${sheet.rowCount + 1}" })
            }
            sheet.copy(
                rows = sheet.rows + listOf(newRow),
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    fun deleteRow(rowIndex: Int) {
        mutateActiveSheet(saveUndo = true) { sheet ->
            sheet.copy(
                rows = sheet.rows.filterIndexed { i, _ -> i != rowIndex },
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    fun renameActiveSheet(title: String, subject: String, className: String) {
        mutateActiveSheet(saveUndo = false) { sheet ->
            sheet.copy(
                title = title.trim().ifEmpty { sheet.title },
                subject = subject.trim(),
                className = className.trim(),
                updatedAt = System.currentTimeMillis()
            )
        }
    }

    fun undoLastSheetChange() {
        _state.update { state ->
            val active = state.activeSheet ?: return@update state
            val stack = state.undoStack[active.id].orEmpty()
            if (stack.isEmpty()) return@update state
            val previous = stack.last()
            val updatedSheets = state.sheets.map { if (it.id == active.id) previous else it }
            val updatedStacks = state.undoStack.toMutableMap().apply {
                put(active.id, stack.dropLast(1))
            }
            repo.saveSheets(updatedSheets)
            state.copy(
                sheets = updatedSheets,
                undoStack = updatedStacks,
                toastMessage = "تم التراجع عن آخر تعديل"
            )
        }
    }

    // ---- Smart Arabic Chat ----

    fun sendChatMessage(rawText: String) {
        val text = rawText.trim()
        val sheet = _state.value.activeSheet ?: return
        if (text.isEmpty() || _state.value.isChatBusy) return

        val userMsg = ChatMessage(role = ChatRole.USER, text = text)
        appendChatMessage(sheet.id, userMsg)
        _state.update { it.copy(isChatBusy = true) }

        viewModelScope.launch {
            val settings = _state.value.settings
            val localResult = withContext(Dispatchers.Default) {
                ArabicCommandEngine.execute(
                    sheet = sheet,
                    rawRequest = text,
                    useArabicIndic = settings.useArabicIndicDigits,
                    defaultPassingScore = settings.passingScoreAbsolute
                )
            }

            val finalResult = if (!localResult.handledLocally &&
                settings.enableAiChatFallback &&
                settings.geminiApiKey.isNotBlank()
            ) {
                withContext(Dispatchers.IO) {
                    GeminiVisionClient.askSheetQuestion(
                        sheet = sheet,
                        userRequest = text,
                        apiKey = settings.geminiApiKey,
                        model = settings.geminiModel
                    ).getOrElse { localResult.copy(replyText = "${localResult.replyText}\n\n(${it.message})") }
                }
            } else {
                localResult
            }

            val changedSheet = finalResult.updatedSheet != null
            if (finalResult.updatedSheet != null) {
                mutateActiveSheet(saveUndo = true) { finalResult.updatedSheet }
            }

            val engineTag = if (finalResult.handledLocally) "" else " • Gemini AI"
            val assistantMsg = ChatMessage(
                role = ChatRole.ASSISTANT,
                text = finalResult.replyText + engineTag,
                metrics = finalResult.metrics,
                detailLines = finalResult.detailLines,
                appliedSheetChange = changedSheet
            )
            appendChatMessage(sheet.id, assistantMsg)
            _state.update { it.copy(isChatBusy = false) }
        }
    }

    fun clearActiveChat() {
        val sheet = _state.value.activeSheet ?: return
        _state.update { state ->
            val updated = state.chatsBySheet.toMutableMap().apply {
                put(sheet.id, listOf(welcomeMessageFor(sheet)))
            }
            repo.saveChats(updated)
            state.copy(chatsBySheet = updated)
        }
    }

    // ---- Hybrid Scanning (Image / Camera / PDF) ----

    fun scanImageUri(uri: Uri, source: SheetSource, overrideMode: OcrMode? = null) {
        val context = getApplication<Application>()
        val title = queryDisplayName(uri)?.substringBeforeLast('.') ?: "شيت ممسوح ضوئياً"
        val mode = overrideMode ?: _state.value.settings.ocrMode

        _state.update {
            it.copy(
                scanState = ScanPreviewState(
                    isScanning = true,
                    statusMessage = "جاري تجهيز الصورة وقراءة الحروف العربية..."
                )
            )
        }

        viewModelScope.launch {
            val bitmap = withContext(Dispatchers.IO) { decodeBitmapFromUri(uri) }
            if (bitmap == null) {
                _state.update {
                    it.copy(
                        scanState = ScanPreviewState(
                            isScanning = false,
                            errorMessage = "تعذر فتح الصورة. جرّب اختيار صورة أخرى."
                        )
                    )
                }
                return@launch
            }
            runHybridOcrOnBitmaps(listOf(bitmap), title, source, mode)
        }
    }

    fun scanPdfUri(uri: Uri, overrideMode: OcrMode? = null) {
        val context = getApplication<Application>()
        val title = queryDisplayName(uri)?.substringBeforeLast('.') ?: "شيت PDF"
        val mode = overrideMode ?: _state.value.settings.ocrMode

        _state.update {
            it.copy(
                scanState = ScanPreviewState(
                    isScanning = true,
                    statusMessage = "جاري تحويل صفحات ملف PDF للمسح الضوئي..."
                )
            )
        }

        viewModelScope.launch {
            val pagesResult = withContext(Dispatchers.IO) {
                PdfPageRenderer.renderPdfPages(context, uri, maxPages = 4)
            }
            val pages = pagesResult.getOrElse { err ->
                _state.update {
                    it.copy(
                        scanState = ScanPreviewState(
                            isScanning = false,
                            errorMessage = err.message ?: "تعذر قراءة ملف PDF"
                        )
                    )
                }
                return@launch
            }
            runHybridOcrOnBitmaps(pages, title, SheetSource.PDF, mode)
        }
    }

    fun importSpreadsheetUri(uri: Uri) {
        val context = getApplication<Application>()
        val displayName = queryDisplayName(uri) ?: "sheet"
        val lower = displayName.lowercase()
        val title = displayName.substringBeforeLast('.').ifEmpty { "شيت مستورد" }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        if (lower.endsWith(".xlsx")) {
                            SheetFileParser.parseXlsx(stream, title)
                        } else {
                            SheetFileParser.parseCsv(stream.readBytes(), title, SheetSource.CSV)
                        }
                    } ?: throw IllegalStateException("تعذر قراءة الملف المختار")
                }
            }
            result.onSuccess { sheet ->
                addAndOpenSheet(sheet)
                _state.update {
                    it.copy(
                        currentTab = RasidTab.SHEET,
                        toastMessage = "تم استيراد ${sheet.rowCount} صف بنجاح"
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        toastMessage = err.message ?: "حدث خطأ أثناء استيراد الملف"
                    )
                }
            }
        }
    }

    private suspend fun runHybridOcrOnBitmaps(
        bitmaps: List<Bitmap>,
        title: String,
        source: SheetSource,
        mode: OcrMode
    ) {
        val settings = _state.value.settings
        val hasGeminiKey = settings.geminiApiKey.isNotBlank()
        val useGemini = when (mode) {
            OcrMode.GEMINI_VISION -> true
            OcrMode.AUTO -> hasGeminiKey
            OcrMode.OFFLINE_TESSERACT -> false
        }

        try {
            if (useGemini && hasGeminiKey) {
                _state.update {
                    it.copy(
                        scanState = it.scanState.copy(
                            statusMessage = "جاري تحليل الجدول وخط اليد بالذكاء الاصطناعي (Gemini Vision)..."
                        )
                    )
                }
                val aiRes = withContext(Dispatchers.IO) {
                    GeminiVisionClient.scanSheetImages(
                        images = bitmaps,
                        apiKey = settings.geminiApiKey,
                        model = settings.geminiModel,
                        title = title,
                        source = source
                    )
                }
                aiRes.onSuccess { sheet ->
                    _state.update {
                        it.copy(
                            scanState = ScanPreviewState(
                                isScanning = false,
                                engineLabel = "Gemini Vision AI",
                                resultingSheet = sheet
                            )
                        )
                    }
                    return
                }.onFailure { err ->
                    if (mode == OcrMode.GEMINI_VISION) {
                        _state.update {
                            it.copy(
                                scanState = ScanPreviewState(
                                    isScanning = false,
                                    errorMessage = err.message ?: "فشل المسح عبر Gemini Vision"
                                )
                            )
                        }
                        return
                    }
                    // AUTO mode falls back smoothly to offline Tesseract!
                    _state.update {
                        it.copy(
                            scanState = it.scanState.copy(
                                statusMessage = "تعذر الاتصال بالذكاء الاصطناعي، جاري التحويل للقارئ المحلي..."
                            )
                        )
                    }
                }
            } else if (mode == OcrMode.GEMINI_VISION && !hasGeminiKey) {
                _state.update {
                    it.copy(
                        scanState = ScanPreviewState(
                            isScanning = false,
                            errorMessage = "أضف مفتاح Gemini API في الإعدادات لاستخدام وضع الذكاء الاصطناعي، أو اختر القارئ المحلي المجاني."
                        )
                    )
                }
                return
            }

            // Offline Tesseract Arabic OCR
            _state.update {
                it.copy(
                    scanState = it.scanState.copy(
                        statusMessage = "جاري قراءة الحروف العربية محلياً (Tesseract)..."
                    )
                )
            }
            val textParts = mutableListOf<String>()
            val confidences = mutableListOf<Int>()
            var lastError: Throwable? = null

            withContext(Dispatchers.IO) {
                for (bmp in bitmaps) {
                    val res = tesseract.recognizeBitmap(bmp)
                    res.onSuccess {
                        if (it.text.isNotBlank()) textParts.add(it.text)
                        confidences.add(it.confidencePercent)
                    }.onFailure { lastError = it }
                }
            }

            if (textParts.isEmpty()) {
                _state.update {
                    it.copy(
                        scanState = ScanPreviewState(
                            isScanning = false,
                            errorMessage = lastError?.message
                                ?: "لم يتم التعرف على نص واضح. تأكد من الإضاءة أو فعّل وضع Gemini Vision لخط اليد."
                        )
                    )
                }
                return
            }

            val combined = textParts.joinToString("\n")
            val avgConf = if (confidences.isNotEmpty()) confidences.average().toInt() else 0
            val sheet = OcrTableParser.parseRawText(
                rawText = combined,
                title = title,
                source = source,
                engineLabel = "Tesseract محلي (${avgConf}%)"
            )
            _state.update {
                it.copy(
                    scanState = ScanPreviewState(
                        isScanning = false,
                        rawText = combined,
                        confidencePercent = avgConf,
                        engineLabel = "Tesseract Arabic (محلي مجاني)",
                        resultingSheet = sheet
                    )
                )
            }
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    // ---- Export ----

    fun exportCsv() {
        val sheet = _state.value.activeSheet ?: return
        val res = SheetExporter.exportCsvAndShare(
            getApplication(),
            sheet,
            _state.value.settings.useArabicIndicDigits
        )
        res.onFailure { err ->
            _state.update { it.copy(toastMessage = err.message ?: "تعذر تصدير ملف CSV") }
        }
    }

    fun exportPdf() {
        val sheet = _state.value.activeSheet ?: return
        val res = SheetExporter.exportPdfAndShare(
            getApplication(),
            sheet,
            _state.value.settings.useArabicIndicDigits
        )
        res.onFailure { err ->
            _state.update { it.copy(toastMessage = err.message ?: "تعذر تصدير تقرير PDF") }
        }
    }

    // ---- Helpers ----

    private fun addAndOpenSheet(sheet: GradeSheet) {
        val normalized = sheet.normalizedCopy()
        _state.update { state ->
            val updatedSheets = listOf(normalized) + state.sheets
            val updatedChats = state.chatsBySheet.toMutableMap().apply {
                put(normalized.id, listOf(welcomeMessageFor(normalized)))
            }
            repo.saveSheets(updatedSheets)
            repo.saveChats(updatedChats)
            state.copy(
                sheets = updatedSheets,
                activeSheetId = normalized.id,
                chatsBySheet = updatedChats
            )
        }
    }

    private fun mutateActiveSheet(saveUndo: Boolean, transform: (GradeSheet) -> GradeSheet) {
        _state.update { state ->
            val active = state.activeSheet ?: return@update state
            val next = transform(active).normalizedCopy()
            val updatedSheets = state.sheets.map { if (it.id == active.id) next else it }
            val updatedStacks = if (saveUndo) {
                state.undoStack.toMutableMap().apply {
                    val existing = get(active.id).orEmpty()
                    put(active.id, (existing + active).takeLast(15))
                }
            } else state.undoStack
            repo.saveSheets(updatedSheets)
            state.copy(sheets = updatedSheets, undoStack = updatedStacks)
        }
    }

    private fun appendChatMessage(sheetId: String, message: ChatMessage) {
        _state.update { state ->
            val current = state.chatsBySheet[sheetId].orEmpty()
            val updated = state.chatsBySheet.toMutableMap().apply {
                put(sheetId, current + message)
            }
            repo.saveChats(updated)
            state.copy(chatsBySheet = updated)
        }
    }

    private fun welcomeMessageFor(sheet: GradeSheet): ChatMessage {
        return ChatMessage(
            role = ChatRole.ASSISTANT,
            text = "جاهز للعمل على شيت «${sheet.title}» (${sheet.rowCount} طالب).\nاكتب طلبك بالعربي مثل حساب المتوسط أو الجمع أو الطرح أو الضرب أو الترتيب وسأنفذه فوراً!",
            detailLines = listOf(
                "• احسب متوسط ${sheet.headers.lastOrNull() ?: "الدرجات"}",
                "• اجمع درجات كل طالب في عمود جديد",
                "• اطرح 2 من ${sheet.headers.lastOrNull() ?: "الدرجات"}",
                "• مين أعلى طالب في الفصل؟"
            )
        )
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            getApplication<Application>().contentResolver
                .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
    }

    private fun decodeBitmapFromUri(uri: Uri): Bitmap? {
        val resolver = getApplication<Application>().contentResolver
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }

            var sample = 1
            val maxDim = 2200
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null

            // Auto-correct orientation when available on API 24+
            val orientation = runCatching {
                resolver.openInputStream(uri)?.use {
                    android.media.ExifInterface(it).getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: android.media.ExifInterface.ORIENTATION_NORMAL
            }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)

            val rotateDeg = when (orientation) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (rotateDeg != 0f) {
                val matrix = Matrix().apply { postRotate(rotateDeg) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                    .also { if (it !== decoded) decoded.recycle() }
            } else {
                decoded
            }
        }.getOrNull()
    }
}
