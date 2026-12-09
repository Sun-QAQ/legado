package io.legado.app.ui.help

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HelpDocRegistryTest {

    private fun resolveAssetsDir(): File {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets")
        )
        return candidates.first { it.isDirectory }
    }

    @Test
    fun `所有注册的帮助文档均存在且标识唯一`() {
        val assetsDir = resolveAssetsDir()
        val ids = HelpDocRegistry.docs.map { it.id }
        val paths = HelpDocRegistry.docs.map { it.assetPath }

        assertEquals(23, HelpDocRegistry.docs.size)
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(paths.size, paths.toSet().size)

        HelpDocRegistry.docs.forEach { doc ->
            val file = File(assetsDir, doc.assetPath)
            assertTrue("缺少内置文档文件: ${doc.assetPath}", file.isFile)
            assertTrue("文档内容不应为空: ${doc.assetPath}", file.length() > 0L)
        }
    }

    @Test
    fun `无搜索词时按四个分类完整分组`() {
        val entries = HelpDocRegistry.filterAndGroup("")
        val headers = entries.filterIsInstance<HelpListEntry.Header>()
        val docs = entries.filterIsInstance<HelpListEntry.Doc>()

        assertEquals(HelpCategory.entries.size, headers.size)
        assertEquals(HelpDocRegistry.docs.size, docs.size)
        assertEquals(HelpDocRegistry.docs.size, headers.sumOf { it.count })
    }

    @Test
    fun `支持按标题关键词与正文内容过滤`() {
        val byKeyword = HelpDocRegistry.filterAndGroup("xpath")
            .filterIsInstance<HelpListEntry.Doc>()
        assertTrue(byKeyword.any { it.item.id == "xpathHelp" })

        val byMultiToken = HelpDocRegistry.filterAndGroup("webdav 备份")
            .filterIsInstance<HelpListEntry.Doc>()
        assertEquals(listOf("webDavHelp"), byMultiToken.map { it.item.id })

        val byBody = HelpDocRegistry.filterAndGroup("MimeTypeEnum") { doc ->
            if (doc.id == "ExtensionContentType") "public enum MimeTypeEnum {}" else ""
        }.filterIsInstance<HelpListEntry.Doc>()
        assertEquals(listOf("ExtensionContentType"), byBody.map { it.item.id })

        val noMatch = HelpDocRegistry.filterAndGroup("不存在的关键字_xyz")
        assertTrue(noMatch.isEmpty())
    }

    @Test
    fun `按标识查找帮助文档`() {
        assertNotNull(HelpDocRegistry.findById("aiHelp"))
        assertNotNull(HelpDocRegistry.findById("ngJsSource"))
        assertNotNull(HelpDocRegistry.findById("updateLog"))
        assertNull(HelpDocRegistry.findById("unknownDoc"))
        assertNull(HelpDocRegistry.findById(""))
    }
}
