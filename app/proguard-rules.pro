# QuickJS JNI looks up bindings by their JVM names.
-keep class com.dokar.quickjs.** { *; }

# Preference and backup formats use the original enum constants.
-keepclassmembers enum com.liulian.writing.** {
    public static final ** *;
}
