package com.example.Hami

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.RingtoneManager
import android.os.Build
/*
   Custom Application subclass for Hami that initializes global app-level setup
   on startup, pre-creating the high-importance "hami_alerts" notification channel
   on Android O and above so background push alerts render properly.
 */
class MyApp : Application() {
    /*
      Called when the application process is created; registers the "hami_alerts"
      NotificationChannel with vibration, indicator lights, and default notification
      sound on Android API 26 and higher.
     */
    override fun onCreate() {
        super.onCreate()

        // Pre-create the channel so background notifications land correctly
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "hami_alerts",
                "تنبيهات حامي",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "تنبيهات فورية لحماية الطفل"
                enableVibration(true)
                enableLights(true)
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                    null
                )
            }
            val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            mgr.createNotificationChannel(channel)
        }
    }
}