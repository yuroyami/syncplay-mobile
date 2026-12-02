package app.home.components

/** What an update check can answer, and how two versions compare. */
object UpdateCheck {

    /** The outcome of one update check. */
    sealed interface Result {
        /** Nothing newer than what is installed. */
        data object UpToDate : Result

        /** A newer release exists; [version] is its tag and [url] its page. */
        data class Newer(val version: String, val url: String) : Result

        /** The release API could not be reached, or its answer made no sense. */
        data object Unreachable : Result
    }

    /**
     * Whether [candidate] is newer than [installed]. It compares the dotted versions number by
     * number, so 0.24.0 is newer than 0.9.9, which a string comparison gets wrong. Each part counts
     * by its leading digits, and a part without any counts as zero.
     */
    internal fun isNewer(candidate: String, installed: String): Boolean {
        val a = candidate.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val b = installed.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val left = a.getOrElse(i) { 0 }
            val right = b.getOrElse(i) { 0 }
            if (left != right) return left > right
        }
        return false
    }
}

/**
 * Asks for the newest release, or null on a platform without an update check. The iOS app has
 * none: the App Store brings the updates there, and an app from the App Store must not send
 * people to a download from another place. About shows the update row only when this is not null.
 */
expect val latestRelease: (suspend () -> UpdateCheck.Result)?
