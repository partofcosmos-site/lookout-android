# Lookout Android ProGuard rules
-keep class com.partofcosmos.lookout.shizuku.ShizukuCaptureUserService {
    public <init>();
    public <init>(android.content.Context);
}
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
