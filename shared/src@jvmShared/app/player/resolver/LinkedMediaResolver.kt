package app.player.resolver

import app.utils.loggy

/** The class of the resolver module's resolver. The shared module does not depend on that module. */
private const val LINKED_RESOLVER = "app.player.resolver.pages.PageMediaResolver"

/**
 * The resolver of the resolver module, or null when the app does not link that module. Only the
 * desktop app and the exoOnly APK link it. A missing class is the normal case, so it logs nothing.
 */
internal fun linkedMediaResolver(): MediaResolver? = try {
    Class.forName(LINKED_RESOLVER).getField("INSTANCE").get(null) as MediaResolver
} catch (e: ClassNotFoundException) {
    null
} catch (e: ReflectiveOperationException) {
    loggy("MediaResolver: $LINKED_RESOLVER did not load: $e")
    null
} catch (e: ClassCastException) {
    loggy("MediaResolver: $LINKED_RESOLVER is not a MediaResolver: $e")
    null
} catch (e: LinkageError) {
    loggy("MediaResolver: $LINKED_RESOLVER did not link: $e")
    null
}
