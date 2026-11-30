package com.example.Hami

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log
import android.os.Handler
import android.os.Looper
import com.google.firebase.firestore.FirebaseFirestore
import android.content.Context

// استدعاءات زميلاتك للكويز والقائمة الآمنة
import com.example.Hami.quiz.manager.QuizManager
import com.example.Hami.quiz.manager.QuizTriggerManager
import com.example.Hami.quiz.ui.QuizOverlayController
/*
   Android AccessibilityService that monitors text and UI events on a child's device
   to detect potentially harmful Arabic content using AiEngine. Filters out stop words,
   throttles repeated word alerts for 24 hours, checks parent-configured safe words,
   persists risk alerts via HamiSecurityVault, and coordinates with quiz and safe-word
   managers while keeping Firestore service status synchronized.
 */
class HamiAccessibilityService : AccessibilityService() {

    private lateinit var aiAnalyzer: AiEngine
    private val db = FirebaseFirestore.getInstance()
    private var activeQuizChildId: String? = null
    private var lastAlertTimestamp: Long = 0L
    private var childId: String = "unknown"
    private var parentId: String = "unknown"


    private val alertedWordsPool = mutableMapOf<String, Long>()


    private val safeWordsCache = mutableSetOf<String>()
    private var safeWordsLastLoadedAt = 0L
    private val SAFE_WORDS_REFRESH_MS = 5 * 60 * 1000L   // refresh every 5 min


    private val ONE_DAY_MS = 24 * 60 * 60 * 1000L

    private val analysisHandler = Handler(Looper.getMainLooper())
    private var analysisRunnable: Runnable? = null
    /*
    Initializes AiEngine, loads child and parent session IDs from SharedPreferences,
    refreshes the safe words cache, updates service status in Firestore, and starts
    the quiz trigger manager for an active child session.
    */
    override fun onServiceConnected() {
        super.onServiceConnected()
        aiAnalyzer = AiEngine(applicationContext)

        val sharedPref = applicationContext.getSharedPreferences("HamiPrefs", Context.MODE_PRIVATE)
        childId = sharedPref.getString("CHILD_ID", "unknown") ?: "unknown"
        parentId = sharedPref.getString("PARENT_ID", "unknown") ?: "unknown"


        refreshSafeWordsIfNeeded(force = true)
        updateServiceStatus(true)

        if (sharedPref.getBoolean("CHILD_LOGGED_IN", false) &&
            sharedPref.getString("USER_ROLE", "") == "CHILD" && childId != "unknown") {
            activeQuizChildId = childId
            QuizTriggerManager.onServiceStarted(this, childId)
        }
        Log.d("HamiSecurity", "✅ Service connected - Child: $childId, Parent: $parentId")
    }
    /*
     Refreshes the cached safe words list from SafeWordsRepository when forced or
     when the 5-minute refresh interval has elapsed.

     @param force Whether to bypass the refresh cooldown and reload immediately
     */
    private fun refreshSafeWordsIfNeeded(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - safeWordsLastLoadedAt < SAFE_WORDS_REFRESH_MS) return
        if (parentId == "unknown" || parentId.isBlank()) return

