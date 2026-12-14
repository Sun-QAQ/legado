package io.legado.app.ui.book.agent

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import io.legado.app.utils.GSON
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * 已上传的 Agent Skill 元数据。
 */
data class AgentSkill(
    val id: String = "",
    val name: String = "",
    val description: String = "",
    val entryFile: String = "SKILL.md",
    val files: List<String> = emptyList(),
    val importedAt: Long = 0L
)

/**
 * Skill 本地文件系统存储与压缩包导入解析器（纯 JVM 可测）。
 */
internal class AgentSkillStorage(private val rootDir: File) {

    private val indexFile: File get() = File(rootDir, INDEX_FILE_NAME)
    private val lock = Any()

    fun list(): List<AgentSkill> = synchronized(lock) {
        readIndexLocked()
            .filter { skill ->
                skill.id.isNotBlank() &&
                    File(rootDir, skill.id).isDirectory &&
                    File(File(rootDir, skill.id), skill.entryFile).isFile
            }
            .sortedByDescending { it.importedAt }
    }

    fun find(skillId: String): AgentSkill? = list().firstOrNull { it.id == skillId }

    fun importZip(inputStream: InputStream, archiveName: String = ""): AgentSkill = synchronized(lock) {
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            throw IllegalStateException("无法创建 Skill 存储目录")
        }
        val entries = readZipEntries(inputStream)
        if (entries.isEmpty()) {
            throw IllegalArgumentException("压缩包为空，未找到可导入文件")
        }

        val (normalizedEntries, strippedRootName) = stripCommonRoot(entries)
        val entryFile = normalizedEntries.keys.firstOrNull { it == SKILL_MD }
            ?: normalizedEntries.keys.firstOrNull { it.equals(SKILL_MD, ignoreCase = true) }
            ?: throw IllegalArgumentException("压缩包中未找到根目录下的 SKILL.md 文件")

