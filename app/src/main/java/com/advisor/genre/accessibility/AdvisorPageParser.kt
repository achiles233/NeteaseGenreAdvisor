package com.advisor.genre.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.advisor.genre.data.model.AppSettings
import com.advisor.genre.data.model.ParsedReviewPage

object AdvisorPageParser {

    /**
     * Common NetEase Cloud Music genre taxonomy keywords (level-1 & level-2)
     * used for heuristic detection when UI IDs vary across H5/native updates.
     */
    private val knownGenreKeywords = listOf(
        "流行", "华语流行", "欧美流行", "日系流行", "韩系流行", "独立流行", "合成器流行", "电子流行", "国风流行",
        "摇滚", "另类摇滚", "独立摇滚", "硬摇滚", "迷幻摇滚", "后摇", "朋克", "流行朋克", "金属", "重金属",
        "电子", "舞曲", "浩室", "电音", "氛围", "蒸汽波", "回响贝斯", "未来贝斯", "恍惚", "科技舞曲", "EDM", "House", "Techno", "Trance", "Dubstep", "Trap", "Lo-Fi",
        "说唱", "嘻哈", "旋律说唱", "陷阱说唱", "老派说唱", "爵士说唱", "硬核说唱", "Hip-Hop", "Rap", "Boom Bap",
        "R&B", "灵魂乐", "节奏布鲁斯", "Soul", "Funk", "放克", "蓝调", "布鲁斯", "Blues",
        "民谣", "城市民谣", "当代民谣", "独立民谣", "乡村", "Country", "Folk",
        "爵士", "平滑爵士", "融合爵士", "波萨诺瓦", "Jazz", "Bossa Nova",
        "古典", "交响乐", "室内乐", "歌剧", "新古典", "Classical",
        "轻音乐", "纯音乐", "新世纪", "器乐", "钢琴", "治愈", "New Age",
        "古风", "国风", "中国风", "戏腔", "民乐", "民族",
        "雷鬼", "拉丁", "世界音乐", "ACG", "二次元", "动漫", "游戏", "影视原声", "原声", "OST", "儿歌"
    )

    private val genreQuoteRegex = Regex("[「『【\"'《]([^」』】\"'》]{1,16})[」』】\"'》]")
    private val isGenreQuestionRegex = Regex("(曲风|风格|流派|属于|是否为|是不是)")
    private val ignoreUiTexts = setOf(
        "返回", "关闭", "分享", "更多", "播放", "暂停", "顾问团", "音乐顾问团",
        "曲风审核", "歌曲曲风审核", "个人中心", "云小编个人中心", "当前歌曲曲风",
        "暂无歌词", "规则", "任务", "我的", "首页", "提交", "下一首", "上一首",
        "听歌识曲", "纠错", "反馈", "帮助", "确定", "取消"
    )

    private val builtInYesKeywords = listOf("同意", "正确")
    private val builtInNoKeywords = listOf("否决", "错误")
    private val builtInUnsureKeywords = listOf("跳过", "不确定")

    private data class FlatNode(
        val text: String,
        val contentDesc: String,
        val viewId: String,
        val className: String,
        val clickable: Boolean,
        val bounds: Rect
    ) {
        val effectiveText: String get() = text.ifBlank { contentDesc }.trim()
    }

    fun parse(root: AccessibilityNodeInfo?, settings: AppSettings): ParsedReviewPage? {
        if (root == null) return null

        val nodes = mutableListOf<FlatNode>()
        collectNodes(root, nodes, depth = 0, maxDepth = 40)
        if (nodes.isEmpty()) return null

        val yesKeys = (builtInYesKeywords + parseKeywords(settings.yesButtonKeywords)).distinct()
        val noKeys = (builtInNoKeywords + parseKeywords(settings.noButtonKeywords)).distinct()
        val unsureKeys = (builtInUnsureKeywords + parseKeywords(settings.unsureButtonKeywords)).distinct()

        val yesNode = findActionButton(nodes, yesKeys)
        val noNode = findActionButton(nodes, noKeys)
        val unsureNode = findActionButton(nodes, unsureKeys)

        // Must have at least both Yes and No buttons to be considered a genre yes/no review screen
        if (yesNode == null || noNode == null) return null

        val visibleTexts = nodes
            .map { it.effectiveText }
            .filter { it.isNotBlank() && it.length <= 80 }
            .distinct()

        val allButtonKeys = yesKeys + noKeys + unsureKeys
        val targetGenre = extractTargetGenre(nodes, allButtonKeys) ?: return null
        val (songTitle, artist) = extractSongAndArtist(
            nodes = nodes,
            targetGenre = targetGenre,
            buttonTexts = allButtonKeys.toSet()
        )

        if (songTitle.isBlank()) return null

        return ParsedReviewPage(
            songTitle = songTitle,
            artist = artist,
            targetGenre = targetGenre,
            yesBounds = yesNode.bounds,
            noBounds = noNode.bounds,
            unsureBounds = unsureNode?.bounds,
            rawTexts = visibleTexts
        )
    }

