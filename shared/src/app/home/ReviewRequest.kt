package app.home

import app.preferences.Preferences.REVIEW_LAUNCHES
import app.preferences.set
import app.preferences.value

/** Whether launch number [launch] asks for a store review: the 2nd, the 5th and every 10th launch. */
private fun asksForReview(launch: Int): Boolean = launch == 2 || launch == 5 || launch % 10 == 0

/**
 * Counts one launch and calls [ask] when that launch may ask for a store review. The store decides
 * whether its review sheet shows, and it never tells the app. A null [ask] (see [app.utils.storeReview])
 * counts nothing.
 */
internal suspend fun countLaunchForReview(ask: (() -> Unit)?) {
    if (ask == null) return
    val launch = REVIEW_LAUNCHES.value() + 1
    REVIEW_LAUNCHES.set(launch)
    if (asksForReview(launch)) ask()
}
