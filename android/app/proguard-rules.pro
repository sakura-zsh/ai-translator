# Keep serialization models intact if minification is later enabled.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.sakura.aitranslator.core.**$$serializer { *; }
-keepclassmembers class com.sakura.aitranslator.core.** { *** Companion; }
