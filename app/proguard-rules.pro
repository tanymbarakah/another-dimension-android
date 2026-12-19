# Keep WebView JS/client hooks intact under R8 minification
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*
-dontwarn android.webkit.**
