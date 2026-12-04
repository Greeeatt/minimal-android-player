# Media3 ships consumer rules for its public APIs. Keep app entry points and
# runtime metadata used by Android and Kotlin reflection.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class com.greeatt.minimalandroidplayer.PlayerActivity { *; }

# Preserve useful source locations in optimized release stack traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
