package com.rasid.gradescanner.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class SheetRepository(private val context: Context) {

    private val sheetsFile: File get() = File(context.filesDir, "rasid_sheets.json")
    private val chatsFile: File get() = File(context.filesDir, "rasid_chats.json")
    private val prefs = context.getSharedPreferences("rasid_settings", Context.MODE_PRIVATE)

    fun loadSheets(): List<GradeSheet> {
        if (!sheetsFile.exists()) {
            val sample = createSampleSheets()
            saveSheets(sample)
            return sample
        }
        return runCatching {
            val root = JSONArray(sheetsFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until root.length()) {
                    val obj = root.getJSONObject(i)
                    val headers = obj.getJSONArray("headers").toStringList()
                    val rowsArr = obj.getJSONArray("rows")
                    val rows = buildList {
                        for (r in 0 until rowsArr.length()) {
                            add(rowsArr.getJSONArray(r).toStringList())
                        }
                    }
                    val source = runCatching {
                        SheetSource.valueOf(obj.optString("source", SheetSource.MANUAL.name))
                    }.getOrDefault(SheetSource.MANUAL)

                    add(
                        GradeSheet(
                            id = obj.getString("id"),
                            title = obj.getString("title"),
                            subject = obj.optString("subject", ""),
                            className = obj.optString("className", ""),
                            headers = headers,
                            rows = rows,
                            source = source,
                            ocrEngineUsed = obj.optString("ocrEngineUsed", ""),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                        ).normalizedCopy()
                    )
                }
            }
        }.getOrElse {
            createSampleSheets()
        }
    }

    fun saveSheets(sheets: List<GradeSheet>) {
        val root = JSONArray()
        for (sheet in sheets) {
            val obj = JSONObject().apply {
                put("id", sheet.id)
                put("title", sheet.title)
                put("subject", sheet.subject)
                put("className", sheet.className)
                put("source", sheet.source.name)
                put("ocrEngineUsed", sheet.ocrEngineUsed)
                put("createdAt", sheet.createdAt)
                put("updatedAt", sheet.updatedAt)
                put("headers", JSONArray(sheet.headers))
                val rowsArr = JSONArray()
                sheet.rows.forEach { rowsArr.put(JSONArray(it)) }
                put("rows", rowsArr)
            }
            root.put(obj)
        }
        sheetsFile.writeText(root.toString(), Charsets.UTF_8)
    }

    fun loadChats(): Map<String, List<ChatMessage>> {
        if (!chatsFile.exists()) return emptyMap()
        return runCatching {
            val root = JSONObject(chatsFile.readText(Charsets.UTF_8))
            val result = mutableMapOf<String, List<ChatMessage>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val sheetId = keys.next()
                val arr = root.getJSONArray(sheetId)
                val msgs = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val metricsArr = obj.optJSONArray("metrics") ?: JSONArray()
                        val metrics = buildList {
                            for (m in 0 until metricsArr.length()) {
                                val mo = metricsArr.getJSONObject(m)
                                add(ResultMetric(mo.getString("label"), mo.getString("value")))
                            }
                        }
                        val details = obj.optJSONArray("detailLines")?.toStringList() ?: emptyList()
                        val role = runCatching { ChatRole.valueOf(obj.getString("role")) }
                            .getOrDefault(ChatRole.ASSISTANT)
                        add(
                            ChatMessage(
                                id = obj.optString("id"),
                                role = role,
                                text = obj.getString("text"),
                                metrics = metrics,
                                detailLines = details,
                                appliedSheetChange = obj.optBoolean("appliedSheetChange", false),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis())
                            )
                        )
                    }
                }
                result[sheetId] = msgs
            }
            result
        }.getOrDefault(emptyMap())
    }

    fun saveChats(chats: Map<String, List<ChatMessage>>) {
        val root = JSONObject()
        for ((sheetId, messages) in chats) {
            val arr = JSONArray()
            for (msg in messages.takeLast(80)) {
                val obj = JSONObject().apply {
                    put("id", msg.id)
                    put("role", msg.role.name)
                    put("text", msg.text)
                    put("appliedSheetChange", msg.appliedSheetChange)
                    put("timestamp", msg.timestamp)
                    val mArr = JSONArray()
                    msg.metrics.forEach { metric ->
                        mArr.put(JSONObject().put("label", metric.label).put("value", metric.value))
                    }
                    put("metrics", mArr)
                    put("detailLines", JSONArray(msg.detailLines))
                }
                arr.put(obj)
            }
            root.put(sheetId, arr)
        }
        chatsFile.writeText(root.toString(), Charsets.UTF_8)
    }

    fun loadSettings(): AppSettings {
        val mode = runCatching {
            OcrMode.valueOf(prefs.getString("ocr_mode", OcrMode.AUTO.name) ?: OcrMode.AUTO.name)
        }.getOrDefault(OcrMode.AUTO)

        return AppSettings(
            ocrMode = mode,
            geminiApiKey = prefs.getString("gemini_api_key", "") ?: "",
            geminiModel = prefs.getString("gemini_model", "gemini-2.5-flash") ?: "gemini-2.5-flash",
            useArabicIndicDigits = prefs.getBoolean("use_arabic_indic_digits", false),
            passingScoreRatio = prefs.getFloat("passing_ratio", 0.5f).toDouble(),
            passingScoreAbsolute = prefs.getFloat("passing_abs", 10f).toDouble(),
            enableAiChatFallback = prefs.getBoolean("enable_ai_chat_fallback", true)
        )
    }

    fun saveSettings(settings: AppSettings) {
        prefs.edit()
            .putString("ocr_mode", settings.ocrMode.name)
            .putString("gemini_api_key", settings.geminiApiKey.trim())
            .putString("gemini_model", settings.geminiModel.trim().ifEmpty { "gemini-2.5-flash" })
            .putBoolean("use_arabic_indic_digits", settings.useArabicIndicDigits)
            .putFloat("passing_ratio", settings.passingScoreRatio.toFloat())
            .putFloat("passing_abs", settings.passingScoreAbsolute.toFloat())
            .putBoolean("enable_ai_chat_fallback", settings.enableAiChatFallback)
            .apply()
    }

    private fun JSONArray.toStringList(): List<String> = buildList {
        for (i in 0 until length()) add(optString(i, ""))
    }

    companion object {
        fun createSampleSheets(): List<GradeSheet> {
            return listOf(
                GradeSheet(
                    title = "تقييمات الصف الأول الإعدادي",
                    subject = "اللغة العربية",
                    className = "1/أ",
                    headers = listOf("اسم الطالب", "الواجبات", "الأداء الصفي", "التقييم الأسبوعي", "اختبار الشهر"),
                    rows = listOf(
                        listOf("أحمد محمد علي", "9", "10", "8.5", "18"),
                        listOf("فاطمة حسن إبراهيم", "10", "9.5", "9", "19"),
                        listOf("يوسف خالد محمود", "7", "8", "6.5", "14"),
                        listOf("مريم سعيد عبد الله", "10", "10", "9.5", "20"),
                        listOf("عمر طارق فاروق", "6", "7", "5", "9"),
                        listOf("نور الدين أشرف", "8.5", "9", "8", "16.5"),
                        listOf("سلمى هشام كمال", "9.5", "9", "8.5", "17"),
                        listOf("كريم عادل مصطفى", "5", "6", "5.5", "11")
                    ),
                    source = SheetSource.MANUAL,
                    ocrEngineUsed = "شيت تجريبي جاهز"
                )
            )
        }
    }
}
