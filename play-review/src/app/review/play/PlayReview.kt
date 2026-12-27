package app.review.play

import android.app.Activity
import app.StoreReview
import app.utils.loggy
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * The review sheet of Google Play. The shared module finds this object by its class name
 * (`linkedStoreReview`), so keep the name and the package.
 */
internal object PlayReview : StoreReview {
    override fun ask(activity: Activity, mayShow: () -> Boolean) {
        val manager = ReviewManagerFactory.create(activity)
        manager.requestReviewFlow().addOnCompleteListener { request ->
            // Fails on a device without Google Play, among others. The app then stays quiet.
            if (!request.isSuccessful) loggy("PlayReview: no review sheet: ${request.exception}")
            else if (mayShow()) manager.launchReviewFlow(activity, request.result)
        }
    }
}
