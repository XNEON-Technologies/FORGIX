# XNEON FORGIX ProGuard / R8 rules

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep kotlinx.serialization descriptors used in core:model
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room entities and DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Apache Commons Compress optional deps & zstd-jni native callbacks
-keep class com.github.luben.zstd.** { *; }
-keep class org.brotli.dec.** { *; }
-dontwarn org.apache.commons.compress.compressors.pack200.**
-dontwarn org.tukaani.xz.**
-dontwarn javax.lang.model.**
-dontwarn java.lang.management.**
