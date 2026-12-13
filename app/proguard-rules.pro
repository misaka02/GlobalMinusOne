# Kotlinx Serialization consumer rules (common + r8) are bundled by the library.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# AndroidManifest components are kept automatically by AAPT2 generated rules.

# These entry points are constructed by privileged-service loaders using class names.
# Keep only the loader contracts, not entire Shizuku/libsu or browser packages.
-keep class com.example.globalminusone.browser.ShizukuChromeService {
    public <init>(android.content.Context);
}
-keep class com.example.globalminusone.browser.RootChromeService {
    public <init>();
}
-keep class com.example.globalminusone.screenassistant.ShizukuBreenoService {
    public <init>(android.content.Context);
}
-keep class com.example.globalminusone.screenassistant.ShizukuPrivilegedService {
    public <init>(...);
    public static void main(java.lang.String[]);
}
-keep class com.example.globalminusone.xposed.SystemViewCaptureHook { *; }
-dontwarn de.robv.android.xposed.**
-keep class com.example.globalminusone.system.ShizukuRadioService {
    public <init>(android.content.Context);
}
-keep class com.example.globalminusone.system.ShizukuShellService {
    public <init>(android.content.Context);
}
# ChromeBridge's descriptor/transaction protocol uses fixed literals. Its remaining code is
# directly referenced; reflection targets in PrivilegedChromeEngine are Android framework
# classes on the boot classpath, so no blanket keep rule is necessary for them.

# Optimization flags
-allowaccessmodification
-repackageclasses 'g'
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Explicit WebView @JavascriptInterface protection under aggressive R8 optimization
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.example.globalminusone.ui.panel.customcard.WebCardRuntimeBridge { *; }

# Strip Compose tooling source-info strings and systrace markers in Release builds
# (preserves standard Kotlin/JVM stack traces and line numbers completely).
-assumenosideeffects class androidx.compose.runtime.ComposerKt {
    public static void sourceInformation(...);
    public static void sourceInformationMarkerStart(...);
    public static void sourceInformationMarkerEnd(...);
    public static void traceEventStart(...);
    public static void traceEventEnd(...);
    public static boolean isTraceInProgress() return false;
}

# Strip kotlinx.coroutines debug & stacktrace-recovery overhead in Release builds
-assumenosideeffects class kotlinx.coroutines.DebugKt {
    public static boolean getDEBUG() return false;
    public static boolean getASSERTIONS_ENABLED() return false;
    public static boolean getRECOVER_STACK_TRACES() return false;
}
