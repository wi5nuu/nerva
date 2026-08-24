# ── WebView JavaScript Interface ──
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# ── BuildConfig ──
-keep class com.nerva.app.BuildConfig { *; }

# ── AndroidX ──
-keep class androidx.** { *; }
-keep interface androidx.** { *; }
-dontwarn androidx.**

# ── WebView & Chromium ──
-keep class android.webkit.** { *; }
-keep class org.chromium.** { *; }
-dontwarn android.webkit.**
-dontwarn org.chromium.**

# ── Kotlin ──
-keep class kotlin.** { *; }
-keep class kotlinx.** { *; }
-dontwarn kotlin.**
-dontwarn kotlinx.**

# ── R8 Full Mode ──
-optimizationpasses 5
-allowaccessmodification
-mergeinterfacesaggressively

# ── Remove Log in Release ──
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}

# ── Keep WebView Client/Chrome Client ──
-keep class * extends android.webkit.WebViewClient { *; }
-keep class * extends android.webkit.WebChromeClient { *; }
-keep class * extends android.webkit.WebView { *; }

# ── Network Security Config ──
-keep class * implements android.net.NetworkCallback { *; }

# ── OnBackPressedCallback ──
-keep class androidx.activity.OnBackPressedCallback { *; }