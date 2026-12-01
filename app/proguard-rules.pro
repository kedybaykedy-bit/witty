# gomobile bridge: JNI resolves native methods by exact class and method name.
-keep class wabridge.** { *; }
-keep class go.** { *; }
-dontwarn wabridge.**
-dontwarn go.**