        safeWordsLastLoadedAt = now
        SafeWordsRepository.getSafeWords(parentId) { set ->
            if (!isActiveChildSession()) return@getSafeWords
            safeWordsCache.clear()
            safeWordsCache.addAll(set)
        }
    }
    /*
    Checks whether a given word matches any normalized entry in the safe words cache.

    @param word Candidate word to check against safe words
    @return true if the word is in safeWordsCache, false otherwise
    */
    private fun isWordSafe(word: String): Boolean {
        if (safeWordsCache.isEmpty()) return false
        return safeWordsCache.contains(SafeWordsRepository.normalizeWord(word))
    }
    /*
    Selects a non-blank candidate word, preferring detected keywords before falling
    back to the list of newly analyzed words.

    @param keywords Words flagged as non-neutral during individual inspection
    @param newWordsList Newly extracted words eligible for analysis
    @return First non-blank candidate string, or an empty string if none exist
    */
    private fun pickSafeCandidate(keywords: List<String>, newWordsList: List<String>): String {
        keywords.firstOrNull { it.isNotBlank() }?.let { return it }
        return newWordsList.firstOrNull { it.isNotBlank() } ?: ""
    }
    /*
    Handles incoming AccessibilityEvents for active child sessions, maps package names
    to friendly app names, extracts text from notifications, text edits, or window
    nodes, and schedules immediate or debounced analysis.

    @param event Accessibility event emitted by the Android system or active window
    */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val prefs = applicationContext.getSharedPreferences("HamiPrefs", Context.MODE_PRIVATE)
        val childLoggedIn = prefs.getBoolean("CHILD_LOGGED_IN", false) &&
                prefs.getString("USER_ROLE", "") == "CHILD"

        if (!childLoggedIn) {
            if (activeQuizChildId != null) QuizOverlayController.dismissForServiceStop()
            activeQuizChildId = null
            alertedWordsPool.clear()
            analysisRunnable?.let { analysisHandler.removeCallbacks(it) }
            analysisRunnable = null
            return
        }

        childId = prefs.getString("CHILD_ID", "unknown") ?: "unknown"
        parentId = prefs.getString("PARENT_ID", "unknown") ?: "unknown"
        if (event == null || childId == "unknown" || parentId == "unknown") return

        if (activeQuizChildId != childId) {
            if (activeQuizChildId != null) QuizOverlayController.dismissForServiceStop()
            analysisRunnable?.let { analysisHandler.removeCallbacks(it) }
            analysisRunnable = null
            alertedWordsPool.clear()
            activeQuizChildId = childId
            QuizTriggerManager.onServiceStarted(this, childId)
        }

        if (QuizManager.isQuizShowing) return

        var capturedText = ""
        var sourceContext = "unknown"

        val activePackage = rootInActiveWindow?.packageName?.toString()
        val packageName = activePackage ?: event.packageName?.toString() ?: ""

        val appName = when {
            packageName.contains("whatsapp", ignoreCase = true) -> "WhatsApp"
            packageName.contains("instagram", ignoreCase = true) -> "Instagram"
            packageName.contains("snapchat", ignoreCase = true) -> "Snapchat"
            packageName.contains("tiktok", ignoreCase = true) || packageName.contains("musically", ignoreCase = true) -> "TikTok"
            packageName.contains("roblox", ignoreCase = true) -> "Roblox"
            packageName.contains("youtube", ignoreCase = true) -> "YouTube"
            packageName.contains("messaging", ignoreCase = true) || packageName.contains("message", ignoreCase = true) || packageName.contains("mms", ignoreCase = true) -> "Messages"
            else -> "تطبيق آخر"
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                val notificationDetails = event.text
                if (notificationDetails.isNotEmpty()) {
                    capturedText = notificationDetails.joinToString(" ").trim()
                }
                sourceContext = "notification"
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                capturedText = event.text.joinToString(" ").trim()
                sourceContext = "keyboard_input"
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val rootNode = rootInActiveWindow
                if (rootNode != null) {
                    capturedText = extractTextFromNode(rootNode).trim()
                    sourceContext = "screen_reading"
                }
            }
        }

        if (capturedText.length < 3) return

        if (sourceContext == "notification") {
            analyzeText(capturedText, sourceContext, appName, childId, parentId)
        } else {
            analysisRunnable?.let { analysisHandler.removeCallbacks(it) }
            val sessionChildId = childId
            val sessionParentId = parentId
            analysisRunnable = Runnable { analyzeText(capturedText, sourceContext, appName, sessionChildId, sessionParentId) }
            analysisHandler.postDelayed(analysisRunnable!!, 1500)
        }
    }
    /*
      Extracts Arabic words longer than two characters from raw text while filtering
      out non-Arabic characters and common Arabic stop words.

      @param text Raw captured text string
      @return Set of filtered Arabic words for analysis
     */
    private fun extractArabicWords(text: String): Set<String> {
        val stopWords = setOf(
            "من", "الى", "إلى", "عن", "على", "في", "انا", "أنا", "انت", "أنت", "انتي", "أنتي",
            "هو", "هي", "نحن", "هم", "هن", "هذا", "هذه", "ذلك", "تلك", "الذي", "التي",
            "يا", "لا", "ما", "هل", "كم", "كيف", "متى", "اين", "أين", "لو", "ان", "إن",
            "اذا", "إذا", "كان", "كانت", "وش", "اللي", "ياخي", "طيب", "بس"
        )
        return text.replace(Regex("[^\\u0600-\\u06FF]"), " ")
            .split(Regex("\\s+"))
            .map { it.trim() }
            .filter { it.length > 2 && !stopWords.contains(it) }
            .toSet()
    }
    /*
      Filters out words alerted within the last 24 hours, runs AiEngine classification
      on newly eligible words, verifies safe words and individual word labels when
      risk confidence exceeds 0.6, and saves qualifying alerts.

      @param rawText Captured text from notification, keyboard input, or screen content
      @param sourceContext Source origin of the captured text
      @param appName Display name of the foreground or source application
      @param sessionChildId Child ID active when analysis was scheduled
      @param sessionParentId Parent ID active when analysis was scheduled
     */
    private fun analyzeText(
        rawText: String,
        sourceContext: String,
        appName: String,
        sessionChildId: String = childId,
        sessionParentId: String = parentId
    ) {
        if (!isActiveChildSession() || childId != sessionChildId || parentId != sessionParentId) return
        refreshSafeWordsIfNeeded()

        val allArabicWords = extractArabicWords(rawText)
        if (allArabicWords.isEmpty()) return

        val currentTime = System.currentTimeMillis()
        val newWordsList = mutableListOf<String>()

        for (word in allArabicWords) {
            val savedTime = alertedWordsPool[word]
            if (savedTime != null) {
                if (currentTime - savedTime >= ONE_DAY_MS) {
                    alertedWordsPool.remove(word)
                    newWordsList.add(word)
                }
            } else {
                newWordsList.add(word)
            }
        }

        val textToAnalyze = newWordsList.joinToString(" ")

        if (textToAnalyze.isBlank()) {
            return
        }

        aiAnalyzer.process(textToAnalyze) { label, confidence ->
            if (!isActiveChildSession() || childId != sessionChildId || parentId != sessionParentId) return@process

            if (!label.equals("Neutral", ignoreCase = true) &&
                !label.equals("Normal", ignoreCase = true) && confidence > 0.6) {

                val severity = when {
                    confidence > 0.85 -> "high"
                    confidence > 0.7 -> "medium"
                    else -> "low"
                }

                for (word in newWordsList) {
                    alertedWordsPool[word] = System.currentTimeMillis()
                }

                val offensiveKeywords = mutableListOf<String>()
                var wordsChecked = 0


                if (newWordsList.size == 1) {
                    val candidate = newWordsList.first()
                    if (isWordSafe(candidate)) {
                        return@process
                    }
                    saveAlertToFirestore(
                        detectedText = candidate,
                        type = label,
                        severity = severity,
                        confidence = confidence,
                        sourceContext = sourceContext,
                        keywords = newWordsList,
                        appName = appName,
                        detectedWord = candidate
                    )
                    return@process
                }


                for (word in newWordsList) {
                    aiAnalyzer.process(word) { wordLabel, _ ->
                        if (!isActiveChildSession() || childId != sessionChildId || parentId != sessionParentId) return@process

                        if (!wordLabel.equals("Neutral", ignoreCase = true) &&
                            !wordLabel.equals("Normal", ignoreCase = true)) {
                            offensiveKeywords.add(word)
                        }
                        wordsChecked++

                        if (wordsChecked == newWordsList.size) {
                            val finalKeywords = if (offensiveKeywords.isNotEmpty()) offensiveKeywords else emptyList()
                            val candidate = pickSafeCandidate(finalKeywords, newWordsList)

                            if (candidate.isNotBlank() && isWordSafe(candidate)) {
                                return@process
                            }
                            saveAlertToFirestore(
                                detectedText = candidate,
                                type = label,
                                severity = severity,
                                confidence = confidence,
                                sourceContext = sourceContext,
                                keywords = finalKeywords,
                                appName = appName,
                                detectedWord = candidate
                            )
                        }
                    }
                }
            }
        }
    }
    /*
      Recursively traverses an AccessibilityNodeInfo hierarchy and concatenates
      available node text or content descriptions into a single string.

      @param node Root or child AccessibilityNodeInfo node to read
      @return Concatenated text extracted from the node subtree
     */
    private fun extractTextFromNode(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        var text = ""
        if (!node.text.isNullOrEmpty()) {
            text += node.text.toString() + " "
        } else if (!node.contentDescription.isNullOrEmpty()) {
            text += node.contentDescription.toString() + " "
        }
        for (i in 0 until node.childCount) {
            text += extractTextFromNode(node.getChild(i))
        }
        return text
    }
    /*
      Verifies that SharedPreferences still reflects an active child session matching
      the service's current childId and parentId.

      @return true if the child session is active and matches current IDs, false otherwise
     */
    private fun isActiveChildSession(): Boolean {
        val prefs = applicationContext.getSharedPreferences("HamiPrefs", Context.MODE_PRIVATE)
        return prefs.getBoolean("CHILD_LOGGED_IN", false) &&
                prefs.getString("USER_ROLE", "") == "CHILD" &&
                prefs.getString("CHILD_ID", "") == childId &&
                prefs.getString("PARENT_ID", "") == parentId
    }
    /*
      Constructs an AlertItem with a strictly increasing timestamp, saves it through
      HamiSecurityVault, and notifies QuizTriggerManager of the detected risk.

      @param detectedText Flagged text or candidate word recorded in the alert
      @param type Risk classification label from AiEngine
      @param severity Derived severity level ("high", "medium", or "low")
      @param confidence Classification confidence score
      @param sourceContext Capture source ("notification", "keyboard_input", or "screen_reading")
      @param keywords Flagged keyword list associated with the alert
      @param appName Friendly name of the monitored application
      @param detectedWord Specific word that triggered the alert, if applicable
     */
    private fun saveAlertToFirestore(detectedText: String, type: String, severity: String, confidence: Float, sourceContext: String, keywords: List<String>, appName: String, detectedWord: String = "") {
        if (!isActiveChildSession() || childId == "unknown" || parentId == "unknown") return

        val timestamp = maxOf(System.currentTimeMillis(), lastAlertTimestamp + 1)
        lastAlertTimestamp = timestamp
        val vault = HamiSecurityVault(applicationContext)
        val alert = AlertItem(
            text = detectedText,
            riskLabel = type,
            timestamp = timestamp,
            confidence = confidence,
            childId = childId,
            parentId = parentId,
            read = false,
            context = sourceContext,
            keywords = keywords,
            appName = appName,
            detectedWord = detectedWord
        )
        try {
            vault.saveAlert(alert)
        } catch (e: Exception) {
            Log.e("HamiSecurity", "Failed to save alert", e)
            return
        }


        QuizTriggerManager.onRiskDetected(
            service = this,
            category = type,
            childId = alert.childId,
            alertId = timestamp.toString(),
            timestamp = timestamp
        )
    }
    /*
      Updates the accessibilityServiceEnabled field for the current child document
      in Firestore when the service connects or disconnects.

      @param enabled Whether the accessibility service is active
     */
    private fun updateServiceStatus(enabled: Boolean) {
        if (childId != "unknown") {
            db.collection("child").document(childId)
                .update("accessibilityServiceEnabled", enabled)
                .addOnSuccessListener {
                    Log.d("HamiSecurity", "✅ Service status updated to: $enabled")
                }
                .addOnFailureListener { e ->
                    Log.e("HamiSecurity", "Failed to update service status: ${e.message}")
                }
        }
    }
    /*
      Logs when the system temporarily interrupts the accessibility service.
     */
    override fun onInterrupt() {
        Log.e("HamiSecurity", "🛑 Service interrupted!")
    }
    /*
      Cancels pending text analysis callbacks, dismisses any active quiz overlay,
      marks the service as disabled in Firestore, and cleans up resources on destroy.
     */
    override fun onDestroy() {
        analysisRunnable?.let { analysisHandler.removeCallbacks(it) }
        analysisRunnable = null
        QuizOverlayController.dismissForServiceStop()
        super.onDestroy()
        updateServiceStatus(false)
        Log.d("HamiSecurity", "🧹 Service destroyed and cleaned up")
    }
}