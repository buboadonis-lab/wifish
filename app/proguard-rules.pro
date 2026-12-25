# Keep Room entities and generated database classes
-keep class com.wifish.app.data.** { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase {
    abstract <methods>;
}
# Keep enums
-keepclassmembers enum com.wifish.app.model.** { *; }
