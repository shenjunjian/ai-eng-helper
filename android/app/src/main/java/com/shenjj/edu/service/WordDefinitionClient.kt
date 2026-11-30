package com.shenjj.edu.service

import com.shenjj.edu.BuildConfig
import com.shenjj.edu.model.WordKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 全局「添加单词本」服务的模型客户端。
 *
 * 职责：把「一个字符串（单词或习惯短语）」交给 qwen3.8-flash，产出一条**够格的单词本记录**
 * （en / zh 全面释义 / kind），供上层插入数据库。
 *
 * 走百炼的 OpenAI 兼容接口，与 [com.shenjj.edu.voice.SessionTitleSummarizer] 同一套调用形态，
 * API Key 复用实时语音的 `AOQ_API_KEY`（都属同一个百炼工作空间）。
 *
 * 关键点：请求里**绑定一个 add_word tool**，其 `parameters` 就是单词本记录所需的字段，
 * 让模型「调用工具」而不是自由发挥一段文本 —— 解析 tool_calls 的 arguments 即为记录本身。
 * `created_at` / `mastered=false` / `review_count=0` 一律由本地补齐，不交给模型决定。
 *
 * **正式上线时应改为由自有后端代理**，客户端不再持有 Key。
 */
class WordDefinitionClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build(),
    private val model: String = WORD_MODEL,
) {

    /**
     * 一次生成的草稿：字段与 words 表一一对应（时间/掌握/复习次数除外，由本地填）。
     *
     * @param zh 多行中文释义，格式约定见 [com.shenjj.edu.model.WordZh]
     */
    data class WordDraft(val en: String, val zh: String, val kind: WordKind)

    /**
     * @return 成功时是可直接入库的草稿；失败时 reason 为可直接展示给用户的中文短句。
     */
    suspend fun define(term: String): Result<WordDraft> = withContext(Dispatchers.IO) {
        val needle = term.trim().replace(Regex("\\s+"), " ")
        if (needle.isEmpty()) return@withContext Result.failure(IllegalStateException("词条为空"))
        val apiKey = BuildConfig.AOQ_API_KEY
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("未配置模型 Key，无法生成释义"))
        }

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages(needle))
            .put("tools", JSONArray().put(addWordTool()))
            .put("tool_choice", "auto")
            .put("temperature", 0.2)
            .put("max_tokens", 800)
            .toString()

        val request = Request.Builder()
            .url(ENDPOINT)
            .post(body.toRequestBody(JSON_MEDIA_TYPE))
            .addHeader("Authorization", "Bearer $apiKey")
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val payload = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("释义服务暂不可用（HTTP ${response.code}）"),
                    )
                }
                parseDraft(needle, payload)
            }
        } catch (e: Exception) {
            // 只保留可读的中文原因：网络栈抛的异常名对用户没有意义
            val reason = e.message?.takeIf { it.contains("释义") || it.contains("服务") }
                ?: "网络不太顺，释义生成失败"
            Result.failure(IllegalStateException(reason, e))
        }
    }

    // ---------- 请求构造 ----------

    private fun messages(needle: String): JSONArray = JSONArray()
        .put(
            JSONObject()
                .put("role", "system")
                .put("content", SYSTEM_PROMPT),
        )
        .put(
            JSONObject()
                .put("role", "user")
                .put(
                    "content",
                    "把这个词收进我的英语学习单词本：「$needle」。" +
                        "它来自真实口语对话，学生水平为中级，释义按这个深度写。",
                ),
        )

    /**
     * add_word 的 schema 即单词本记录所需参数。
     * 只让模型决定 en / zh / kind 三件事 —— 收录时间、是否掌握、复习次数都是本地事实。
     */
    private fun addWordTool() = JSONObject()
        .put("type", "function")
        .put(
            "function",
            JSONObject()
                .put("name", TOOL_NAME)
                .put("description", "把一条英文单词或习语连同完整中文释义添加到用户的单词本")
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "en",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("title", "英文词条")
                                        .put(
                                            "description",
                                            "用户要收录的单词或习语原样，小写、单词间单个空格",
                                        ),
                                )
                                .put(
                                    "zh",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("title", "中文释义")
                                        .put(
                                            "description",
                                            "多行文本：首行为「词性. 主释义」；之后每行形如 标签|内容，" +
                                                "标签取 释义/词根/近义/反义/搭配/例句。",
                                        ),
                                )
                                .put(
                                    "kind",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray().put("word").put("phrase"))
                                        .put("title", "类型")
                                        .put("description", "单个单词为 word，习惯短语/习语为 phrase"),
                                ),
                        )
                        .put("required", JSONArray().put("en").put("zh").put("kind")),
                ),
        )

    // ---------- 响应解析 ----------

    /** 优先取 tool_calls 的 arguments；模型没调工具时回退解析 content 里的 JSON */
    private fun parseDraft(needle: String, payload: String): Result<WordDraft> {
        val message = runCatching {
            JSONObject(payload).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
        }.getOrNull() ?: return Result.failure(IllegalStateException("释义服务返回格式异常"))

        val arguments = message.optJSONArray("tool_calls")
            ?.optJSONObject(0)
            ?.optJSONObject("function")
            ?.optString("arguments")
            .orEmpty()

        val json = arguments.toJsonObjectOrNull()
            ?: message.optString("content").orEmpty().toJsonObjectOrNull()
            ?: return Result.failure(IllegalStateException("释义没生成完整，请重试一次"))

        val zh = json.optString("zh").trim().removeSurrounding("\"")
        if (zh.isEmpty()) return Result.failure(IllegalStateException("释义没生成完整，请重试一次"))

        return Result.success(
            WordDraft(
                // en 一律用用户实际点选/口述的那一份：模型的回显可能被上下文带偏
                // （探测中它会把上一条的词条再抄一遍），而 kind/zh 才是它的职责
                en = needle,
                zh = zh,
                kind = if (json.optString("kind").equals("phrase", ignoreCase = true)) {
                    WordKind.PHRASE
                } else {
                    WordKind.WORD
                },
            ),
        )
    }

    /** 容忍模型把 JSON 裹在 ```json 代码块或多余叙述里 */
    private fun String.toJsonObjectOrNull(): JSONObject? {
        val raw = this.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (raw.isEmpty()) return null
        runCatching { return JSONObject(raw) }
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
    }

    private companion object {
        const val ENDPOINT = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions"

        /** 释义生成用轻量文本模型即可；Key 与实时语音共用（同一百炼工作空间） */
        const val WORD_MODEL = "qwen3.8-flash"

        const val TOOL_NAME = "add_word"

        /** 释义是一次稍长的生成任务，比标题总结给更宽的读超时 */
        const val TIMEOUT_SECONDS = 20L

        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        val SYSTEM_PROMPT = """
            你是英语学习词典编辑，为用户的口语单词本撰写中文释义。
            收到请求后必须调用 add_word 工具，参数填全，不要只回一段文字。
            zh 用换行分条，第一行是「词性. 主释义」（不超过 20 字，最常用义直接放在这里）；
            之后按需补充下列标签行，标签后紧跟一个 | 再写内容：
            释义|其他词性或其他义项，用分号分隔
            词根|拆解构词：前缀/词根/后缀各自含义（能拆才写；派生词要指出来源词）
            近义|2-4 个近义词或近义表达
            反义|有对立概念时给 1-3 个反义词
            搭配|2-4 个口语里真实常见的搭配
            例句|一句地道口语英文 + 中文对照（用（）括起）
            习语（kind=phrase）不写 词根 行，改为在 释义 里点出字面义与实际义。
            全部用简体中文，不要markdown符号（*、#、-列表），不要编号。
            内容要贴合日常口语场景、中级学习者，宁少而准，不要堆砌生僻义项。
            en 参数原样回填用户给出的词条，不要改写或换成近义词。
        """.trimIndent()
    }
}
