-keep class com.liteledger.app.** { *; }
-keep class * extends android.app.job.JobService { *; }
-keep class * extends android.content.BroadcastReceiver { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface,Signature,InnerClasses,EnclosingMethod
-dontwarn androidx.**
