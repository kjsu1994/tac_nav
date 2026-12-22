# Keep JNI entry point for NOAA WMM2025 geomagnetic model
-keep class com.tacnav.MagneticModel {
    native <methods>;
}

# Keep Room entities/database constructors used via reflection
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class com.tacnav.** { *; }

# Keep MapLibre native callbacks and annotations
-keep class org.maplibre.android.** { *; }
-dontwarn org.maplibre.android.**
-keep class org.maplibre.geojson.** { *; }
-dontwarn com.google.errorprone.annotations.**

# Keep NGA MGRS and GeographicLib reflection/lookup tables
-keep class mil.nga.** { *; }
-keep class net.sf.geographiclib.** { *; }
