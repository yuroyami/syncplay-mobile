package app.room.ui.rightcards

/**
 * Shortens [title] to its beginning and its ending, joined by an ellipsis, so that it fits a
 * measured text width. [fits] must measure the whole candidate with the font that draws it,
 * because a character count is not a width. In an odd split, the extra character goes to the
 * ending, where episode numbers are.
 */
internal fun abbreviateRosterFileName(title: String, fits: (String) -> Boolean): String {
    if (fits(title)) return title
    val ellipsis = "…"
    if (!fits(ellipsis)) return ""

    // UTF-16 offsets at code-point boundaries: a title may start or end with an emoji.
    val boundaries = mutableListOf(0)
    var offset = 0
    while (offset < title.length) {
        val pair = title[offset] in '\uD800'..'\uDBFF' && offset + 1 < title.length &&
            title[offset + 1] in '\uDC00'..'\uDFFF'
        offset += if (pair) 2 else 1
        boundaries += offset
    }
    val codePoints = boundaries.size - 1
    var low = 2 // The beginning and the ending each keep at least one code point.
    var high = codePoints - 1
    var result = ellipsis
    while (low <= high) {
        val retained = low + (high - low) / 2
        val prefix = retained / 2
        val suffix = retained - prefix
        val candidate = title.substring(0, boundaries[prefix]) + ellipsis +
            title.substring(boundaries[codePoints - suffix])
        if (fits(candidate)) {
            result = candidate
            low = retained + 1
        } else {
            high = retained - 1
        }
    }
    return result
}
