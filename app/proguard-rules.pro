# JavaScript bridge used by the map WebView
-keepclassmembers class bg.sofiatransit.ui.MapBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
