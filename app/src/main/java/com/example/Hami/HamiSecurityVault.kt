package com.example.Hami

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import com.google.firebase.firestore.FirebaseFirestore
import java.text.SimpleDateFormat
import java.util.*
import java.util.Date
import java.util.Locale
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

import javax.crypto.SecretKeyFactory

import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

import android.util.Base64
/*
   Secure local storage and cloud synchronization vault for flagged content alerts.
   Uses EncryptedSharedPreferences backed by an AES-256 GCM MasterKey for local storage,
   derives a PBKDF2-HMAC-SHA256 shared key per parent ID for AES-GCM payload encryption,
   and syncs alert records to Cloud Firestore.
 */
class HamiSecurityVault(context: Context) {

    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    private val masterKeyAlias = MasterKey.DEFAULT_MASTER_KEY_ALIAS

    private val sharedPreferences = EncryptedSharedPreferences.create(
        context,
        "hami_secure_vault",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
    /*
      Appends a suspicious text record with risk metadata and current timestamp to the
      encrypted local message list in SharedPreferences.

      @param text Raw text snippet to record locally
      @param riskType Risk classification label (defaults to "Pending")
      @param severity severity level string (defaults to "Unknown")
     */
    fun saveSuspiciousText(text: String, riskType: String = "Pending", severity: String = "Unknown") {
        val messagesList = getAllMessages().toMutableList()

        val messageObject = JSONObject().apply {
            put("text", text)
            put("riskType", riskType)
            put("severity", severity)
            put("timestamp", System.currentTimeMillis())
        }

        messagesList.add(messageObject)

        val jsonArray = JSONArray()
        messagesList.forEach { jsonArray.put(it) }

        sharedPreferences.edit().putString("all_messages", jsonArray.toString()).apply()
    }
    /*
      Reads and parses all stored JSON message and alert objects from the encrypted
      vault in SharedPreferences.

      @return List of stored JSONObject entries, or an empty list if none exist
     */
    fun getAllMessages(): List<JSONObject> {
        val jsonString = sharedPreferences.getString("all_messages", "[]") ?: "[]"
        val jsonArray = JSONArray(jsonString)
        val messages = mutableListOf<JSONObject>()

        for (i in 0 until jsonArray.length()) {
            messages.add(jsonArray.getJSONObject(i))
        }
        return messages
    }
    /*
      Filters stored vault entries to return only those marked with severity "High".

      @return List of JSONObject entries whose severity equals "High"
     */
    fun getHighRiskMessages(): List<JSONObject> {
        return getAllMessages().filter {
            it.optString("severity", "Unknown") == "High"
        }
    }
    /*
      Removes all stored message and alert entries from the local encrypted vault.
     */
    fun clearAllMessages() {
        sharedPreferences.edit().remove("all_messages").apply()
    }
    /*
      Checks whether the local vault currently contains any stored message or alert entries.

      @return true if at least one entry is stored, false otherwise
     */
    fun hasAnyThreats(): Boolean {
        return getAllMessages().isNotEmpty()
    }
    /*
      Converts non-neutral stored entries into AlertItem models, including extracted
      keywords and metadata, sorted from newest to oldest timestamp.

      @return List of AlertItem instances ordered by descending timestamp
     */
    fun getAlertsList(): List<AlertItem> {
        val alerts = mutableListOf<AlertItem>()
        val jsonString = sharedPreferences.getString("all_messages", "[]") ?: "[]"
        val jsonArray = JSONArray(jsonString)

        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.getJSONObject(i)
            val riskType = obj.optString("riskType", "Pending")

            if (riskType != "Neutral") {
                // استخراج الكلمات المفتاحية من التخزين المحلي
                val keywordsJsonArray = obj.optJSONArray("keywords")
                val keywordsList = mutableListOf<String>()
                if (keywordsJsonArray != null) {
                    for (j in 0 until keywordsJsonArray.length()) {
                        keywordsList.add(keywordsJsonArray.getString(j))
                    }
                }

                alerts.add(
                    AlertItem(
                        text = obj.optString("text", ""),
                        riskLabel = riskType,
                        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                        confidence = obj.optDouble("confidence", 0.0).toFloat(),
                        childId = obj.optString("childId", "default"),
                        parentId = obj.optString("parentId", "unknown"),
                        read = obj.optBoolean("read", false),
                        actionTaken = obj.optString("actionTaken", null),
                        context = obj.optString("context", "keyboard_input"),
                        keywords = keywordsList, // إضافة الكلمات هنا
                        appName = obj.optString("appName", "غير معروف"),
                        detectedWord = obj.optString("detectedWord", "")
                )
                )
            }
        }
        return alerts.sortedByDescending { it.timestamp }
    }
    /*
      Deletes a single stored alert or message entry matching the given timestamp
      from the encrypted local vault.

      @param timestamp Millisecond timestamp identifier of the entry to remove
     */
    fun deleteAlert(timestamp: Long) {
        val messagesList = getAllMessages().toMutableList()
        val iterator = messagesList.iterator()
        while (iterator.hasNext()) {
            val obj = iterator.next()
            if (obj.optLong("timestamp") == timestamp) {
                iterator.remove()
                break
            }
        }
        val jsonArray = JSONArray()
        messagesList.forEach { jsonArray.put(it) }
        sharedPreferences.edit().putString("all_messages", jsonArray.toString()).apply()
    }
    /*
      Persists a full AlertItem to Cloud Firestore and appends its serialized JSON
      representation to the encrypted local vault.

      @param alert AlertItem instance to sync and store locally
     */
    fun saveAlert(alert: AlertItem) {
        val messageObject = JSONObject().apply {
            put("text", alert.text)
            put("riskType", alert.riskLabel)
            put("severity", "High")
            put("timestamp", alert.timestamp)
            put("childId", alert.childId)
            put("parentId", alert.parentId)
            put("confidence", alert.confidence)
            put("keywords", JSONArray(alert.keywords)) // حفظ الكلمات المفتاحية محلياً
            put("detectedWord", alert.detectedWord)
            put("appName", alert.appName)
            put("context", alert.context)
            put("read", alert.read)
            put("actionTaken", alert.actionTaken)
        }

        syncAlertToFirebase(alert)

        val messagesList = getAllMessages().toMutableList()
        messagesList.add(messageObject)

        val jsonArray = JSONArray()
        messagesList.forEach { jsonArray.put(it) }
        sharedPreferences.edit().putString("all_messages", jsonArray.toString()).apply()
    }
    /*
      Encrypts the alert text using AES-256 GCM keyed by parentId and writes the
      alert document to the Firestore "alert" collection under its timestamp ID.

      @param alert AlertItem containing payload fields and parent/child identifiers
     */
    fun syncAlertToFirebase(alert: AlertItem) {
        android.util.Log.d("FIREBASE_SYNC", " ATTEMPTING TO SYNC: ${alert.timestamp}")

        try {
            val db = FirebaseFirestore.getInstance()
            val encryptedText = encryptAES256(alert.text, alert.parentId)

            val alertData = hashMapOf(
                "text" to encryptedText,
                "keywords" to alert.keywords,
                "appName" to alert.appName,
                "type" to alert.riskLabel.lowercase(),
                "severity" to "high",
                "timestamp" to com.google.firebase.Timestamp(Date(alert.timestamp)),
                "childId" to alert.childId,
                "parentId" to alert.parentId,
                "confidence" to alert.confidence,
                "context" to alert.context,
                "read" to alert.read,
                "actionTaken" to alert.actionTaken,
                "detectedWord" to alert.detectedWord
            )

            db.collection("alert")
                .document(alert.timestamp.toString())
                .set(alertData)
                .addOnSuccessListener {
                    android.util.Log.d("FIREBASE_SYNC", " Alert synced to Firebase: ${alert.timestamp}")
                }
                .addOnFailureListener { e ->
                    android.util.Log.e("FIREBASE_SYNC", " Failed to sync: ${e.message}")
                }
        } catch (e: Exception) {
            android.util.Log.e("FIREBASE_SYNC", "Error: ${e.message}")
        }
    }
    companion object {
        private var cachedParentId: String? = null
        private var cachedKey: SecretKey? = null
    }
    /*
      Derives a 256-bit AES SecretKey from the given parentId using PBKDF2WithHmacSHA256
      with 10,000 iterations and a static salt, caching the most recently derived key.

      @param parentId Parent identifier used as key derivation input
      @return Derived 256-bit AES SecretKey
     */
    private fun deriveSharedKey(parentId: String): SecretKey {
        if (cachedParentId == parentId && cachedKey != null) {
            return cachedKey!!
        }
        val salt = "Hami_ZeroKnowledge_Salt_2026".toByteArray(Charsets.UTF_8)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(parentId.toCharArray(), salt, 10000, 256)
        val secretBytes = factory.generateSecret(spec).encoded
        val key = SecretKeySpec(secretBytes, "AES")
        cachedParentId = parentId
        cachedKey = key
        return key
    }
    /*
      Encrypts plain text using AES-GCM with a freshly generated IV prepended to the
      ciphertext and encoded as a Base64 string. Falls back to plainText on error.

      @param plainText Clear text string to encrypt
      @param parentId Parent identifier used to derive the encryption key
      @return Base64-encoded IV plus ciphertext, or original plainText if encryption fails
     */
    fun encryptAES256(plainText: String, parentId: String): String {
        return try {
            val secretKey = deriveSharedKey(parentId)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)

            val iv = cipher.iv // 12 bytes
            val encryptedBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = iv + encryptedBytes
            Base64.encodeToString(combined, Base64.NO_WRAP)
        } catch (e: Exception) {
            android.util.Log.e("AES", "Encryption failed: ${e.message}")
            plainText
        }
    }
    /*
      Decrypts a Base64-encoded AES-GCM payload (12-byte IV followed by ciphertext)
      using the key derived from parentId. Returns encryptedText unchanged if short or invalid.

      @param encryptedText Base64 string containing IV and AES-GCM ciphertext
      @param parentId Parent identifier used to derive the decryption key
      @return Decrypted UTF-8 string, or encryptedText if decryption cannot proceed
     */
    fun decryptAES256(encryptedText: String, parentId: String): String {
        return try {
            val combined = Base64.decode(encryptedText, Base64.DEFAULT)
            if (combined.size < 13) return encryptedText // لو النص أصلاً غير مشفر

            val iv = combined.copyOfRange(0, 12)
            val encryptedBytes = combined.copyOfRange(12, combined.size)

            val secretKey = deriveSharedKey(parentId)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(128, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)

            String(cipher.doFinal(encryptedBytes), Charsets.UTF_8)
        } catch (e: Exception) {
            android.util.Log.e("AES", "Decryption failed: ${e.message}")
            encryptedText
        }
    }
}
