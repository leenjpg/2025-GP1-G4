package com.example.Hami

import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.tasks.await
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.Firebase

/*
   Authentication manager handling parent account operations via Firebase Authentication.
   Supports signing in, registering accounts, sending password reset emails, sending and
   verifying email verification links, signing out, and reading the current authenticated user.
 */
class AuthManager {
    private val auth: FirebaseAuth = Firebase.auth

         /*
          Authenticates an existing parent account using email and password.
          Validates non-blank inputs first and maps common Firebase authentication
          errors to localized Arabic error messages.

          @param email Parent account email address
          @param password Parent account password
          @param onResult Callback invoked with success status and optional error message
         */
    fun loginParent(email: String, password: String, onResult: (Boolean, String?) -> Unit) {
        // Validate input first
        if (email.isBlank() || password.isBlank()) {
            onResult(false, "البريد الإلكتروني وكلمة المرور مطلوبان")
            return
        }

        auth.signInWithEmailAndPassword(email, password)
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    onResult(true, null)
                } else {
                    val errorMsg = when {
                        task.exception?.message?.contains("no user record") == true ->
                            "لا يوجد حساب بهذا البريد الإلكتروني"
                        task.exception?.message?.contains("password is invalid") == true ->
                            "كلمة المرور غير صحيحة"
                        task.exception?.message?.contains("network error") == true ->
                            "خطأ في الاتصال بالشبكة"
                        task.exception?.message?.contains("invalid email") == true ->
                            "البريد الإلكتروني غير صالح"
                        else -> task.exception?.message ?: "حدث خطأ غير متوقع"
                    }
                    onResult(false, errorMsg)
                }
            }
            .addOnFailureListener { exception ->
                onResult(false, exception.message ?: "فشل الاتصال بالخادم")
            }
    }
    /*
      Creates a new parent account in Firebase Authentication with email and password.
      Checks for blank fields and minimum password length (6 characters) before
      calling Firebase, returning localized Arabic error messages on failure.

      @param email New parent account email address
      @param password New account password (minimum 6 characters)
      @param onResult Callback invoked with success status and optional error message
     */
    fun signupParent(email: String, password: String, onResult: (Boolean, String?) -> Unit) {
        if (email.isBlank() || password.isBlank()) {
            onResult(false, "البريد الإلكتروني وكلمة المرور مطلوبان")
            return
        }

        if (password.length < 6) {
            onResult(false, "كلمة المرور يجب أن تكون 6 أحرف على الأقل")
            return
        }

        auth.createUserWithEmailAndPassword(email, password)
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    onResult(true, null)
                } else {
                    val errorMsg = when {
                        task.exception?.message?.contains("email address is already in use") == true ->
                            "البريد الإلكتروني مستخدم بالفعل"
                        task.exception?.message?.contains("invalid email") == true ->
                            "البريد الإلكتروني غير صالح"
                        task.exception?.message?.contains("weak password") == true ->
                            "كلمة المرور ضعيفة"
                        else -> task.exception?.message ?: "حدث خطأ في التسجيل"
                    }
                    onResult(false, errorMsg)
                }
            }
    }
    /*
      Sends a password reset email to the specified address via Firebase Authentication.
      Validates that the email is not blank and maps common failures to Arabic messages.

      @param email Email address associated with the account
      @param onResult Callback invoked with success flag and status or error message
     */
    fun resetPassword(email: String, onResult: (Boolean, String?) -> Unit) {
        if (email.isBlank()) {
            onResult(false, "البريد الإلكتروني مطلوب")
            return
        }

        auth.sendPasswordResetEmail(email)
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    onResult(true, "تم إرسال رابط إعادة التعيين إلى بريدك الإلكتروني")
                } else {
                    val errorMsg = when {
                        task.exception?.message?.contains("no user record") == true ->
                            "لا يوجد حساب بهذا البريد الإلكتروني"
                        task.exception?.message?.contains("invalid email") == true ->
                            "البريد الإلكتروني غير صالح"
                        else -> task.exception?.message ?: "حدث خطأ في إرسال رابط إعادة التعيين"
                    }
                    onResult(false, errorMsg)
                }
            }
            .addOnFailureListener { exception ->
                onResult(false, exception.message ?: "فشل الاتصال بالخادم")
            }
    }
    /*
      Optionally updates the signed-in user's display name and sends an Arabic
      email verification link. Throws an IllegalStateException if no user is signed in.

      @param pendingName Optional display name to set on the user profile before sending
     */
    suspend fun sendEmailVerification(pendingName: String = "") {
        val user = auth.currentUser ?: error("No user")
        if (pendingName.isNotBlank()) {
            user.updateProfile(
                UserProfileChangeRequest.Builder().setDisplayName(pendingName).build()
            ).await()
        }
        auth.setLanguageCode("ar")
        user.sendEmailVerification().await()
    }
    /*
      Reloads the current Firebase user, checks email verification status, and forces
      a token refresh when verified.

      @return Verified ParentUser instance, or null if the email is not yet verified
     */
    suspend fun verifyEmail(): ParentUser? {
        val user = auth.currentUser ?: error("No user")
        user.reload().await()
        val fresh = auth.currentUser ?: error("No user")
        if (!fresh.isEmailVerified) return null
        fresh.getIdToken(true).await()
        return ParentUser(fresh.uid, fresh.email.orEmpty(), fresh.displayName.orEmpty(), true)
    }
    /*
      Signs out the currently authenticated parent from Firebase Authentication.
     */
    fun logoutParent() {
        auth.signOut()
    }
    /*
      Checks whether a user is currently signed in with a verified email address.

      @return true if a current user exists and isEmailVerified is true, false otherwise
     */
    fun isParentAuthenticated(): Boolean = auth.currentUser?.isEmailVerified == true
    /*
      Maps the active FirebaseUser into a ParentUser model if signed in.

      @return ParentUser for the current session, or null if no user is signed in
     */
    fun getCurrentUser(): ParentUser? {
        val user = auth.currentUser
        return user?.let {
            ParentUser(
                uid = it.uid,
                email = it.email ?: "", displayName = it.displayName ?: "", isEmailVerified = it.isEmailVerified
            )
        }
    }
}