    private fun extractTargetGenre(nodes: List<FlatNode>, buttonKeywords: List<String>): String? {
        // 0. Exact NetEase "歌曲曲风审核" WebView layout:
        //    [TextView] text="当前歌曲曲风" followed immediately by [TextView] text="<genre>"
        for (i in nodes.indices) {
            val t = nodes[i].effectiveText
            if (t == "当前歌曲曲风" || t == "待审曲风" || t == "歌曲曲风") {
                val anchorBottom = nodes[i].bounds.bottom
                // Look at the next few nodes for the genre value directly below this label
                for (j in (i + 1) until minOf(i + 4, nodes.size)) {
                    val candidate = nodes[j]
                    val ct = candidate.effectiveText
                    if (ct.isBlank() || ct.length > 24) continue
                    if (ignoreUiTexts.contains(ct)) continue
                    if (buttonKeywords.any { it.equals(ct, ignoreCase = true) }) break
                    if (ct.matches(Regex("^\\d{1,2}:\\d{2}$"))) continue
                    if (candidate.bounds.top >= anchorBottom - 20 && candidate.bounds.top <= anchorBottom + 300) {
                        return ct
                    }
                }
            }
        }

        // 1. Look for quoted genre inside a question prompt e.g. 这首歌的曲风是「流行」吗？
        for (n in nodes) {
            val t = n.effectiveText
            if (t.isBlank()) continue
            if (isGenreQuestionRegex.containsMatchIn(t)) {
                val match = genreQuoteRegex.find(t)
                if (match != null) {
                    val candidate = match.groupValues[1].trim()
                    if (candidate.isNotBlank() && candidate.length <= 16) return candidate
                }
            }
        }

        // 2. Look for a standalone tag/pill node whose text exactly or closely matches known NetEase genres
        for (n in nodes) {
            val t = n.effectiveText
            if (t.isBlank() || t.length > 20) continue
            if (buttonKeywords.any { it.equals(t, ignoreCase = true) }) continue
            val clean = t.removePrefix("#").removePrefix("曲风：").removePrefix("曲风:").trim()
            if (knownGenreKeywords.any { clean.equals(it, ignoreCase = true) }) {
                return clean
            }
        }

        // 3. Fallback: text containing "曲风：" or "流派："
        for (n in nodes) {
            val t = n.effectiveText
            val prefixes = listOf("待审曲风：", "待审曲风:", "当前曲风：", "当前曲风:", "曲风：", "曲风:")
            for (p in prefixes) {
                if (t.startsWith(p) && t.length > p.length) {
                    return t.removePrefix(p).trim().take(20)
                }
            }
        }

        // 4. Fallback: node containing a known genre keyword inside a short label
        for (n in nodes) {
            val t = n.effectiveText
            if (t.length in 2..14 && !isGenreQuestionRegex.containsMatchIn(t)) {
                val matched = knownGenreKeywords.firstOrNull { t.contains(it, ignoreCase = true) }
                if (matched != null) return t
            }
        }

        return null
    }

    private fun extractSongAndArtist(
        nodes: List<FlatNode>,
        targetGenre: String,
        buttonTexts: Set<String>
    ): Pair<String, String> {
        val candidates = nodes.filter { n ->
            val t = n.effectiveText
            t.isNotBlank() &&
                t.length in 1..60 &&
                !t.equals(targetGenre, ignoreCase = true) &&
                !buttonTexts.any { it.equals(t, ignoreCase = true) } &&
                !ignoreUiTexts.contains(t) &&
                !isGenreQuestionRegex.containsMatchIn(t) &&
                !t.matches(Regex("^\\d{1,2}:\\d{2}$")) && // timestamps like 01:23
                !t.matches(Regex("^\\d+/\\d+$")) && // progress like 3/20
                !t.contains("今日审核") &&
                !t.contains("今日已审核") &&
                !t.contains("完成可得") &&
                !t.contains("准确率") &&
                !t.contains("剩余")
        }

        // Prefer nodes that have viewId hints like song / title / name / artist / singer
        val idSong = candidates.firstOrNull {
            val id = it.viewId.lowercase()
            id.contains("song") || id.contains("title") || id.contains("music_name")
        }?.effectiveText

        val idArtist = candidates.firstOrNull {
            val id = it.viewId.lowercase()
            id.contains("artist") || id.contains("singer") || id.contains("author")
        }?.effectiveText

        if (!idSong.isNullOrBlank()) {
            return idSong to (idArtist ?: "")
        }

        // Handle combined format like "歌名 - 歌手"
        val combined = candidates.firstOrNull { it.effectiveText.contains(" - ") }?.effectiveText
        if (combined != null) {
            val parts = combined.split(" - ", limit = 2)
            return parts[0].trim() to parts.getOrElse(1) { "" }.trim()
        }

        // Fallback: top-to-bottom non-boilerplate text nodes
        val sortedByTop = candidates.sortedBy { it.bounds.top }
        val song = sortedByTop.getOrNull(0)?.effectiveText ?: ""
        val artist = sortedByTop.getOrNull(1)?.effectiveText ?: ""
        return song to artist
    }

