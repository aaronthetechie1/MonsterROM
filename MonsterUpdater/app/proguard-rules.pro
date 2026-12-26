# Keep MonsterUpdater application components & ViewBinding
-keep class com.monsterrom.updater.data.** { *; }
-keep class com.monsterrom.updater.ui.*Activity { *; }
-keep class com.monsterrom.updater.service.** { *; }
-keep class com.monsterrom.updater.databinding.** { *; }

# Keep One UI / SESL reflected methods and views
-keep class dev.oneuiproject.** { *; }
-keep class com.google.android.material.oneui.** { *; }
-keep class androidx.appcompat.widget.** { *; }
-keep class androidx.preference.** { *; }
-keep class com.samsung.** { *; }

# Keep AndroidX WorkManager workers
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Preserve line numbers for debugging crashes
-keepattributes SourceFile,LineNumberTable

# Optional One UI class absent in SESL 9
-dontwarn com.google.android.material.appbar.SeslImmersiveScrollBehavior

# Keep RecyclerView index tip controller for SESL 9.5 surface highlights
-keepclassmembers class androidx.recyclerview.widget.RecyclerView {
    *** mIndexTipController;
}

# Keep custom AppCompatViewInflater referenced from themes.xml
-keep class com.monsterrom.updater.ui.MonsterViewInflater {
    public <init>();
}
