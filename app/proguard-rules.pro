# Moteur natif de Ma Cam : méthodes JNI et classes appelées depuis le C++.
-keepclasseswithmembernames class * { native <methods>; }
-keep class com.macam.photo.Engine { *; }
-keep class com.macam.photo.LensFusion { *; }
# Achats Play (réflexion interne documentée par Google : règles fournies par la bibliothèque).
# BouncyCastle : utilisé directement (aucun fournisseur chargé par nom) ; classes optionnelles absentes sur Android.
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
# Lisibilité des rapports de plantage.
-keepattributes SourceFile,LineNumberTable
