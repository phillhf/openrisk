# Namen bleiben lesbar (Absturzmeldungen), es wird nur optimiert und Ungenutztes entfernt
-dontobfuscate
-keep class org.maplibre.** { *; }
-dontwarn org.maplibre.**
-dontwarn okhttp3.**
-dontwarn okio.**
