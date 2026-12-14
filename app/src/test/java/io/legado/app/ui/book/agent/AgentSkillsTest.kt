package io.legado.app.ui.book.agent

import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AgentSkillsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `导入带顶层目录和参考文件的 Skill 压缩包并解析元数据`() {
        val storage = AgentSkillStorage(tempFolder.newFolder("skills"))
        val zipBytes = createZip(
            "book-critic/SKILL.md" to """
                ---
                name: 书评助手
                description: 生成结构化书评与人物分析
                ---
                # 书评助手
                请按剧情、人物、文笔三个维度输出书评。
            """.trimIndent().toByteArray(StandardCharsets.UTF_8),
            "book-critic/references/rubric.md" to "评分标准：满分 10 分。".toByteArray(StandardCharsets.UTF_8),
            "__MACOSX/book-critic/._SKILL.md" to byteArrayOf(0, 1, 2)
        )

        val imported = storage.importZip(ByteArrayInputStream(zipBytes), "book-critic.zip")
        assertEquals("书评助手", imported.name)
        assertEquals("生成结构化书评与人物分析", imported.description)
        assertEquals("SKILL.md", imported.entryFile)
        assertEquals(listOf("SKILL.md", "references/rubric.md"), imported.files)

        val mainContent = storage.readFile(imported.id)
        assertTrue(mainContent.contains("请按剧情、人物、文笔三个维度输出书评。"))
        assertTrue(mainContent.contains("references/rubric.md"))

        val refContent = storage.readFile(imported.id, "references/rubric.md")
        assertEquals("评分标准：满分 10 分。", refContent)

        assertTrue(storage.delete(imported.id))
        assertTrue(storage.list().isEmpty())
    }

    @Test
    fun `缺少 SKILL_md 或包含路径穿越的压缩包会被拒绝`() {
        val storage = AgentSkillStorage(tempFolder.newFolder("skills_invalid"))

        val noSkillMd = createZip("README.md" to "hello".toByteArray(StandardCharsets.UTF_8))
        try {
            storage.importZip(ByteArrayInputStream(noSkillMd), "invalid.zip")
            fail("缺少 SKILL.md 时应抛出异常")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("SKILL.md"))
        }

        val zipSlip = createZip(
            "../evil.txt" to "bad".toByteArray(StandardCharsets.UTF_8),
            "SKILL.md" to "# test".toByteArray(StandardCharsets.UTF_8)
        )
        try {
            storage.importZip(ByteArrayInputStream(zipSlip), "slip.zip")
            fail("包含路径穿越时应抛出异常")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("非法路径"))
        }

        assertTrue(storage.list().isEmpty())
    }

    @Test
    fun `读取 Skill 文件时拒绝路径穿越与二进制文件`() {
        val storage = AgentSkillStorage(tempFolder.newFolder("skills_read_guard"))
        val zipBytes = createZip(
            "SKILL.md" to "# 简单技能\n说明正文".toByteArray(StandardCharsets.UTF_8),
            "assets/icon.bin" to byteArrayOf(0x00, 0x01, 0x02, 0x03)
        )
        val skill = storage.importZip(ByteArrayInputStream(zipBytes), "simple.zip")

        try {
            storage.readFile(skill.id, "../index.json")
            fail("路径穿越读取应抛出异常")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("非法文件路径"))
        }

        try {
            storage.readFile(skill.id, "assets/icon.bin")
            fail("二进制文件读取应抛出异常")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("二进制"))
        }
    }

    @Test
    fun `不同人格的 Skill 启停状态相互独立且默认全部禁用`() {
        val backing = mutableMapOf<Long, String>()
        val store = PersonaSkillStateStore(
            readRaw = { backing[it] },
            writeRaw = { id, json -> backing[id] = json },
            removeRaw = { backing.remove(it) }
        )

        val personaA = 0L
        val personaB = 1001L

        // 默认禁用
        assertTrue(store.enabledIds(personaA).isEmpty())
        assertTrue(store.enabledIds(personaB).isEmpty())

        // 人格 A 启用 skill-1，不影响人格 B
        store.setEnabled(personaA, "skill-1", true)
        assertEquals(setOf("skill-1"), store.enabledIds(personaA))
        assertTrue(store.enabledIds(personaB).isEmpty())

        // 人格 B 启用 skill-2，不影响人格 A
        store.setEnabled(personaB, "skill-2", true)
        assertEquals(setOf("skill-1"), store.enabledIds(personaA))
        assertEquals(setOf("skill-2"), store.enabledIds(personaB))

        // 人格 A 全选并禁用其中一个，人格 B 保持不变
        store.setAllEnabled(personaA, listOf("skill-1", "skill-2"), true)
        assertEquals(setOf("skill-1", "skill-2"), store.enabledIds(personaA))
        store.setEnabled(personaA, "skill-1", false)
        assertEquals(setOf("skill-2"), store.enabledIds(personaA))
        assertEquals(setOf("skill-2"), store.enabledIds(personaB))

        // 清理人格 A 不影响人格 B
        store.clearPersona(personaA)
        assertTrue(store.enabledIds(personaA).isEmpty())
        assertEquals(setOf("skill-2"), store.enabledIds(personaB))
    }

    @Test
    fun `系统提示词与 read_skill 工具仅暴露当前人格已启用的 Skill`() = runBlocking {
        val storage = AgentSkillStorage(tempFolder.newFolder("skills_prompt"))
        val enabledSkill = storage.importZip(
            ByteArrayInputStream(
                createZip(
                    "SKILL.md" to "---\nname: 翻译助手\ndescription: 保持文学风格的译文润色\n---\n按原文意境润色。".toByteArray(StandardCharsets.UTF_8),
                    "glossary.txt" to "专有名词表".toByteArray(StandardCharsets.UTF_8)
                )
            ),
            "translator.zip"
        )
        val disabledSkill = storage.importZip(
            ByteArrayInputStream(
                createZip(
                    "SKILL.md" to "---\nname: 代码审查\ndescription: 审查代码问题\n---\n逐行检查。".toByteArray(StandardCharsets.UTF_8)
                )
            ),
            "review.zip"
        )

        // 未启用任何 Skill 时不注入提示词、不暴露工具
        assertEquals("", AgentSkills.buildPrompt(emptyList()))
        assertNull(AgentSkills.readSkillTool(emptyList()) { _, _ -> "" })
        val withoutSkill = composeAgentSystemPrompt("人格提示词", "", "工具说明")
        assertFalse(withoutSkill.contains("read_skill"))

        // 仅启用 enabledSkill 时
        val enabledList = listOf(enabledSkill)
        val skillPrompt = AgentSkills.buildPrompt(enabledList)
        assertTrue(skillPrompt.contains("翻译助手"))
        assertTrue(skillPrompt.contains("保持文学风格的译文润色"))
        assertFalse(skillPrompt.contains("代码审查"))

        val fullPrompt = composeAgentSystemPrompt("人格提示词", "预设", "工具说明", skillPrompt)
        assertTrue(fullPrompt.startsWith("预设\n\n人格提示词\n\n"))
        assertTrue(fullPrompt.contains("当前人格已启用的 Skill"))
        assertTrue(fullPrompt.endsWith("当前可用工具（名称、参数和能力以工具定义为准）：\n工具说明"))

        val tool = AgentSkills.readSkillTool(enabledList) { id, path -> storage.readFile(id, path) }
        assertNotNull(tool)

        val stubContext = java.lang.reflect.Proxy.newProxyInstance(
            AgentToolContext::class.java.classLoader,
            arrayOf(AgentToolContext::class.java)
        ) { _, _, _ -> "" } as AgentToolContext

        val byName = tool!!.execute(stubContext, JsonObject().apply { addProperty("skill", "翻译助手") })
        assertTrue(byName.contains("按原文意境润色。"))
        assertTrue(byName.contains("glossary.txt"))

        val refFile = tool.execute(
            stubContext,
            JsonObject().apply {
                addProperty("skill", enabledSkill.id)
                addProperty("path", "glossary.txt")
            }
        )
        assertEquals("专有名词表", refFile)

        // 禁止越权读取未启用的 Skill
        val denied = tool.execute(stubContext, JsonObject().apply { addProperty("skill", disabledSkill.id) })
        assertTrue(denied.startsWith("读取 Skill 失败"))
    }

    private fun createZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}
