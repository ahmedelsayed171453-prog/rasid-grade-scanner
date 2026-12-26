package com.rasid.gradescanner.ocr

import android.graphics.Bitmap
import android.util.Base64
import com.rasid.gradescanner.data.ArabicTextUtils
import com.rasid.gradescanner.data.CommandExecutionResult
import com.rasid.gradescanner.data.GradeSheet
import com.rasid.gradescanner.data.ResultMetric
import com.rasid.gradescanner.data.SheetSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lightweight Gemini Vision & Arabic Assistant REST client.
 * Requires no external HTTP/JSON libraries.
 */
object GeminiVisionClient {

    fun scanSheetImages(
        images: List<Bitmap>,
        apiKey: String,
        model: String,
        title: String,
        source: SheetSource
    ): Result<GradeSheet> {
        return runCatching {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) {
                throw IllegalStateException("يرجى إدخال مفتاح Gemini API من صفحة الإعدادات أولاً")
            }
            val modelName = model.trim().ifEmpty { "gemini-2.5-flash" }
            val parts = JSONArray()

            val prompt = """
                أنت خبير دقيق في قراءة جداول وشيتات تقييمات ودرجات المدارس العربية (المطبوعة والمكتوبة بخط اليد).
                اقرأ الصور المرفقة واستخرج جدول الدرجات بدقة عالية.
                - حافظ على أسماء الطلاب باللغة العربية كما هي.
                - حوّل الأرقام العربية الهندية (٠١٢٣٤٥٦٧٨٩) إلى أرقام قياسية (0123456789) لتسهيل الحسابات.
                - تجاهل أرقام المسلسل (م) إذا لم تكن جزءاً من الدرجات، أو احتفظ بها كعمود إن لزم.
                - إذا وُجدت أكثر من صورة، ادمج الصفوف في جدول واحد بنفس الأعمدة.
                أرجع النتيجة بصيغة JSON فقط بدون أي نص إضافي أو علامات markdown:
                {
                  "title": "عنوان الشيت إن ظهر في الصفحة",
                  "subject": "اسم المادة إن ظهر",
                  "className": "الصف/الفصل إن ظهر",
                  "headers": ["اسم الطالب", "عمود 1", "عمود 2"],
                  "rows": [["أحمد محمد", "10", "9.5"]]
                }
            """.trimIndent()

            parts.put(JSONObject().put("text", prompt))

            for (bmp in images.take(4)) {
                val jpegBytes = compressForUpload(bmp)
                val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
                parts.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", b64)
                    )
                )
            }

            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.1)
                        .put("responseMimeType", "application/json")
                )
            }

            val responseText = postGenerateContent(modelName, cleanKey, body)
            val json = JSONObject(extractJsonObject(responseText))

            val headers = json.optJSONArray("headers")?.let { arr ->
                List(arr.length()) { arr.optString(it, "عمود ${it + 1}").trim() }
            }.orEmpty().ifEmpty { listOf("اسم الطالب", "الدرجة") }

            val rows = json.optJSONArray("rows")?.let { rArr ->
                List(rArr.length()) { r ->
                    val rowArr = rArr.optJSONArray(r) ?: JSONArray()
                    List(rowArr.length()) { c ->
                        val raw = rowArr.optString(c, "").trim()
                        val num = ArabicTextUtils.parseDouble(raw)
                        if (num != null && raw.matches(Regex("^[\\d٠-٩.,٫\\-]+$"))) {
                            ArabicTextUtils.formatStorageNumber(num)
                        } else raw
                    }
                }
            }.orEmpty()

            GradeSheet(
                title = json.optString("title", "").trim().ifEmpty { title },
                subject = json.optString("subject", "").trim(),
                className = json.optString("className", "").trim(),
                headers = headers,
                rows = rows,
                source = source,
                ocrEngineUsed = "Gemini Vision AI ($modelName)"
            ).normalizedCopy()
        }
    }

    fun askSheetQuestion(
        sheet: GradeSheet,
        userRequest: String,
        apiKey: String,
        model: String
    ): Result<CommandExecutionResult> {
        return runCatching {
            val cleanKey = apiKey.trim()
            if (cleanKey.isEmpty()) {
                throw IllegalStateException("مفتاح Gemini API غير موجود")
            }
            val modelName = model.trim().ifEmpty { "gemini-2.5-flash" }
            val sheetJson = JSONObject().apply {
                put("title", sheet.title)
                put("headers", JSONArray(sheet.headers))
                val rowsArr = JSONArray()
                sheet.rows.take(100).forEach { rowsArr.put(JSONArray(it)) }
                put("rows", rowsArr)
            }

            val prompt = """
                أنت مساعد ذكي داخل تطبيق درجات مدرسي عربي.
                البيانات الحالية للشيت (JSON):
                $sheetJson

                طلب المعلم باللغة العربية:
                "$userRequest"

                نفّذ الحسابات بدقة 100% (جمع، متوسط، طرح، ضرب، قسمة، ترتيب، تحليل).
                أرجع النتيجة بصيغة JSON فقط بدون أي نص خارجي:
                {
                  "reply": "رد واضح ومختصر بالعربية المصرية/الفصحى السهلة",
                  "metrics": [{"label": "اسم المؤشر", "value": "القيمة"}],
                  "details": ["سطر تفصيلي 1", "سطر تفصيلي 2"],
                  "updateSheet": false,
                  "headers": [],
                  "rows": []
                }
                اجعل "updateSheet": true فقط إذا طلب المعلم تعديل الشيت أو إضافة عمود أو ترتيب الصفوف.
            """.trimIndent()

            val body = JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", prompt))
                        )
                    )
                )
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.0)
                        .put("responseMimeType", "application/json")
                )
            }

            val responseText = postGenerateContent(modelName, cleanKey, body)
            val json = JSONObject(extractJsonObject(responseText))

            val reply = json.optString("reply", "تم تنفيذ الطلب بنجاح.")
            val metrics = json.optJSONArray("metrics")?.let { arr ->
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        add(ResultMetric(obj.optString("label"), obj.optString("value")))
                    }
                }
            }.orEmpty()
            val details = json.optJSONArray("details")?.let { arr ->
                List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
            }.orEmpty()

            val shouldUpdate = json.optBoolean("updateSheet", false)
            val updatedSheet = if (shouldUpdate) {
                val hArr = json.optJSONArray("headers")
                val rArr = json.optJSONArray("rows")
                if (hArr != null && rArr != null && hArr.length() > 0 && rArr.length() > 0) {
                    val newHeaders = List(hArr.length()) { hArr.optString(it) }
                    val newRows = List(rArr.length()) { r ->
                        val rowArr = rArr.optJSONArray(r) ?: JSONArray()
                        List(rowArr.length()) { c -> rowArr.optString(c) }
                    }
                    sheet.copy(
                        headers = newHeaders,
                        rows = newRows,
                        updatedAt = System.currentTimeMillis()
                    ).normalizedCopy()
                } else null
            } else null

            CommandExecutionResult(
                replyText = reply,
                metrics = metrics,
                detailLines = details,
                updatedSheet = updatedSheet,
                handledLocally = false
            )
        }
    }

    private fun postGenerateContent(model: String, apiKey: String, payload: JSONObject): String {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        }

        try {
            conn.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val rawResponse = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching {
                    JSONObject(rawResponse).optJSONObject("error")?.optString("message")
                }.getOrNull().orEmpty()
                throw IllegalStateException("خطأ من Gemini API ($code): ${msg.ifEmpty { "تأكد من صحة المفتاح والاتصال بالإنترنت" }}")
            }

            val root = JSONObject(rawResponse)
            val candidates = root.optJSONArray("candidates")
                ?: throw IllegalStateException("لم يرجع الذكاء الاصطناعي أي نتيجة")
            val text = candidates.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                .orEmpty()
            if (text.isBlank()) throw IllegalStateException("الرد المستلم من Gemini فارغ")
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun compressForUpload(bitmap: Bitmap): ByteArray {
        val maxDim = 1600
        val scaled = if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(bitmap.width, bitmap.height)
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else bitmap

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (scaled !== bitmap) scaled.recycle()
        return out.toByteArray()
    }

    private fun extractJsonObject(raw: String): String {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        return if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
    }
}
