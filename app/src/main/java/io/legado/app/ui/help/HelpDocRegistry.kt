package io.legado.app.ui.help

import androidx.annotation.StringRes
import io.legado.app.R

enum class HelpCategory(@param:StringRes val titleRes: Int) {
    BASIC(R.string.help_category_basic),
    RULES(R.string.help_category_rules),
    DEVELOPMENT(R.string.help_category_development),
    ABOUT(R.string.help_category_about)
}

data class HelpDocItem(
    val id: String,
    val assetPath: String,
    val category: HelpCategory,
    val title: String,
    val summary: String,
    val keywords: List<String> = emptyList()
)

sealed class HelpListEntry {
    data class Header(val category: HelpCategory, val count: Int) : HelpListEntry()
    data class Doc(val item: HelpDocItem) : HelpListEntry()
}

/**
 * 应用内置帮助文档统一注册表，集中管理全部帮助与说明文档并支持分类和搜索。
 */
object HelpDocRegistry {

    val docs: List<HelpDocItem> = listOf(
        // 基础使用与同步
        HelpDocItem(
            id = "appHelp",
            assetPath = "web/help/md/appHelp.md",
            category = HelpCategory.BASIC,
            title = "帮助文档与常见问题",
            summary = "导入书源、基础操作与常见使用问题解答",
            keywords = listOf("faq", "入门", "书源导入", "常见问题", "基础")
        ),
        HelpDocItem(
            id = "readMenuHelp",
            assetPath = "web/help/md/readMenuHelp.md",
            category = HelpCategory.BASIC,
            title = "阅读界面帮助",
            summary = "阅读页主菜单、排版、朗读及快捷操作说明",
            keywords = listOf("阅读", "菜单", "翻页", "朗读", "排版")
        ),
        HelpDocItem(
            id = "aiHelp",
            assetPath = "web/help/md/aiHelp.md",
            category = HelpCategory.BASIC,
            title = "AI 功能使用指南",
            summary = "AI 供应商配置、人格与预设、附件上传、内置工具、生图、联网搜索与语音通话说明",
            keywords = listOf(
                "ai", "agent", "对话", "模型", "供应商", "人格", "预设",
                "附件", "工具", "生图", "comfyui", "civitai", "联网搜索",
                "语音", "tts", "stt", "创作", "hermes"
            )
        ),
        HelpDocItem(
            id = "webDavHelp",
            assetPath = "web/help/md/webDavHelp.md",
            category = HelpCategory.BASIC,
            title = "WebDav 备份教程",
            summary = "坚果云等 WebDav 云盘配置与数据备份恢复步骤",
            keywords = listOf("webdav", "坚果云", "云备份", "恢复", "同步")
        ),
        HelpDocItem(
            id = "webDavBookHelp",
            assetPath = "web/help/md/webDavBookHelp.md",
            category = HelpCategory.BASIC,
            title = "WebDav 书籍教程",
            summary = "通过 WebDav 浏览、导入与管理远程书籍",
            keywords = listOf("webdav", "远程书籍", "网盘", "云书架")
        ),
        HelpDocItem(
            id = "storageHelp",
            assetPath = "storageHelp.md",
            category = HelpCategory.BASIC,
            title = "存储权限与目录说明",
            summary = "Android 公共存储子目录设置及本地书籍读写说明",
            keywords = listOf("存储", "权限", "目录", "本地书籍", "saf")
        ),

        // 规则与管理
        HelpDocItem(
            id = "SourceMBookHelp",
            assetPath = "web/help/md/SourceMBookHelp.md",
            category = HelpCategory.RULES,
            title = "书源管理帮助",
            summary = "书源列表标识含义、分组筛选、导入与批量校验说明",
            keywords = listOf("书源", "管理", "校验", "分组")
        ),
        HelpDocItem(
            id = "SourceMRssHelp",
            assetPath = "web/help/md/SourceMRssHelp.md",
            category = HelpCategory.RULES,
            title = "订阅源管理帮助",
            summary = "RSS 订阅源的管理、导入与使用方式",
            keywords = listOf("订阅", "rss", "发现")
        ),
        HelpDocItem(
            id = "replaceRuleHelp",
            assetPath = "web/help/md/replaceRuleHelp.md",
            category = HelpCategory.RULES,
            title = "替换净化帮助",
            summary = "正文内容替换与广告净化规则的配置与作用范围",
            keywords = listOf("替换", "净化", "去广告", "正则")
        ),
        HelpDocItem(
            id = "txtTocRuleHelp",
            assetPath = "web/help/md/txtTocRuleHelp.md",
            category = HelpCategory.RULES,
            title = "TXT 目录正则说明",
            summary = "本地 TXT 电子书分章识别正则的编写与管理",
            keywords = listOf("txt", "目录", "分章", "正则")
        ),
        HelpDocItem(
            id = "dictRuleHelp",
            assetPath = "web/help/md/dictRuleHelp.md",
            category = HelpCategory.RULES,
            title = "字典规则说明",
            summary = "正文选词查询与翻译字典规则的配置方法",
            keywords = listOf("字典", "翻译", "查词", "划词")
        ),
        HelpDocItem(
            id = "httpTTSHelp",
            assetPath = "web/help/md/httpTTSHelp.md",
            category = HelpCategory.RULES,
            title = "在线朗读规则说明",
            summary = "HTTP TTS 在线语音合成接口规则写法与参数",
            keywords = listOf("tts", "朗读", "听书", "语音", "http")
        ),

        // 规则编写与进阶开发
        HelpDocItem(
            id = "ruleHelp",
            assetPath = "web/help/md/ruleHelp.md",
            category = HelpCategory.DEVELOPMENT,
            title = "源规则帮助",
            summary = "书源/订阅源解析语法、CSS 选择器、JSONPath 与规则组合",
            keywords = listOf("书源编写", "规则", "css", "jsoup", "jsonpath")
        ),
        HelpDocItem(
            id = "debugHelp",
            assetPath = "web/help/md/debugHelp.md",
            category = HelpCategory.DEVELOPMENT,
            title = "书源调试帮助",
            summary = "搜索、发现、详情、目录与正文调试指令说明",
            keywords = listOf("调试", "debug", "书源", "发现", "详情")
        ),
        HelpDocItem(
            id = "jsHelp",
            assetPath = "web/help/md/jsHelp.md",
            category = HelpCategory.DEVELOPMENT,
            title = "JS 变量和函数",
            summary = "Rhino JS 引擎内置变量、java/source/cookie 扩展函数参考",
            keywords = listOf("js", "javascript", "rhino", "java", "ajax", "cookie")
        ),
        HelpDocItem(
            id = "regexHelp",
            assetPath = "web/help/md/regexHelp.md",
            category = HelpCategory.DEVELOPMENT,
            title = "正则表达式学习",
            summary = "常用正则元字符、量词、分组与匹配示例速查",
            keywords = listOf("regex", "正则", "匹配", "语法")
        ),
        HelpDocItem(
            id = "xpathHelp",
            assetPath = "web/help/md/xpathHelp.md",
            category = HelpCategory.DEVELOPMENT,
            title = "XPath 路径表达式详解",
            summary = "XPath 节点选取、谓语、轴与常用函数完整教程",
            keywords = listOf("xpath", "xml", "html", "节点", "路径")
        ),
        HelpDocItem(
            id = "ExtensionContentType",
            assetPath = "web/help/md/ExtensionContentType.md",
            category = HelpCategory.DEVELOPMENT,
            title = "扩展名与 MIME 类型对照",
            summary = "常见文件扩展名与 HTTP Content-Type 对照参考",
            keywords = listOf("mime", "content-type", "扩展名", "后缀")
        ),
        HelpDocItem(
            id = "ngJsSource",
            assetPath = "help/ng-js-source.md",
            category = HelpCategory.DEVELOPMENT,
            title = "NG JS 书源说明",
            summary = "单文件 JS 书源格式规范、接口签名、登录与段评说明",
            keywords = listOf("ng", "ng-js", "js书源", "脚本书源", "段评")
        ),

        // 更新与声明
        HelpDocItem(
            id = "updateLog",
            assetPath = "updateLog.md",
            category = HelpCategory.ABOUT,
            title = "更新日志",
            summary = "各版本功能更新与问题修复记录",
            keywords = listOf("版本", "更新", "changelog", "历史")
        ),
        HelpDocItem(
            id = "privacyPolicy",
            assetPath = "privacyPolicy.md",
            category = HelpCategory.ABOUT,
            title = "隐私政策",
            summary = "应用权限使用与隐私保护说明",
            keywords = listOf("隐私", "权限", "协议")
        ),
        HelpDocItem(
            id = "disclaimer",
            assetPath = "disclaimer.md",
            category = HelpCategory.ABOUT,
            title = "免责声明",
            summary = "开源阅读工具使用声明与责任界定",
            keywords = listOf("免责", "声明", "版权")
        ),
        HelpDocItem(
            id = "license",
            assetPath = "LICENSE.md",
            category = HelpCategory.ABOUT,
            title = "开源协议",
            summary = "项目开源许可协议原文",
            keywords = listOf("license", "开源", "许可", "gpl")
        )
    )

