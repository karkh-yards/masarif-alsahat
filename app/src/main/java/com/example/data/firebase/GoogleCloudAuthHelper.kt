package com.example.data.firebase

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.CancellationException

sealed class CloudAuthResult {
    data class Success(val user: FirebaseUser) : CloudAuthResult()
    data class Error(val message: String, val cancelled: Boolean = false) : CloudAuthResult()
}

/**
 * Establishes a verified Firebase Auth cloud session using Google Sign-In via Jetpack
 * CredentialManager (reads default_web_client_id dynamically from generated resources).
 */
object GoogleCloudAuthHelper {

    suspend fun signInWithGoogle(
        activityContext: Context,
        auth: FirebaseAuth,
    ): CloudAuthResult {
        val webClientId = runCatching {
            activityContext.getString(R.string.default_web_client_id).trim()
        }.getOrDefault("")

        if (webClientId.isBlank()) {
            return CloudAuthResult.Error("إعدادات تسجيل الدخول السحابي (default_web_client_id) غير متوفرة")
        }

        return try {
            val credentialManager = CredentialManager.create(activityContext)
            val googleOption = GetSignInWithGoogleOption.Builder(webClientId).build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleOption)
                .build()

            val response = credentialManager.getCredential(
                request = request,
                context = activityContext,
            )

            val credential = response.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                val firebaseCredential = GoogleAuthProvider.getCredential(googleIdToken, null)
                val authResult = auth.signInWithCredential(firebaseCredential).await()
                val user = authResult.user
                    ?: return CloudAuthResult.Error("تعذر إتمام ربط الحساب السحابي")
                CloudAuthResult.Success(user)
            } else {
                CloudAuthResult.Error("نوع بيانات الاعتماد غير مدعوم للمزامنة السحابية")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            CloudAuthResult.Error("تم إلغاء ربط الحساب السحابي", cancelled = true)
        } catch (e: NoCredentialException) {
            CloudAuthResult.Error("لا يوجد حساب Google متاح على هذا الجهاز لربط المزامنة السحابية")
        } catch (e: GetCredentialException) {
            val detail = e.errorMessage?.toString().orEmpty()
            CloudAuthResult.Error(
                if (detail.isNotBlank()) "تعذر ربط حساب Google: $detail"
                else "تعذر ربط حساب Google بالمزامنة السحابية",
            )
        } catch (e: Exception) {
            CloudAuthResult.Error("تعذر الاتصال بـ Firebase: ${e.localizedMessage ?: "خطأ غير متوقع"}")
        }
    }

    suspend fun signOutCloud(context: Context, auth: FirebaseAuth?) {
        runCatching { auth?.signOut() }
        runCatching {
            CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
        }
    }
}
