package app.home.components

import SyncplayMobile.shared.KiteBuildConfig
import app.utils.httpClient
import app.utils.loggy
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Asks GitHub for the newest release, on every platform except iOS.
 *
 * The app ships as a direct download as well as through stores, and a direct download has nothing
 * else that tells the user about a new version. The check runs only when the user asks. It reports
 * the result and never downloads anything.
 */
internal object GitHubReleases {

    private const val LATEST = "https://api.github.com/repos/yuroyami/syncplay-mobile/releases/latest"

    suspend fun latest(): UpdateCheck.Result = try {
        val body = httpClient.get(LATEST).bodyAsText()
        val json = Json.parseToJsonElement(body).jsonObject
        val tag = json["tag_name"]?.jsonPrimitive?.content?.removePrefix("v").orEmpty()
        val url = json["html_url"]?.jsonPrimitive?.content.orEmpty()
        when {
            tag.isEmpty() || url.isEmpty() -> UpdateCheck.Result.Unreachable
            UpdateCheck.isNewer(tag, KiteBuildConfig.APP_VERSION) -> UpdateCheck.Result.Newer(tag, url)
            else -> UpdateCheck.Result.UpToDate
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        loggy("Update check failed: ${e.message}")
        UpdateCheck.Result.Unreachable
    }
}

actual val latestRelease: (suspend () -> UpdateCheck.Result)? = GitHubReleases::latest
