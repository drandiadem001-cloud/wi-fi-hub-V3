-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve Room entities and generated implementations
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.**

# Preserve OkHttp and org.json
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.json.**
