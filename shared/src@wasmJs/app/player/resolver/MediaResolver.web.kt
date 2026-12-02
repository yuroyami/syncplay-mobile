package app.player.resolver

/**
 * The web app has no media resolver, see [NoMediaResolver]. A site's own embed (a player, not a
 * URL) fits the browser better than a resolver.
 */
actual val mediaResolver: MediaResolver = NoMediaResolver
