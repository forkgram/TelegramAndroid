package org.telegram.messenger.forkgram

internal object PodcastTimecodes {
    const val MAX_SECONDS = 7 * 24 * 60 * 60
    private const val MAX_MATCHES = 100
    private val pattern = Regex("""(?<![\p{L}\p{N}\p{M}_:/@?=&%])(?:([0-9]{1,3}):)?([0-9]{1,3}):([0-5][0-9])(?![\p{L}\p{N}\p{M}_:/@?=&%])""")

    data class Match(val start: Int, val end: Int, val seconds: Int)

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
