# The pinned engine looks up these classes, constructors, fields and methods by name.
-keep class com.syntellia.fleksy.api.** { *; }

# Native callbacks are dispatched to the Java listener subclass.
-keepclassmembers class * extends com.syntellia.fleksy.api.FleksyListenerInterface {
    <methods>;
}
