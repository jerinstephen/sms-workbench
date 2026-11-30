# Keep AndroidManifest components (Activities, Services, Receivers, Widgets)
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.app.job.JobService
-keep public class * extends android.service.quicksettings.TileService
-keep public class * extends android.appwidget.AppWidgetProvider

# Keep Room database, generated implementation, entities, and DAOs
-keep class app.smsworkbench.WorkbenchDatabase { *; }
-keep class app.smsworkbench.WorkbenchDatabase_* { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }

# Keep BuildConfig and native/reflection-accessed records if needed
-keep class app.smsworkbench.BuildConfig { *; }
-keepclassmembers class app.smsworkbench.WorkbenchDatabase$MerchantSum { *; }

# Play Billing
-keep class com.android.billingclient.** { *; }
-dontwarn com.android.billingclient.**
