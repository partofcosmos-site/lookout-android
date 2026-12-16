# Lookout Android ProGuard / R8 rules
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions

# Keep Shizuku UserService (instantiated via reflection in remote UID 2000 process) and its full AIDL interface
-keep class com.partofcosmos.lookout.shizuku.ShizukuCaptureUserService { *; }
-keep class com.partofcosmos.lookout.shizuku.IShizukuCaptureService { *; }
-keep class com.partofcosmos.lookout.shizuku.IShizukuCaptureService$** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }

# Strip verbose/debug/info logs from release APKs (OWASP MASWE-0005)
-assumenosideeffects class android.util.Log {
    static *** v(...);
    static *** d(...);
    static *** i(...);
    static *** isLoggable(...);
}
-maximumremovedandroidloglevel 4
