-keep class io.github.lengsukq.opaldesk.extensions.carplay.CarPlayConnector { public *; }
-keep class * implements io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection.** { public *; }
# Preserve the fixed entry and its SDK virtual interface dispatch across the independent class loader.
-keep class io.github.lengsukq.opaldesk.extensions.carplay.CarPlayExtensionImpl { public *; }
-keep class * implements io.github.lengsukq.opaldesk.extensions.carplay.CarPlayExtension$Session { public *; }
-keep class * implements io.github.lengsukq.opaldesk.extensions.carplay.CarPlayExtension$BluetoothLink { public *; }
-dontobfuscate
-dontoptimize
-keepattributes Exceptions,InnerClasses,EnclosingMethod
