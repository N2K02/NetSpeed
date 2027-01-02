# NetSpeed uses no reflection; R8's defaults plus the rules bundled with
# AndroidX/Compose are enough. Keep line numbers so crash stack traces stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Native meter names used by JNI and isolated release test.
-keep class com.netspeed.app.NativeMeter { *; }
