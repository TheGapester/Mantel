# Readable names in crash reports are worth a little space.
-dontobfuscate

# The NAS library finds these message handlers by annotation at run time.
-keepattributes *Annotation*
-keep class net.engio.mbassy.** { *; }
-keepclassmembers class com.hierynomus.** { @net.engio.mbassy.listener.Handler *; }

# Desktop-only parts it mentions but never uses on Android.
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.impl.**
-dontwarn sun.security.x509.**
