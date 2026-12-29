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
