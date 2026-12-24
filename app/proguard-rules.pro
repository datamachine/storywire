# Keep annotation metadata used by kotlinx.serialization to discover serializers.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

# Keep generated serializers and their companion factories for persisted models,
# backup payloads and remote provider DTOs across all app modules.
-keep,includedescriptorclasses class app.storywire.**$$serializer { *; }
-keepclassmembers class app.storywire.** {
    *** Companion;
}
-keepclasseswithmembers class app.storywire.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# kotlinx.serialization JSON helpers are referenced reflectively by generated code.
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
