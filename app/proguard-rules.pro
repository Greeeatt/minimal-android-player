# Media3 already publishes consumer rules for reflection and runtime components.
# Keep Media3/ExoPlayer class names stable while still allowing unused classes to be removed.
-keepnames class androidx.media3.** { *; }

# Android framework entry point and attributes used by platform/runtime reflection.
-keep class com.greeatt.minimalandroidplayer.PlayerActivity { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
