# Add project specific ProGuard rules here.
# By default, the flags in this file are appended to flags specified
# in C:\tools\adt-bundle-windows-x86_64-20131030\sdk/tools/proguard/proguard-android.txt
# You can edit the include path and order by changing the proguardFiles
# directive in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Add any project specific keep options here:

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# We use Reflection on the builder to avoid creating too many objects
 -keep class net.objecthunter.exp4j.ExpressionBuilder**
 -keepclassmembers class net.objecthunter.exp4j.ExpressionBuilder** {
    *;
 }
# Option screens
 -keep class net.kdt.pojavlaunch.prefs.screens** {*;}

-keep class java.awt.** { *; }
-keep class javax.swing.** { *; }
-keep class com.github.caciocavallosilano.** { *; }
-keep class net.java.openjdk.cacio.** { *; }
-keep class org.lwjgl.** { *; }
-keep class net.kdt.pojavlaunch.** { *; }
# Discord Social SDK Java glue + bundled WebRTC classes. The partner SDK resolves
# these reflectively through JNI, so R8 must not rename or strip them.
-keep class com.discord.** { *; }
-dontwarn com.discord.**
-dontwarn org.webrtc.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn com.github.caciocavallosilano.**


