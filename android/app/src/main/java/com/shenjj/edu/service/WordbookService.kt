package com.shenjj.edu.service

import com.shenjj.edu.data.AppRepository
import com.shenjj.edu.data.local.entity.WordEntity
import com.shenjj.edu.model.WordKind

/**
 * 全局「添加单词本」服务：把**一个字符串（单词或习惯短语）**变成单词本里的一条记录。
 *
 * 两个入口共用本服务，不各自实现收录逻辑：
 * 1. 实时对话里双击 AI 字幕 → 打散遮罩中点选/拖选 → `add(term, sessionId)`；
 * 2. 实时语音会话绑定的 `add_word` 工具（学生说「把 dance 添加到生词本」）→ 同样走 `add(...)`。
 *
 * 流程：归一化词条 → 查重（已在单词本就直接 [AddWordResult.Duplicate]，不白花一次模型调用）
 * → [WordDefinitionClient.define] 生成释义 → 交给 [AppRepository.saveWord] 落库。
 * 收录时间取当前时刻、mastered=false、review_count=0 全部由 `WordEntity` 的默认值决定。
 *
 * 按产品约定：**释义生成失败就不入库**，只把原因回给调用方提示用户，不写占位释义。
 */
class WordbookService(
    private val repository: AppRepository,
    private val definitionClient: WordDefinitionClient = WordDefinitionClient(),
) {

    sealed interface AddWordResult {
        /** 新增成功 */
        data class Saved(val word: WordEntity) : AddWordResult

        /** 单词本里已有该词条 */
        data object Duplicate : AddWordResult

        /** 未能收录，reason 可直接展示给用户 */
        data class Failure(val reason: String) : AddWordResult
    }

    /**
     * 同一词条的在途提交。words 表只在 (user_id, en) 上有唯一索引，
     * 而查重与落库之间隔着一次模型调用（数秒），并发点同一个词会双双穿过查重。
     *
     * 用 `synchronized` 而非 Mutex：临界区只是一次集合读写，
     * 而 Mutex 的挂起式解锁在协程取消时可能跑不到，标记会永久留在集合里。
     */
    private val inFlight = mutableSetOf<String>()

    /**
     * @param term 用户点选、拖选或口述的英文词条
     * @param sessionId 来源会话；打散遮罩与语音工具都在通话中触发，一般非空
     */
    suspend fun add(term: String, sessionId: String?): AddWordResult {
        val entry = normalize(term)
        if (entry.isEmpty()) return AddWordResult.Failure("这不成一个词条，换一个试试")
        val key = entry.lowercase()

        if (alreadySaved(key)) return AddWordResult.Duplicate
        if (!tryBegin(key)) return AddWordResult.Duplicate

        return try {
            val draft = definitionClient.define(entry).getOrElse {
                return AddWordResult.Failure(it.readableReason())
            }
            val saved = repository.saveWord(
                en = draft.en,
                zh = draft.zh,
                // 类型以模型判断为准，但短语形态本地兜一层：含空格就按习语收
                kind = if (draft.kind == WordKind.PHRASE || ' ' in entry) {
                    WordKind.PHRASE
                } else {
                    WordKind.WORD
                },
                sessionId = sessionId,
            )
            if (saved != null) {
                AddWordResult.Saved(saved)
            } else {
                // saveWord 返回 null 只有两种：唯一索引撞车（已收录）与没有登录用户。
                // 这里再查一次库区分它们，别把重复收录说成登录失效。
                if (alreadySaved(key)) {
                    AddWordResult.Duplicate
                } else {
                    AddWordResult.Failure("登录态已失效，请重新登录")
                }
            }
        } finally {
            synchronized(inFlight) { inFlight.remove(key) }
        }
    }

    /** 打散遮罩标记「已收录」态用 */
    suspend fun knownTerms(): Set<String> = repository.existingTerms().map { it.lowercase() }.toSet()

    /**
     * 词条归一化：去首尾包裹的引号标点 + 折叠空白，并按原形决定大小写。
     *
     * 除首字母外还有大写字母的（iPhone、New York、MP3）按原样保留，
     * 其余一律转小写 —— 字幕里句首的 `Dance` 不该和 `dance` 变成两个词条。
     * 代价是 `English` 这类只有首字母大写的专有名词也会被转成小写：
     * 按大小写区分词条会让常用词的重复率远高于省下这个观感损失，
     * 故这里优先保证查重稳定（words 的唯一索引区分大小写）。
     * 查重与并发去重统一用小写 key，不受此规则影响。
     */
    fun normalize(term: String): String {
        val cleaned = term
            .trim()
            .trim('"', '\'', '“', '”', '‘', '’', '「', '」', '.', '。', '!', '！', '?', '？', ',', '，', ';', '；')
            .replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return ""
        return if (cleaned.drop(1).any { it.isUpperCase() }) cleaned else cleaned.lowercase()
    }

    private suspend fun alreadySaved(key: String): Boolean =
        repository.existingTerms().any { it.lowercase() == key }

    private fun tryBegin(key: String): Boolean = synchronized(inFlight) { inFlight.add(key) }

    /** 模型层与网络层的异常都带了中文原因，兜底才换成通用文案 */
    private fun Throwable.readableReason(): String =
        message?.takeIf { it.isNotBlank() } ?: "释义生成失败，请稍后重试"
}