        val skillId = UUID.randomUUID().toString()
        val skillDir = File(rootDir, skillId)
        val canonicalSkillDir = skillDir.canonicalFile
        try {
            if (!skillDir.mkdirs()) {
                throw IllegalStateException("无法创建 Skill 目录")
            }
            normalizedEntries.forEach { (relativePath, bytes) ->
                val targetFile = File(skillDir, relativePath)
                val canonicalTarget = targetFile.canonicalFile
                val prefix = canonicalSkillDir.path + File.separator
                if (!canonicalTarget.path.startsWith(prefix)) {
                    throw IllegalArgumentException("压缩包包含非法路径：$relativePath")
                }
                targetFile.parentFile?.let { parent ->
                    if (!parent.exists() && !parent.mkdirs()) {
                        throw IllegalStateException("无法创建目录：${parent.name}")
                    }
                }
                FileOutputStream(targetFile).use { out -> out.write(bytes) }
            }

            val markdown = normalizedEntries.getValue(entryFile).toString(StandardCharsets.UTF_8)
            val fallbackName = strippedRootName
                ?.takeIf { it.isNotBlank() }
                ?: archiveName.substringAfterLast('/').substringAfterLast('\\')
                    .substringBeforeLast('.')
                    .trim()
                    .ifBlank { "未命名 Skill" }
            val metadata = parseSkillMarkdown(markdown, fallbackName)
            val skill = AgentSkill(
                id = skillId,
                name = metadata.name,
                description = metadata.description,
                entryFile = entryFile,
                files = normalizedEntries.keys.sorted(),
                importedAt = System.currentTimeMillis()
            )
            val updated = readIndexLocked().filterNot { it.id == skill.id } + skill
            writeIndexLocked(updated)
            skill
        } catch (e: Exception) {
            skillDir.deleteRecursively()
            throw e
        }
    }

    fun delete(skillId: String): Boolean = synchronized(lock) {
        val current = readIndexLocked()
        val removed = current.any { it.id == skillId }
        if (removed) {
            writeIndexLocked(current.filterNot { it.id == skillId })
        }
        val dir = File(rootDir, skillId)
        val dirDeleted = !dir.exists() || dir.deleteRecursively()
        removed || dirDeleted
    }

    fun readFile(skillId: String, relativePath: String? = null, maxChars: Int = MAX_READ_CHARS): String {
        val skill = find(skillId) ?: throw IllegalArgumentException("未找到指定的 Skill：$skillId")
        val requested = relativePath?.trim()?.takeIf { it.isNotEmpty() } ?: skill.entryFile
        val normalized = normalizeRelativePath(requested)
            ?: throw IllegalArgumentException("非法文件路径：$requested")

        val skillDir = File(rootDir, skill.id).canonicalFile
        val target = File(skillDir, normalized).canonicalFile
        val prefix = skillDir.path + File.separator
        if (!target.path.startsWith(prefix) || !target.isFile) {
            throw IllegalArgumentException("Skill 中不存在文件：$normalized")
        }

        val bytes = target.readBytes()
        if (isBinaryContent(bytes)) {
            throw IllegalArgumentException("文件 $normalized 为二进制文件，无法以文本方式读取")
        }

        val text = bytes.toString(StandardCharsets.UTF_8)
        val truncated = if (text.length > maxChars) {
            text.take(maxChars) + "\n\n[内容过长，已截断，总字符数：${text.length}]"
        } else {
            text
        }
        val otherFiles = skill.files.filterNot { it == normalized }
        return if (normalized == skill.entryFile && otherFiles.isNotEmpty()) {
            buildString {
                append(truncated)
                append("\n\n---\nSkill 附加文件（可通过 read_skill 的 path 参数按需读取）：\n")
                otherFiles.forEach { append("- ").append(it).append('\n') }
            }.trimEnd()
        } else {
            truncated
        }
    }

    private fun readZipEntries(inputStream: InputStream): LinkedHashMap<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var totalExtracted = 0L
        val buffer = ByteArray(8192)
        ZipInputStream(LimitedInputStream(inputStream, MAX_ARCHIVE_BYTES)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                try {
                    if (entry.isDirectory) continue
                    val normalized = normalizeRelativePath(entry.name)
                        ?: throw IllegalArgumentException("压缩包包含非法路径：${entry.name}")
                    if (shouldIgnoreEntry(normalized)) continue
                    if (result.size >= MAX_FILE_COUNT) {
                        throw IllegalArgumentException("压缩包内文件数量超过上限（最多 $MAX_FILE_COUNT 个）")
                    }
                    val baos = ByteArrayOutputStream()
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        totalExtracted += read
                        if (totalExtracted > MAX_EXTRACTED_BYTES) {
                            throw IllegalArgumentException("压缩包解压后体积超过上限（最大 ${MAX_EXTRACTED_BYTES / (1024 * 1024)} MB）")
                        }
                        baos.write(buffer, 0, read)
                    }
                    result[normalized] = baos.toByteArray()
                } finally {
                    zis.closeEntry()
                }
            }
        }
        return result
    }

    private fun readIndexLocked(): List<AgentSkill> {
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            val type = object : TypeToken<List<AgentSkill>>() {}.type
            GSON.fromJson<List<AgentSkill>>(indexFile.readText(StandardCharsets.UTF_8), type).orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun writeIndexLocked(skills: List<AgentSkill>) {
        if (!rootDir.exists() && !rootDir.mkdirs()) {
            throw IllegalStateException("无法创建 Skill 存储目录")
        }
        val tmpFile = File(rootDir, "$INDEX_FILE_NAME.tmp")
        tmpFile.writeText(GSON.toJson(skills), StandardCharsets.UTF_8)
        if (indexFile.exists() && !indexFile.delete()) {
            // Windows 覆盖写入兜底
            indexFile.writeText(GSON.toJson(skills), StandardCharsets.UTF_8)
            tmpFile.delete()
            return
        }
        if (!tmpFile.renameTo(indexFile)) {
            indexFile.writeText(GSON.toJson(skills), StandardCharsets.UTF_8)
            tmpFile.delete()
        }
    }

    companion object {
        const val SKILL_MD = "SKILL.md"
        const val INDEX_FILE_NAME = "index.json"
        const val MAX_ARCHIVE_BYTES = 10L * 1024 * 1024
        const val MAX_EXTRACTED_BYTES = 20L * 1024 * 1024
        const val MAX_FILE_COUNT = 100
        const val MAX_READ_CHARS = 24000

        internal fun normalizeRelativePath(raw: String): String? {
            val unified = raw.replace('\\', '/').trim()
            if (unified.isEmpty() || unified.startsWith("/") || unified.contains('\u0000')) {
                return null
            }
            if (unified.length >= 2 && unified[1] == ':') {
                return null
            }
            val segments = unified.split('/').filter { it.isNotEmpty() && it != "." }
            if (segments.isEmpty() || segments.any { it == ".." }) {
                return null
            }
            return segments.joinToString("/")
        }

        private fun shouldIgnoreEntry(normalizedPath: String): Boolean {
            val segments = normalizedPath.split('/')
            return segments.any { it == "__MACOSX" || it == ".DS_Store" || it.startsWith("._") }
        }

        private fun stripCommonRoot(
            entries: LinkedHashMap<String, ByteArray>
        ): Pair<LinkedHashMap<String, ByteArray>, String?> {
            val allHaveSlash = entries.keys.all { it.contains('/') }
            if (!allHaveSlash) return entries to null
            val firstSegments = entries.keys.map { it.substringBefore('/') }.toSet()
            if (firstSegments.size != 1) return entries to null
            val rootName = firstSegments.first()
            val stripped = LinkedHashMap<String, ByteArray>(entries.size)
            entries.forEach { (path, bytes) ->
                val subPath = path.substringAfter('/')
                if (subPath.isNotEmpty()) {
                    stripped[subPath] = bytes
                }
            }
            return stripped to rootName
        }

        private fun isBinaryContent(bytes: ByteArray): Boolean {
            val limit = minOf(bytes.size, 8192)
            for (i in 0 until limit) {
                if (bytes[i].toInt() == 0) return true
            }
            return false
        }
    }
}

