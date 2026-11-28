package org.telegram.messenger.forkgram

internal object PodcastTimecodes {
    const val MAX_SECONDS = 7 * 24 * 60 * 60
    private const val MAX_MATCHES = 100
    private val pattern = Regex("""(?<![\p{L}\p{N}\p{M}_:/@?=&%])(?:([0-9]{1,3}):)?([0-9]{1,3}):([0-5][0-9])(?![\p{L}\p{N}\p{M}_:/@?=&%])""")

    data class Match(val start: Int, val end: Int, val seconds: Int)
    data class Chapter(val seconds: Int, val title: String)

    private val chapterPrefix = Regex("""^[\s•*→\[\(\-–—]*(?:[0-9]{1,3}[.)]\s+)?[\[(]?$""")
    private val chapterTitlePrefix = Regex("""^[\s\])\-–—:|•]+""")
    private val chapterTitleSuffix = Regex("""\s[\-–—:|]\s*[\[(]?$""")
    private val chapterEnd = Regex("""^[\s\]).!?]*$""")
    private val markdownLink = Regex("""\[([^\[\]\n]+)]\((?:https?://[^\s)]+)\)""")

    fun chapters(description: String?, duration: Int): List<Chapter> {
        val text = description ?: return emptyList()
        val starts = mutableSetOf<Int>()
        return find(text, duration).mapNotNull { match ->
            val lineStart = if (match.start == 0) 0 else text.lastIndexOf('\n', match.start - 1) + 1
            val lineEnd = text.indexOf('\n', match.end).takeIf { it >= 0 } ?: text.length
            val before = text.substring(lineStart, match.start)
            val after = text.substring(match.end, lineEnd)
            val label = when {
                chapterPrefix.matches(before) -> after.replaceFirst(chapterTitlePrefix, "")
                chapterEnd.matches(after) && chapterTitleSuffix.containsMatchIn(before) ->
                    before.replace(chapterTitleSuffix, "").trimStart(' ', '\t', '•', '*', '-', '–', '—')
                else -> return@mapNotNull null
            }
            val title = markdownLink.replace(label.trim()) { it.groupValues[1] }
            if (title.isEmpty() || !starts.add(match.seconds)) return@mapNotNull null
            Chapter(match.seconds, title)
        }.sortedBy(Chapter::seconds)
    }

    fun currentChapter(chapters: List<Chapter>, seconds: Int): Chapter? {
        val found = chapters.binarySearchBy(seconds, selector = Chapter::seconds)
        return chapters.getOrNull(if (found >= 0) found else -found - 2)
    }

    fun find(text: String, duration: Int): List<Match> {
        val limit = duration.takeIf { it in 1..MAX_SECONDS } ?: MAX_SECONDS
        return pattern.findAll(text).mapNotNull { result ->
            val hours = result.groups[1]?.value?.toInt()
            val minutesText = result.groupValues[2]
            val minutes = minutesText.toInt()
            if (hours != null && (minutesText.length != 2 || minutes >= 60)) return@mapNotNull null
            val seconds = (hours ?: 0) * 3600 + minutes * 60 + result.groupValues[3].toInt()
            if (seconds > limit) return@mapNotNull null
            Match(result.range.first, result.range.last + 1, seconds)
        }.take(MAX_MATCHES).toList()
    }
}
