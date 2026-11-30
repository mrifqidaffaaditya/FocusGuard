# Keep the JavaScript bridge used by the WebView. R8 cannot see reflection
# calls coming from JavaScript, so both the class and its annotated methods
# must survive shrinking and obfuscation.
-keep class com.focusguard.browser.web.WebViewWrapper$Bridge { *; }
-keepclassmembers class com.focusguard.browser.web.WebViewWrapper$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}

# kotlinx.serialization models are accessed through generated serializers.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.focusguard.browser.** {
    *** Companion;
}