private class LimitedInputStream(
    private val delegate: InputStream,
    private val maxBytes: Long
) : InputStream() {
    private var readBytes = 0L

    override fun read(): Int {
        val value = delegate.read()
        if (value != -1) {
            checkLimit(1)
        }
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = delegate.read(b, off, len)
        if (count > 0) {
            checkLimit(count.toLong())
        }
        return count
    }

    private fun checkLimit(delta: Long) {
        readBytes += delta
        if (readBytes > maxBytes) {
            throw IllegalArgumentException("压缩包体积超过上限（最大 ${maxBytes / (1024 * 1024)} MB）")
        }
    }

    override fun close() = delegate.close()
}

internal data class ParsedSkillMetadata(
    val name: String,
    val description: String
)

internal fun parseSkillMarkdown(markdown: String, fallbackName: String): ParsedSkillMetadata {
    val clean = markdown.removePrefix("\uFEFF")
    val lines = clean.lines()
    var frontmatterName: String? = null
    var frontmatterDesc: String? = null
    var bodyStartIndex = 0

    if (lines.firstOrNull()?.trim() == "---") {
        val endIndex = lines.drop(1).indexOfFirst { it.trim() == "---" }.let { if (it >= 0) it + 1 else -1 }
        if (endIndex > 0) {
            bodyStartIndex = endIndex + 1
            var i = 1
            while (i < endIndex) {
                val line = lines[i]
                val colonIndex = line.indexOf(':')
                if (colonIndex > 0 && !line.startsWith(" ") && !line.startsWith("\t")) {
                    val key = line.substring(0, colonIndex).trim().lowercase()
                    val rawValue = line.substring(colonIndex + 1).trim()
                    val value = if (rawValue == "|" || rawValue == ">" || rawValue == "|-" || rawValue == ">-") {
                        val blockLines = mutableListOf<String>()
                        var j = i + 1
                        while (j < endIndex && (lines[j].startsWith(" ") || lines[j].startsWith("\t") || lines[j].isBlank())) {
                            blockLines.add(lines[j].trim())
                            j++
                        }
                        i = j - 1
                        blockLines.filter { it.isNotEmpty() }.joinToString(" ")
                    } else {
                        rawValue.trim().removeSurrounding("\"").removeSurrounding("'")
                    }
                    when (key) {
                        "name" -> if (value.isNotBlank()) frontmatterName = value
                        "description" -> if (value.isNotBlank()) frontmatterDesc = value
                    }
                }
                i++
            }
        }
    }

    val bodyLines = lines.drop(bodyStartIndex)
    val headingName = bodyLines
        .firstOrNull { it.trim().startsWith("# ") }
        ?.trim()
        ?.removePrefix("# ")
        ?.trim()
        ?.takeIf { it.isNotBlank() }

    val fallbackDesc = bodyLines
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("```") }
        ?.take(200)
        ?: "已导入的 Skill"

    val finalName = (frontmatterName ?: headingName ?: fallbackName).trim().take(80).ifBlank { "未命名 Skill" }
    val finalDesc = (frontmatterDesc ?: fallbackDesc).trim().take(400).ifBlank { "已导入的 Skill" }
    return ParsedSkillMetadata(finalName, finalDesc)
}

