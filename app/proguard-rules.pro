-keepattributes *Annotation*, InnerClasses, Signature
-keep class com.blutheist.music.nativebridge.** { *; }   # JNI entry points
-keepclassmembers class * { native <methods>; }
-dontwarn org.slf4j.**
# the PoToken WebView calls back into these by name
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
