package app.home.components

import app.utils.Platform
import com.mikepenz.aboutlibraries.Libs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** One row of the licences screen. [text] is the full licence text, or null when there is none. */
data class LicenceRow(
    val name: String,
    val version: String?,
    val licence: String,
    val url: String?,
    val text: String?,
)

/**
 * The target names that the licence list uses for [this] platform. The file has no iOS target:
 * `metadata` holds the libraries of the common code and of the iOS code, which is what iOS links.
 */
private fun Platform.licenceTargets(): Set<String> = when (this) {
    Platform.Android -> setOf("android")
    Platform.Desktop -> setOf("desktop")
    Platform.Web -> setOf("wasmJs")
    Platform.IOS -> setOf("metadata")
}

/**
 * The artifacts whose native code the ExoPlayer-only build strips (see EXO_ONLY_DROPPED in
 * scripts/android_release.py), so that build does not list them.
 */
private val fullBuildOnly = setOf(
    "io.github.yuroyami:libmpvkt",
    "io.github.yuroyami:libmpvkt-native",
    "io.github.yuroyami:libmpvkt-view",
    "io.github.yuroyami:kiteffmpeg",
    "io.github.yuroyami:kiteplayer-libass",
)

/**
 * The rows for the running build: the hand-written entries first, then every library of the
 * running target, by name. [json] is the file that scripts/licences.py writes. [extra] is the list
 * of a linked media resolver ([app.player.resolver.MediaResolver.licences]) in the same format,
 * or null. Its libraries can use the licence texts of [json].
 */
fun licenceRows(json: String, platform: Platform, exoOnly: Boolean, extra: String? = null): List<LicenceRow> {
    val libs = Libs.Builder().withJson(if (extra == null) json else merged(json, extra)).build()
    val texts = libs.licenses.associate { it.hash to it.licenseContent }
    val handWritten = handWrittenAttributions(platform, exoOnly).map {
        LicenceRow(it.name, null, it.licence, it.url, it.licenceId?.let(texts::get))
    }
    val targets = platform.licenceTargets()
    val generated = libs.libraries
        .filter { lib -> lib.targets.any { it in targets } }
        .filter { lib -> !(exoOnly && lib.uniqueId in fullBuildOnly) }
        .sortedBy { it.name.lowercase() }
        .map { lib ->
            LicenceRow(
                name = lib.name,
                version = lib.artifactVersion,
                licence = lib.licenses.joinToString { it.name }.ifEmpty { "Not stated" },
                url = lib.website,
                text = lib.licenses.mapNotNull { it.licenseContent }.distinct().joinToString("\n\n").ifBlank { null },
            )
        }
    return handWritten + generated
}

/** One licence list with the libraries and the licences of both [json] and [extra]. */
private fun merged(json: String, extra: String): String {
    val base = Json.parseToJsonElement(json).jsonObject
    val more = Json.parseToJsonElement(extra).jsonObject
    fun JsonObject.libraries() = get("libraries")?.jsonArray.orEmpty()
    fun JsonObject.licences() = get("licenses")?.jsonObject.orEmpty()
    return JsonObject(
        mapOf(
            "libraries" to JsonArray(base.libraries() + more.libraries()),
            "licenses" to JsonObject(base.licences() + more.licences()),
        ),
    ).toString()
}
