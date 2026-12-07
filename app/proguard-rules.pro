# Lookout Android ProGuard rules
-keep class com.partofcosmos.lookout.shizuku.ShizukuCaptureUserService {
    public <init>();
    public <init>(android.content.Context);
}
-keep class com.partofcosmos.lookout.shizuku.IShizukuCaptureService$** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }
