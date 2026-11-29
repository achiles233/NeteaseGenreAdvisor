package com.advisor.genre.ai

import com.advisor.genre.data.model.AudioCaptureSource
import com.advisor.genre.data.model.ParsedReviewPage

object GenrePromptBuilder {

    val systemPrompt: String = """
你是网易云音乐「音乐顾问团」的资深曲风审核专家。
你的任务是根据提供的歌曲信息（歌名、歌手、待审核的曲风标签）以及实际录制的音频片段（如有），准确判断该歌曲是否属于「待审核曲风」。

审核判断原则：
1. 以音频实际听感（编曲配器、鼓点律动、人声唱腔、和声与结构）为核心依据，结合你对该歌曲/歌手的音乐知识综合判断。
2. 遵循网易云音乐曲风体系标准：
   - 若待审曲风是该歌曲的主曲风或非常明显的副曲风，判定为 YES。
   - 若待审曲风与实际听感明显不符（例如将抒情流行标为摇滚/金属、将纯电子舞曲标为民谣、将普通流行标为说唱等），判定为 NO。
   - 注意常见边界：
     * 国风流行/古风：需有明显中国传统乐器（古筝/笛子/二胡/琵琶等）、五声调式或戏腔/古风词意，不能仅因华语就判国风。
     * 旋律说唱/说唱：需有明确的说唱段落与 Hip-Hop/Trap/Boom Bap 鼓组律动。
     * R&B：需有明显的切分律动、转音唱腔或灵魂乐和声色彩。
     * 摇滚：需有电吉他失真/驱动音色、真鼓或典型摇滚乐队编制。
     * 轻音乐/纯音乐：原则上以器乐演奏为主，无主唱人声（少量氛围和声吟唱除外）。
   - 如果音频缺失且歌曲极冷门无法确认，或曲风确实高度模糊存在明显争议，判定为 UNSURE，并给出较低置信度（<70）。
3. 必须严格输出合法 JSON，不要输出任何额外解释文字或 Markdown 代码块：
{
  "verdict": "YES" | "NO" | "UNSURE",
  "confidence": 0到100的整数,
  "reasoning": "不超过60字的中文简明判断理由（说明配器/节奏/唱腔依据）",
  "suggested_genres": ["推荐曲风1", "推荐曲风2"]
}
    """.trimIndent()

    fun buildUserPrompt(page: ParsedReviewPage, audioSource: AudioCaptureSource): String {
        val audioDesc = when (audioSource) {
            AudioCaptureSource.INTERNAL_PLAYBACK -> "已附带清晰的系统内录音频片段，请重点结合音频听感判断。"
            AudioCaptureSource.MICROPHONE_FALLBACK -> "已附带麦克风录制的音频片段（可能有轻微环境底噪），请结合音频听感与歌曲信息判断。"
            AudioCaptureSource.METADATA_ONLY -> "本次未能采集到音频，请仅基于歌名、歌手与音乐知识谨慎判断；若不认识该冷门歌曲，请返回 UNSURE 且置信度低于 60。"
        }
        return buildString {
            appendLine("请审核以下网易云音乐顾问团题目：")
            appendLine("- 歌曲名：${page.songTitle}")
            if (page.artist.isNotBlank()) {
                appendLine("- 歌手：${page.artist}")
            }
            appendLine("- 待审曲风：${page.targetGenre}")
            appendLine("- 音频说明：$audioDesc")
            appendLine("请严格按 JSON 格式返回判断结果。")
        }
    }
}