    private fun findActionButton(nodes: List<FlatNode>, keywords: List<String>): FlatNode? {
        // Exact match first, preferring clickable nodes
        val exactMatches = nodes.filter { n ->
            val t = n.effectiveText
            t.isNotBlank() && keywords.any { t.equals(it, ignoreCase = true) }
        }
        if (exactMatches.isNotEmpty()) {
            return exactMatches.firstOrNull { it.clickable } ?: exactMatches.first()
        }

        // Contains match for slightly verbose buttons like "曲风正确" / "曲风错误"
        val partialMatches = nodes.filter { n ->
            val t = n.effectiveText
            t.length in 2..8 && keywords.any { t.contains(it, ignoreCase = true) }
        }
        return partialMatches.firstOrNull { it.clickable } ?: partialMatches.firstOrNull()
    }

    private fun parseKeywords(csv: String): List<String> =
        csv.split(",", "，", "/", "|")
            .map { it.trim() }
            .filter { it.isNotBlank() }

    private fun collectNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<FlatNode>,
        depth: Int,
        maxDepth: Int
    ) {
        if (depth > maxDepth) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val text = node.text?.toString().orEmpty()
        val desc = node.contentDescription?.toString().orEmpty()
        val viewId = node.viewIdResourceName.orEmpty()
        val cls = node.className?.toString().orEmpty()

        if ((text.isNotBlank() || desc.isNotBlank()) && rect.width() > 0 && rect.height() > 0) {
            out.add(
                FlatNode(
                    text = text,
                    contentDesc = desc,
                    viewId = viewId,
                    className = cls,
                    clickable = node.isClickable,
                    bounds = rect
                )
            )
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, out, depth + 1, maxDepth)
        }
    }

    /**
     * Built-in Node Tree Debugger: produces a readable dump of the current NetEase window
     * so users can inspect H5/native nodes and customize matching keywords if UI changes.
     */
    fun dumpNodeTree(root: AccessibilityNodeInfo?): String {
        if (root == null) return "（当前未检测到活动窗口根节点，请先切换到网易云音乐页面）"
        val sb = StringBuilder()
        sb.appendLine("=== 窗口控件树抓取 ===")
        sb.appendLine("Package: ${root.packageName}")
        dumpRecursive(root, sb, depth = 0, maxDepth = 30)
        return sb.toString()
    }

    private fun dumpRecursive(
        node: AccessibilityNodeInfo,
        sb: StringBuilder,
        depth: Int,
        maxDepth: Int
    ) {
        if (depth > maxDepth) return
        val text = node.text?.toString()?.replace("\n", " ").orEmpty()
        val desc = node.contentDescription?.toString()?.replace("\n", " ").orEmpty()
        val id = node.viewIdResourceName?.substringAfterLast("/").orEmpty()
        val cls = node.className?.toString()?.substringAfterLast(".").orEmpty()
        val rect = Rect()
        node.getBoundsInScreen(rect)

        val interesting = text.isNotBlank() || desc.isNotBlank() || id.isNotBlank() || node.isClickable
        if (interesting) {
            val indent = "  ".repeat(depth.coerceAtMost(12))
            sb.append(indent)
            sb.append("[$cls]")
            if (id.isNotBlank()) sb.append(" id=$id")
            if (text.isNotBlank()) sb.append(" text=\"$text\"")
            if (desc.isNotBlank()) sb.append(" desc=\"$desc\"")
            if (node.isClickable) sb.append(" (clickable)")
            sb.appendLine(" bounds=[${rect.left},${rect.top},${rect.right},${rect.bottom}]")
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            dumpRecursive(child, sb, depth + 1, maxDepth)
        }
    }
}
