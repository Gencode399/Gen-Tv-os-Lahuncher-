# Called from C++ by name.
-keepclasseswithmembernames class * { native <methods>; }
-keepclassmembers class tv.gen.os.cinema.Room {
    boolean stopped();
    byte[] load(byte[]);
    byte[] next();
    void send(byte[]);
}

# AIDL stubs and third-party providers use these classes through Parcelable CREATORs.
-keep class tv.projectivy.plugin.wallpaperprovider.api.** { *; }

# The store parses the signed F-Droid index with Gson. Reflection-based parsing must
# never be re-named or stripped, or the release build loses the store catalogue.
-keep class com.google.gson.** { *; }
-keep class tv.gen.os.store.** { *; }
-dontwarn okhttp3.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
