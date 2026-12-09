package io.legado.app.ui.book.agent

import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Code
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.parser.Parser

internal object AgentSpeechText {
    private val tags = listOf("[whisper]", "[laughing]", "[excited]", "[sad]", "[pause]", "[sigh]")
    private val tagPattern = Regex(tags.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
    private val urls = Regex("""(?:https?://|www\.)[^\s<>()，。！？；、]+""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")
    private val parser = Parser.builder().build()

    val voiceCallInstructions = """
        当前处于实时语音通话模式。请用自然口语直接回答，尽量简短精炼（通常一到三句话），不要使用 Markdown 标题、列表、表格或代码块，第一句话尽量简短以便尽快播报。
    """.trimIndent()

    val fishInstructions = """
        这轮回复会交给 Fish Audio 朗读。保持正常的回答、语言和 Markdown 排版。
        仅在自然段落确实需要语气变化时，把下列括号标签放在相应口播文字之前：${tags.joinToString(" ")}。
        中性语句可直接输出文字。保持标签原样，不要翻译、解释或在代码、链接、工具参数中使用标签。
        示例：[whisper]小声一点，[pause]我们继续吧。
    """.trimIndent()

    fun display(text: String): String = tagPattern.replace(text, "")

    /** 暂存跨分片的标签前缀，避免在流式回复里短暂显示半个标签。 */
    class FishStream {
        private var pending = ""

        fun append(delta: String): String {
            val text = pending + delta
            val start = text.lastIndexOf('[')
            pending = if (start >= 0) {
                text.substring(start).takeIf { tail ->
                    tags.any { it.length > tail.length && it.startsWith(tail, ignoreCase = true) }
                }.orEmpty()
            } else ""
            return display(text.dropLast(pending.length))
        }
    }

    fun chunks(markdown: String, fish: Boolean): List<String> {
        val plain = buildString {
            parser.parse(markdown).accept(object : AbstractVisitor() {
                override fun visit(text: Text) { append(text.literal) }
                override fun visit(code: Code) { append(code.literal) }
                override fun visit(softLineBreak: SoftLineBreak) { append(' ') }
                override fun visit(hardLineBreak: HardLineBreak) { append('\n') }
                override fun visit(paragraph: Paragraph) {
                    visitChildren(paragraph)
                    append('\n')
                }
                override fun visit(heading: Heading) {
                    visitChildren(heading)
                    append('\n')
                }
                override fun visit(image: Image) = Unit
                override fun visit(fencedCodeBlock: FencedCodeBlock) = Unit
                override fun visit(indentedCodeBlock: IndentedCodeBlock) = Unit
                override fun visit(htmlBlock: HtmlBlock) = Unit
                override fun visit(htmlInline: HtmlInline) = Unit
            })
        }.let { urls.replace(it, "") }.trim()
        val spoken = if (fish) display(plain) else plain
        if (spoken.none { it.isLetterOrDigit() }) return emptyList()

        val maxLength = if (fish) 300 else 1800
        return buildList {
            var start = 0
            while (start < plain.length) {
                val limit = (start + maxLength).coerceAtMost(plain.length)
                val boundary = if (limit < plain.length) {
                    val sentence = plain.lastIndexOfAny(".!?。！？；;\n".toCharArray(), limit - 1)
                    val space = plain.lastIndexOf(' ', limit - 1)
                    val bracket = plain.lastIndexOf('[', limit - 1)
                    when {
                        sentence > start + maxLength / 2 -> sentence + 1
                        space > start + maxLength / 2 -> space + 1
                        fish && bracket in (limit - 10) until limit &&
                            tagPattern.matchAt(plain, bracket)?.range?.last?.let { it >= limit } == true ->
                            bracket
                        Character.isHighSurrogate(plain[limit - 1]) -> limit - 1
                        else -> limit
                    }
                } else limit
                val chunk = whitespace.replace(plain.substring(start, boundary), " ").trim()
                if (chunk.isNotEmpty()) add(chunk)
                start = boundary
            }
        }
    }
}
