package app.home

import app.preferences.Preferences.REVIEW_LAUNCHES
import app.preferences.set
import app.preferences.value

/** The launches that ask for a store review. The first launch never asks, and later asks are rare. */
private val reviewLaunches = setOf(2, 10, 30)

/**
 * Counts one launch and calls [ask] when that launch may ask for a store review. The store decides
 * whether its review sheet shows, and it never tells the app. A null [ask] (see [app.utils.storeReview])
 * counts nothing.
 */
internal suspend fun countLaunchForReview(ask: (() -> Unit)?) {
    if (ask == null) return
    val launch = REVIEW_LAUNCHES.value() + 1
    REVIEW_LAUNCHES.set(launch)
    if (launch in reviewLaunches) ask()
}
