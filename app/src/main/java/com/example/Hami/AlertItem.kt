package com.example.Hami

/*
   Data model representing a flagged content alert generated for a child's device activity.
   Stores the detected text(word), classification label and confidence score, associated child and
   parent identifiers, alert review status, and source metadata such as app name or context.
 */

data class AlertItem(
    val text: String,
    val riskLabel: String,
    val timestamp: Long,
    val confidence: Float,
    val childId: String,
    val parentId: String,
    val childName: String = "",

    val read: Boolean = false,
    val actionTaken: String? = null,
    val context: String = "keyboard_input",
    val documentId: String = "",
    val keywords: List<String> = emptyList(),
    val appName: String = "غير معروف",

    val detectedWord: String = ""
)