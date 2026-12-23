# Bouncy Castle is used for HPKE only; the parts of it that ask for LDAP and the like are not there on Android.
-dontwarn javax.naming.**

# AndroidSVG names its parsers by reflection only for the attributes it does not know.
-dontwarn com.caverock.androidsvg.**

# Line numbers in a crash, without the names of files.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute Servera
