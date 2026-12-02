# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class ai.trevolution.chatfriends.**$$serializer { *; }
-keepclassmembers class ai.trevolution.chatfriends.** {
    *** Companion;
}
