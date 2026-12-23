# Called from C++ by name.
-keepclasseswithmembernames class * { native <methods>; }
-keepclassmembers class tv.gen.os.cinema.Room {
    boolean stopped();
    byte[] load(byte[]);
    byte[] next();
    void send(byte[]);
}
