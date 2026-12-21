package app.player.resolver

/** The desktop app links the resolver module. A test run of this module alone has no resolver. */
actual val mediaResolver: MediaResolver by lazy { linkedMediaResolver() ?: NoMediaResolver }
