# Gson wire names, persisted settings, encrypted cookie envelopes and exported backups
# must survive an upgrade from the unminified build.
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-keep,allowoptimization class com.braviafamily.tv.data.prefs.SortAdapter { *; }
-keep,allowoptimization enum com.braviafamily.tv.data.prefs.OperaSort { *; }
-keep,allowoptimization class com.braviafamily.tv.data.prefs.Root { *; }
-keep,allowoptimization class com.braviafamily.tv.data.prefs.Settings { *; }
-keep,allowoptimization class com.braviafamily.tv.data.quark.QuarkCookieStore$Scoped { *; }
-keep,allowoptimization class com.braviafamily.tv.data.quark.Account { *; }
-keep,allowoptimization class com.braviafamily.tv.data.quark.QrStatus { *; }
-keep,allowoptimization class com.braviafamily.tv.webserver.Backup { *; }
-keep,allowoptimization class com.braviafamily.tv.hdmi.Input { *; }
-keep,allowoptimization @androidx.room.Entity class com.braviafamily.tv.data.db.** { *; }
-keep,allowoptimization @androidx.room.Dao class com.braviafamily.tv.data.db.** { *; }
-keep,allowoptimization class com.braviafamily.tv.data.db.**_Impl { *; }

# Stable component names are referenced in HOME and Android's secure service settings.
-keep,allowoptimization class com.braviafamily.tv.MainActivity { *; }
-keep,allowoptimization class com.braviafamily.tv.remote.RemoteShortcutAccessibilityService { *; }
-keep,allowoptimization class com.braviafamily.tv.hdmi.BootAndWakeReceiver { *; }
-keep,allowoptimization class com.braviafamily.tv.webserver.LanConsoleServer { *; }
-keep,allowoptimization class fi.iki.elonen.NanoHTTPD$Response$Status { *; }

# Room, Compose, Media3, OkHttp and Coil ship consumer rules. Leave their reachable
# code optimizable and retain the service-provider metadata used for dynamic loading.
-keepnames class * implements coil.ImageLoaderFactory
-keepnames class * implements androidx.media3.exoplayer.RenderersFactory
