# Keep the JavaScript bridge intact — its methods are looked up reflectively by
# the WebView, so R8 would otherwise strip or rename them.
-keepattributes *Annotation*

-keepclassmembers class com.silvestri.chessvibe.HapticBridge {
    @android.webkit.JavascriptInterface <methods>;
}
