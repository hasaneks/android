# Bouncy Castle is used for HPKE only; the parts of it that ask for LDAP and the like are not there on Android.
-dontwarn javax.naming.**

# AndroidSVG names its parsers by reflection only for the attributes it does not know.
-dontwarn com.caverock.androidsvg.**

# Line numbers in a crash, without the names of files.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute Servera

# The reader of QR codes finds its parts by name and makes them with their bare constructor. Its own rule
# keeps the classes only, and without the constructors opening the camera ends the app.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
