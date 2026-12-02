package app.player.resolver

/** The iOS app has no media resolver, see [NoMediaResolver]. A link reaches the player as it is. */
actual val mediaResolver: MediaResolver = NoMediaResolver
