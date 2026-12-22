# Test-Version: Fehlermeldungen lesbar lassen und nichts umbauen. R8 lässt nur Ungenutztes aus großen Bibliotheken weg.
-dontobfuscate
-dontoptimize
-keepattributes *
-keep class !org.bouncycastle.**,!androidx.**,!com.google.**,!kotlin.**,** { *; }

# Optionale Erweiterungen, die erst das Betriebssystem oder ein Hersteller mitbringt.
-dontwarn androidx.window.extensions.**
-dontwarn androidx.window.sidecar.**
