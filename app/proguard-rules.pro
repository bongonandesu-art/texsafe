# JavascriptInterfaceメソッドが難読化で消されないように保護
-keepattributes JavascriptInterface
-keepclassmembers class com.texsafe.app.MainActivity$AndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}