/**
 * Skill 仓库入口、系统提示词拼装与 read_skill 工具定义。
 */
internal object AgentSkills {

    const val READ_SKILL_TOOL = "read_skill"

    fun storage(context: Context): AgentSkillStorage =
        AgentSkillStorage(File(context.applicationContext.filesDir, "ai_skills"))

    fun list(context: Context): List<AgentSkill> = storage(context).list()

    fun enabledSkills(context: Context, personaId: Long): List<AgentSkill> {
        val enabledIds = AgentSkillPreferences.enabledIds(context, personaId)
        if (enabledIds.isEmpty()) return emptyList()
        return storage(context).list().filter { it.id in enabledIds }
    }

    fun buildPrompt(enabledSkills: List<AgentSkill>): String {
        if (enabledSkills.isEmpty()) return ""
        return buildString {
            appendLine("当前人格已启用的 Skill（渐进式按需加载）：")
            appendLine("当用户请求与以下某项 Skill 相关时，请先调用 $READ_SKILL_TOOL 工具读取对应 Skill 的 SKILL.md 指令后再按其要求执行；若 Skill 包含附加参考文件，也可传入 path 参数按需读取。未列出的 Skill 未对当前人格启用，不得假设或尝试读取。")
            enabledSkills.forEach { skill ->
                append("- ")
                append(skill.name)
                append("（id: ")
                append(skill.id)
                append("）：")
                appendLine(skill.description)
            }
        }.trimEnd()
    }

    fun readSkillTool(
        enabledSkills: List<AgentSkill>,
        readFile: (skillId: String, path: String?) -> String
    ): AgentTool? {
        if (enabledSkills.isEmpty()) return null
        return AgentTool(
            name = READ_SKILL_TOOL,
            description = "读取当前人格已启用的 Skill 指令文件（默认读取 SKILL.md）或包内指定参考文件。" +
                "仅当用户请求与系统提示词中列出的已启用 Skill 相关时调用。",
            parameters = JsonObject().apply {
                addProperty("type", "object")
                add(
                    "properties",
                    JsonObject().apply {
                        add(
                            "skill",
                            JsonObject().apply {
                                addProperty("type", "string")
                                addProperty("description", "要读取的 Skill 名称或 ID，必须来自当前人格已启用的 Skill 列表")
                            }
                        )
                        add(
                            "path",
                            JsonObject().apply {
                                addProperty("type", "string")
                                addProperty("description", "可选，Skill 包内的相对文件路径；省略时默认读取 SKILL.md")
                            }
                        )
                    }
                )
                add("required", JsonArray().apply { add("skill") })
            },
            execute = { arguments ->
                val target = arguments.get("skill")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                val path = arguments.get("path")?.takeIf { !it.isJsonNull }?.asString?.trim()?.takeIf { it.isNotEmpty() }
                if (target.isBlank()) {
                    "读取 Skill 失败：缺少 skill 参数"
                } else {
                    val matched = enabledSkills.firstOrNull { it.id == target }
                        ?: enabledSkills.firstOrNull { it.name.equals(target, ignoreCase = true) }
                    if (matched == null) {
                        "读取 Skill 失败：当前人格未启用名为“$target”的 Skill"
                    } else {
                        runCatching { readFile(matched.id, path) }
                            .getOrElse { e -> "读取 Skill 失败：${e.localizedMessage ?: e.message ?: "未知错误"}" }
                    }
                }
            }
        )
    }
}
