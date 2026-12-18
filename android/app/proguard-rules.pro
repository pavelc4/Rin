# Rust JNI resolves Java native methods by exact name.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class com.rin.RinLib { *; }
-keep class com.rin.rpkg.RpkgLib { *; }

# libsu exposes its shell through reflection-free AIDL but keeps service hooks.
-keep class com.topjohnwu.superuser.** { *; }
-dontwarn org.jetbrains.annotations.**
