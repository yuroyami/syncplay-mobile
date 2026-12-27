package app

import android.app.Activity
import app.utils.loggy

/** The class of the play-review module's sheet. The shared module does not depend on that module. */
private const val LINKED_REVIEW = "app.review.play.PlayReview"

/** The review sheet of an app store. The play-review module implements it for Google Play. */
interface StoreReview {
    /**
     * Asks the store for its review sheet. The store answers later, so [mayShow] is read again
     * right before the sheet opens. The store can also decide to show nothing.
     */
    fun ask(activity: Activity, mayShow: () -> Boolean)
}

/**
 * The review sheet of the play-review module, or null when the app does not link that module. The
 * exoOnly APK does not link it. A missing class is the normal case there, so it logs nothing.
 */
internal fun linkedStoreReview(): StoreReview? = try {
    Class.forName(LINKED_REVIEW).getField("INSTANCE").get(null) as StoreReview
} catch (e: ClassNotFoundException) {
    null
} catch (e: ReflectiveOperationException) {
    loggy("StoreReview: $LINKED_REVIEW did not load: $e")
    null
} catch (e: LinkageError) {
    loggy("StoreReview: $LINKED_REVIEW did not link: $e")
    null
}
