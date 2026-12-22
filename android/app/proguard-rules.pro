# Tesseract und Leptonica greifen aus C++ auf Felder und Methoden dieser Klassen zu.
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }

# Nur für JPEG-2000-Bilder in PDFs, das brauchen Kassenzettel nicht.
-dontwarn com.gemalto.jp2.**
