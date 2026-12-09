package io.legado.app.res

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 校验全部多语言字符串资源的完整性、XML 合法性与格式化占位符一致性，防止缺失翻译或运行时 Format 崩溃。
 */
class StringResourcesValidationTest {

    private val resDir: File by lazy {
        val candidates = listOf(
            File("src/main/res"),
            File("app/src/main/res")
        )
        candidates.first { it.isDirectory }
    }

    private val locales = listOf(
        "values-zh",
        "values-zh-rTW",
        "values-zh-rHK",
        "values-es-rES",
        "values-ja-rJP",
        "values-pt-rBR",
        "values-vi"
    )

    private val formatSpecRegex = Regex("%(?:(\\d+)\\$)?([-#+ 0,(<]*)?(\\d+)?(?:\\.(\\d+))?([bBhHsScCdoxXeEfgGaAtT%n])")

    private fun loadStrings(dirName: String, translatableOnly: Boolean): Map<String, String> {
        val dir = File(resDir, dirName)
        assertTrue("目录不存在: ${dir.absolutePath}", dir.isDirectory)
        val result = LinkedHashMap<String, String>()
        val factory = DocumentBuilderFactory.newInstance()
        val files = dir.listFiles { f -> f.isFile && f.name.startsWith("strings") && f.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            ?: emptyList()
        for (file in files) {
            val doc = factory.newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as? Element ?: continue
                val name = el.getAttribute("name")
                if (name.isBlank()) continue
                if (translatableOnly && el.getAttribute("translatable") == "false") continue
                result[name] = el.textContent ?: ""
            }
        }
        return result
    }

    private fun extractPlaceholders(text: String): List<String> {
        return formatSpecRegex.findAll(text)
            .map { it.value }
            .filter { it != "%%" && it != "%n" }
            .sorted()
            .toList()
    }

    @Test
    fun `各语言目录翻译键与基准目录完全对齐且无孤儿键`() {
        val base = loadStrings("values", translatableOnly = true)
        assertTrue("基准字符串不应为空", base.isNotEmpty())
        val failures = mutableListOf<String>()
        for (locale in locales) {
            val localized = loadStrings(locale, translatableOnly = false)
            val missing = base.keys - localized.keys
            val extra = localized.keys - base.keys
            if (missing.isNotEmpty()) {
                failures.add("$locale 缺失 ${missing.size} 项（示例：${missing.take(5)}）")
            }
            if (extra.isNotEmpty()) {
                failures.add("$locale 存在 ${extra.size} 项多余孤儿键（示例：${extra.take(5)}）")
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `各语言目录格式化占位符与基准目录严格一致`() {
        val base = loadStrings("values", translatableOnly = true)
        val mismatches = mutableListOf<String>()
        for (locale in locales) {
            val localized = loadStrings(locale, translatableOnly = false)
            for ((key, baseText) in base) {
                val locText = localized[key] ?: continue
                val expected = extractPlaceholders(baseText)
                val actual = extractPlaceholders(locText)
                if (expected != actual) {
                    mismatches.add("$locale:$key 占位符不一致 expected=$expected actual=$actual")
                }
            }
        }
        assertEquals(
            "发现 ${mismatches.size} 处占位符不一致:\n${mismatches.take(20).joinToString("\n")}",
            0,
            mismatches.size
        )
    }
}
