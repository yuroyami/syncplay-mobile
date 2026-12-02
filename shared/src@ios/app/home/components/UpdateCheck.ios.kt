package app.home.components

/** The iOS app has no update check: the App Store brings the updates. */
actual val latestRelease: (suspend () -> UpdateCheck.Result)? = null
