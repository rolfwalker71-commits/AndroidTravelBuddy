# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class ch.rolfwalker.travelbuddy.**$$serializer { *; }
-keepclassmembers class ch.rolfwalker.travelbuddy.** {
    *** Companion;
}
-dontwarn org.slf4j.**
-dontwarn org.osmdroid.**
