package com.example.Hami

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
/*
   Firebase Cloud Messaging service handling incoming push alerts and token refreshes.
   Filters out alerts on child devices, formats Arabic alert titles and messages by
   risk category and confidence score, displays high-priority notifications opening
   DashboardActivity, triggers device vibration, and persists refreshed FCM tokens
   to the parent's Firestore document.
 */
class FcmService : FirebaseMessagingService() {

    companion object {
        private const val TAG = "HamiFCM"
        private const val CHANNEL_ID = "hami_alerts"
    }
    /*
    Handles incoming FCM messages, skips notification display when running on a
    child device, builds and posts the alert notification, and triggers vibration.

    @param message Incoming remote message payload from Firebase Cloud Messaging
    */
    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        Log.d(TAG, "📩 onMessageReceived called!")
        Log.d(TAG, "   data: ${message.data}")

        // Only show notifications on PARENT devices.
        // The child device should NEVER display a Hami alert notification.
        val sharedPref = getSharedPreferences("HamiPrefs", Context.MODE_PRIVATE)
        val userRole = sharedPref.getString("USER_ROLE", "")
        val isChildLoggedIn = sharedPref.getBoolean("CHILD_LOGGED_IN", false)

        if (userRole == "CHILD" || isChildLoggedIn) {
            Log.d(TAG, "⛔ Child device — skipping notification.")
            return
        }

        val alertId = message.data["alertId"] ?: System.currentTimeMillis().toString()
        val type = message.data["type"] ?: message.notification?.title ?: "تنبيه"
        val childName = message.data["childName"] ?: "الطفل"
        val confidence = message.data["confidence"]?.toFloatOrNull() ?: 0.0f

        showNotification(
            title = getNotificationTitle(type, confidence),
            body = getNotificationBody(type, childName),
            alertId = alertId,
            type = type
        )

        vibrateDevice()
    }
    /*
    Selects an Arabic notification title based on the model's confidence score.

    @param type Alert classification category name
    @param confidence Classification confidence score (0.0 to 1.0)
    @return Severity-prefixed Arabic notification title
    */
    private fun getNotificationTitle(type: String, confidence: Float): String {
        return when {
            confidence > 0.85 -> "🚨 تنبيه عالي الخطورة"
            confidence > 0.7 -> "⚠️ تنبيه مهم"
            else -> "📢 تنبيه حماية"
        }
    }
    /*
    Formats the Arabic notification body describing the detected category and child name.

    @param type Alert classification category name
    @param childName Name of the child associated with the alert
    @return Localized Arabic alert summary message
    */
    private fun getNotificationBody(type: String, childName: String): String {
        val typeArabic = when (type.lowercase()) {
            "offensive" -> "محتوى هجومي"
            "sexism" -> "عنصرية جنسية"
            "religious discrimination" -> "تعصب ديني"
            "racism" -> "عنصرية عرقية"
            else -> type
        }
        return "تم اكتشاف $typeArabic من $childName"
    }
    /*
    Ensures the high-importance notification channel exists on Android O and above,
    builds a PendingIntent targeting DashboardActivity with alert extras, and posts
    the notification to the system NotificationManager.

    @param title Notification title string
    @param body Notification body text
    @param alertId Unique identifier for the alert and notification ID
    @param type Alert category passed to DashboardActivity
    */
    private fun showNotification(title: String, body: String, alertId: String, type: String) {
        val notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Create channel (safe to call every time; it's a no-op if it exists)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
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
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(this, DashboardActivity::class.java).apply {
            putExtra("alertId", alertId)
            putExtra("alertType", type)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            alertId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(body)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(pendingIntent)
            .build()

        notificationManager.notify(alertId.hashCode(), notification)
        Log.d(TAG, "✅ Notification shown: $title — $body")
    }
    /*
    Triggers a short one-shot device vibration using VibratorManager on Android S+
    or Vibrator on earlier API levels.
    */
    private fun vibrateDevice() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val mgr =
                    getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                mgr.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(
                    VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(500)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Vibration failed: ${e.message}")
        }
    }
    /*
    Called by Firebase whenever a new or refreshed registration token is generated,
    persisting it to Firestore for the current parent account.

    @param token New FCM registration token string
    */
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(TAG, "🔑 New FCM token: $token")
        saveTokenToFirestore(token)
    }
    /*
    Updates the fcmToken field on the active parent's document in Firestore using
    the PARENT_ID stored in SharedPreferences.

    @param token FCM registration token to save
    */
    private fun saveTokenToFirestore(token: String) {
        val sharedPref = getSharedPreferences("HamiPrefs", Context.MODE_PRIVATE)
        val parentId = sharedPref.getString("PARENT_ID", null) ?: run {
            Log.w(TAG, "No PARENT_ID in prefs, cannot save token")
            return
        }

        val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
        db.collection("parent").document(parentId)
            .update("fcmToken", token)
            .addOnSuccessListener {
                Log.d(TAG, "✅ Token saved for parent: $parentId")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "❌ Failed to save token: ${e.message}")
            }
    }
}