    fun findById(id: String?): HelpDocItem? {
        if (id.isNullOrBlank()) return null
        return docs.firstOrNull { it.id == id }
    }

    /**
     * 按关键词过滤帮助文档并按分类组织为扁平列表。
     * 支持空白分隔的多关键词 AND 匹配；提供 contentProvider 时同时检索正文内容。
     */
    fun filterAndGroup(
        query: String,
        contentProvider: ((HelpDocItem) -> String?)? = null
    ): List<HelpListEntry> {
        val tokens = query.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }

        val matched = if (tokens.isEmpty()) {
            docs
        } else {
            docs.filter { doc ->
                tokens.all { token -> matches(doc, token, contentProvider) }
            }
        }

        if (matched.isEmpty()) return emptyList()

        val grouped = matched.groupBy { it.category }
        val result = ArrayList<HelpListEntry>(matched.size + grouped.size)
        for (category in HelpCategory.entries) {
            val items = grouped[category] ?: continue
            result.add(HelpListEntry.Header(category, items.size))
            items.forEach { result.add(HelpListEntry.Doc(it)) }
        }
        return result
    }

    private fun matches(
        doc: HelpDocItem,
        token: String,
        contentProvider: ((HelpDocItem) -> String?)?
    ): Boolean {
        if (doc.title.contains(token, ignoreCase = true)) return true
        if (doc.summary.contains(token, ignoreCase = true)) return true
        if (doc.id.contains(token, ignoreCase = true)) return true
        if (doc.keywords.any { it.contains(token, ignoreCase = true) }) return true
        val content = contentProvider?.invoke(doc)
        if (!content.isNullOrEmpty() && content.contains(token, ignoreCase = true)) return true
        return false
    }
}
