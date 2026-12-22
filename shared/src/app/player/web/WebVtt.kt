package app.player.web

/**
 * Turns a subtitle file into WebVTT, the only subtitle format a browser reads. It knows SubRip,
 * WebVTT and the plain text of SSA and ASS. Null when [text] holds no cue that it can read.
 */
internal fun webVttOf(text: String, extension: String): String? {
    val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
    return when (extension.lowercase()) {
        "ass", "ssa" -> assToVtt(lines)
        else -> if (lines.startsWith("WEBVTT")) lines else srtToVtt(lines)
    }
}

/** The times of a SubRip cue. Some files leave the hours out or write a dot before the milliseconds. */
private val SRT_TIMES = Regex("""^\s*((?:\d+:)?\d{1,2}:\d{1,2}[,.]\d{1,3})\s*-->\s*((?:\d+:)?\d{1,2}:\d{1,2}[,.]\d{1,3})""")

private fun srtToVtt(text: String): String? {
    val lines = text.split('\n')
    val cues = ArrayList<String>()
    var at = 0
    while (at < lines.size) {
        val times = SRT_TIMES.find(lines[at++]) ?: continue
        val start = vttTime(times.groupValues[1]) ?: continue
        val end = vttTime(times.groupValues[2]) ?: continue
        val words = ArrayList<String>()
        while (at < lines.size && lines[at].isNotBlank()) words += lines[at++]
        if (words.isNotEmpty()) cues += cue(start, end, words.joinToString("\n"))
    }
    return vttOf(cues)
}

/** Formatting commands of ASS, such as `{\i1}`. */
private val ASS_TAGS = Regex("""\{[^}]*\}""")

/** Reads the `Dialogue:` lines. The `Format:` line of the events names the columns, and Text is always the last. */
private fun assToVtt(text: String): String? {
    var columns = listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
    var inEvents = false
    val cues = ArrayList<Pair<String, String>>()
    for (line in text.split('\n')) {
        when {
            line.startsWith("[") -> inEvents = line.trim().equals("[Events]", ignoreCase = true)
            !inEvents -> Unit
            line.startsWith("Format:") -> columns = line.removePrefix("Format:").split(',').map { it.trim().lowercase() }
            line.startsWith("Dialogue:") -> {
                val parts = line.removePrefix("Dialogue:").split(',', limit = columns.size)
                val start = parts.getOrNull(columns.indexOf("start"))?.let(::vttTime) ?: continue
                val end = parts.getOrNull(columns.indexOf("end"))?.let(::vttTime) ?: continue
                val words = parts.getOrNull(columns.indexOf("text")).orEmpty()
                    .replace(ASS_TAGS, "").replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ")
                    .lines().filter { it.isNotBlank() }.joinToString("\n") { it.trim() }
                if (words.isNotEmpty()) cues += start to cue(start, end, words)
            }
        }
    }
    // ASS events may stand in any order, and WebVTT wants them by start time.
    return vttOf(cues.sortedBy { it.first }.map { it.second })
}

private fun vttOf(cues: List<String>): String? =
    if (cues.isEmpty()) null else cues.joinToString(separator = "\n\n", prefix = "WEBVTT\n\n", postfix = "\n")

/** An arrow inside the text would end the cue. */
private fun cue(start: String, end: String, words: String) = "$start --> $end\n${words.replace("-->", "->")}"

/** `1:02:03,4` or `02:03.45` as `01:02:03.400`, or null when it is no time. */
private fun vttTime(raw: String): String? {
    val parts = raw.trim().replace(',', '.').split(':')
    if (parts.size !in 2..3) return null
    val seconds = parts.last().split('.')
    val whole = seconds[0].toIntOrNull() ?: return null
    val millis = seconds.getOrElse(1) { "0" }.padEnd(3, '0').take(3).toIntOrNull() ?: return null
    val minutes = parts[parts.size - 2].toIntOrNull() ?: return null
    val hours = if (parts.size == 3) parts[0].toIntOrNull() ?: return null else 0
    fun two(value: Int) = value.toString().padStart(2, '0')
    return "${two(hours)}:${two(minutes)}:${two(whole)}.${millis.toString().padStart(3, '0')}"
}
