package app.player.resolver

import SyncplayMobile.shared.KiteBuildConfig

/**
 * Only the exoOnly APK links the resolver module. EXOPLAYER_ONLY is a constant, so the Google Play
 * app and the full APK compile to [NoMediaResolver] alone, and R8 drops the lookup.
 */
actual val mediaResolver: MediaResolver by lazy {
    if (KiteBuildConfig.EXOPLAYER_ONLY) linkedMediaResolver() ?: NoMediaResolver else NoMediaResolver
}
