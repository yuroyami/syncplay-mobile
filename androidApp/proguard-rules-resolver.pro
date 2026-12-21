# =============================================================================
# The R8 rules of the media resolver (the resolver module). Only the exoOnly
# build links that module. scripts/android_release.py adds this file to
# proguard-rules.pro for that build, and puts the old file back afterwards.
# =============================================================================

# The shared module finds the resolver by its class name.
-keep class app.player.resolver.pages.** { *; }

# =============================================================================
# NewPipe Extractor pulls in Mozilla Rhino to run the YouTube cipher script.
# Rhino's JavaToJSONConverters references java.beans.* APIs, which Android does
# not have. Rhino uses them only on a JVM that has the beans package, so the
# warnings are suppressed. Keep the Rhino runtime, because its JS-to-Java
# bridge uses reflection.
# =============================================================================
-dontwarn java.beans.**
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keepclassmembers class org.mozilla.javascript.** { *; }

# NewPipe Extractor uses Jackson and reflection on its model classes.
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn org.nibor.autolink.**
-dontwarn nl.altindag.ssl.**
