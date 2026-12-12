package app.klipy

import app.preferences.Preferences.KLIPY_FAVORITES
import app.preferences.update
import app.preferences.value
import app.utils.urlPath
import kotlin.concurrent.Volatile
import kotlinx.serialization.json.Json

/**
 * The favourite GIFs and stickers from Klipy (the GIF service of the chat's GIF panel). Each
 * entry is one JSON [KlipyMedia] in [KLIPY_FAVORITES].
 *
 * The link identifies an entry. The GIF panel knows an item's Klipy id, but a chat message
 * carries only the link, so the link is the one thing that both places can compare. A favourite
 * saved by an older version also holds the larger file that chat sent then ([KlipyMedia.fullUrl]),
 * so both links count, and the panel also compares the Klipy id.
 */
object KlipyFavorites {

    /** The last stored set and its entries, so a read with no change in between decodes nothing. */
    @Volatile
    private var decoded: Pair<Set<String>, List<KlipyMedia>>? = null

    /** The stored entries, one for each Klipy id, so the panel's grid never gets the same key twice. */
    fun load(): List<KlipyMedia> = entriesOf(KLIPY_FAVORITES.value())

    fun links(): Set<String> = load().flatMapTo(HashSet()) { it.allLinks() }

    /** Whether [stored] holds [media]: the same link, or the same Klipy id. A favourite from chat has no Klipy id. */
    fun holds(stored: List<KlipyMedia>, media: KlipyMedia): Boolean = stored.any { it.isSameAs(media) }

    /** Adds [media] once and returns the entries after the change. */
    suspend fun add(media: KlipyMedia): List<KlipyMedia> = entriesOf(
        KLIPY_FAVORITES.update { stored -> if (holds(entriesOf(stored), media)) stored else stored + Json.encodeToString(media) },
    )

    suspend fun remove(link: String): List<KlipyMedia> = removeWhere { link in it.allLinks() }

    /** Removes every entry for [media], under its link or its Klipy id, and returns the entries after the change. */
    suspend fun remove(media: KlipyMedia): List<KlipyMedia> = removeWhere { it.isSameAs(media) }

    private suspend fun removeWhere(match: (KlipyMedia) -> Boolean): List<KlipyMedia> = entriesOf(
        KLIPY_FAVORITES.update { stored ->
            stored.filter { json -> runCatching { !match(Json.decodeFromString<KlipyMedia>(json)) }.getOrDefault(true) }.toSet()
        },
    )

    private fun entriesOf(stored: Set<String>): List<KlipyMedia> {
        decoded?.let { (set, entries) -> if (set == stored) return entries }
        val entries = stored.mapNotNull { json -> runCatching { Json.decodeFromString<KlipyMedia>(json) }.getOrNull() }.distinctBy { it.id }
        decoded = stored to entries
        return entries
    }

    /** A Klipy id is positive. A favourite made from a chat link has a negative id of its own. */
    fun KlipyMedia.isSameAs(other: KlipyMedia): Boolean = allLinks().any { it in other.allLinks() } || (id > 0 && id == other.id)

    /** The links that stand for this entry: the one that chat sends, and the older larger file if there is one. */
    private fun KlipyMedia.allLinks(): List<String> = listOf(previewUrl, fullUrl).filter { it.isNotEmpty() }

    /**
     * A favourite made from a chat link, which has no Klipy id or slug. The id is negative, so it
     * never matches a real Klipy id in the panel's grid keys. A `.webp` link is a sticker, because
     * the panel sends stickers as WebP and GIFs as GIF.
     */
    fun fromChatLink(link: String): KlipyMedia = KlipyMedia(
        id = idForLink(link),
        previewUrl = link,
        type = if (urlPath(link).endsWith(".webp", ignoreCase = true)) KlipyMediaType.STICKER else KlipyMediaType.GIF,
    )

    /** A negative id made from [link], for an entry with no Klipy id. Two links never share it in practice. */
    internal fun idForLink(link: String): Long = -(linkHash(link) and Long.MAX_VALUE) - 1

    /** A 64-bit FNV-1a hash, so the id is the same on every platform and every launch. */
    private fun linkHash(link: String): Long {
        var hash = -0x340d631b7bdddcdbL
        for (char in link) hash = (hash xor char.code.toLong()) * 0x100000001b3L
        return hash
    }
}
