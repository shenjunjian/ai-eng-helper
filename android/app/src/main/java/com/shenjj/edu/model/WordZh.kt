package com.shenjj.edu.model

/**
 * 词条中文释义（words.zh）的文本格式约定。
 *
 * 全局「添加单词本」服务让 qwen3.8-flash 把尽量全面的释义**全部写进 zh 一个字段**，
 * 为此定一个可解析的行格式（不新增数据库列）：
 *
 * ```
 * adj. 拥挤的，满座的            ← 第一行：主释义，不带标签
 * 词根|pack(打包) + -ed(形容词后缀)  ← 之后每行：标签|内容
 * 近义|crowded、jammed
 * ```
 *
 * 字幕内联标记 `[[en|zh|word]]` 的老数据里没有换行与 `|`，
 * 因此天然只解析出一行主释义、分条为空 —— 老格式无需迁移即可正常显示。
 */
object WordZh {

    private const val SEP = '|'

    /** 标签 → 展示顺序与配色语义用到的类型 */
    data class Section(val label: String, val content: String)

    /** 主释义：第一条不含 `|` 的文本行；整段都没有时退化为截到第一个 `|` 之前 */
    fun main(zh: String): String {
        val line = zh.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.contains(SEP) }
        if (line != null) return line
        return zh.substringBefore(SEP).trim()
    }

    /** 分条内容（词根 / 近义 / 反义 / 搭配 / 例句 …），保持模型给出的顺序 */
    fun sections(zh: String): List<Section> =
        zh.lineSequence()
            .map { it.trim() }
            .filter { it.contains(SEP) }
            .map { it.substringBefore(SEP).trim() to it.substringAfter(SEP).trim() }
            .filter { (label, content) -> label.isNotEmpty() && content.isNotEmpty() }
            .map { (label, content) -> Section(label, content) }
            .toList()

    /**
     * 列表行等单行位置用的摘要：主释义足够，分条收进详情再看。
     */
    fun summary(zh: String, maxChars: Int = 80): String = main(zh).take(maxChars)

    /** 是否只有主释义（内联标记收录的老格式即属此类） */
    fun isPlain(zh: String): Boolean = sections(zh).isEmpty()
}
