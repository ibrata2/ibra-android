# Keep worker classes (instantiated by reflection by WorkManager)
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
-keep class com.ibraprogram.ibraandroid.install.InstallResultReceiver { *; }
