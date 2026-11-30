package com.example.Hami
/*
   Data model representing a parent account in Hami, holding Firebase authentication
   identity details, email verification status, and account creation timestamp.
 */
data class ParentUser(
    val uid: String,
    val email: String,
    val displayName: String = "",
    val isEmailVerified: Boolean = false,
    val createdAt: com.google.firebase.Timestamp? = null
)
/*
   Data model representing a monitored child profile linked to a parent account,
   storing profile identity, age, bound device ID, accessibility service activation state,
   and configurable safety feature flags.
 */
data class ChildProfile(
    val childId: String,
    val parentId: String,
    val childName: String,
    val age: Int,
    val deviceId: String = "",
    val createdAt: com.google.firebase.Timestamp? = null,
    val accessibilityServiceEnabled: Boolean = false,
    val safetySettings: Map<String, Any> = mapOf(
        "aiEnabled" to true,
        "educationTipsEnabled" to true
    )
)