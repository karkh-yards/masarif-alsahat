package com.example.data.firebase

import android.util.Log
import com.example.data.local.AppDatabase
import com.example.util.FormatUtils
import com.example.util.PushNotificationHelper
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles background & closed-app FCM push notifications strictly for Managers (غسان / عبدالله).
 * Clicking the notification navigates directly to ExpenseLogScreen (AppScreen.LOG).
 */
class YardFirebaseMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val appContext = applicationContext
        PushNotificationHelper.saveCachedToken(appContext, token)
        serviceScope.launch {
            runCatching {
                val db = AppDatabase.getInstance(appContext)
                val session = db.sessionDao().getSession()
                val currentUser = session?.let { db.userDao().getUserById(it.loggedInUserId) }
                    ?.takeIf { it.isActive }
                PushNotificationHelper.syncManagerFcmToken(
                    context = appContext,
                    firestore = FirebaseService.getFirestoreOrNull(appContext),
                    auth = FirebaseService.getAuthOrNull(appContext),
                    currentUser = currentUser,
                    explicitToken = token,
                )
            }.onFailure { err ->
                Log.w(TAG, "Failed syncing refreshed FCM token", err)
            }
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val appContext = applicationContext
        serviceScope.launch {
            val db = AppDatabase.getInstance(appContext)
            val session = db.sessionDao().getSession()
            val activeUser = session?.let { db.userDao().getUserById(it.loggedInUserId) }
                ?.takeIf { it.isActive }

            // Strictly deliver push notifications ONLY to Managers (غسان and عبدالله)
            if (activeUser == null || !activeUser.isManager) {
                return@launch
            }

            val data = remoteMessage.data
            val yardName = data["yardName"].orEmpty().ifBlank { "ساحة" }
            val employeeName = data["employeeName"]
                ?: data["userName"]
                ?: "موظف الساحة"
            val category = data["category"].orEmpty()
            val amountIqd = FormatUtils.parsePositiveIqd(data["amountIqd"].orEmpty()) ?: 0L
            val note = data["note"].orEmpty()

            if (amountIqd > 0L || data.isNotEmpty()) {
                PushNotificationHelper.showExpensePushNotification(
                    context = appContext,
                    yardName = yardName,
                    employeeName = employeeName,
                    amountIqd = amountIqd,
                    categoryKeyOrLabel = category,
                    note = note,
                )
            } else {
                val title = remoteMessage.notification?.title ?: "مصروف جديد"
                val body = remoteMessage.notification?.body ?: ""
                PushNotificationHelper.showExpensePushNotification(
                    context = appContext,
                    yardName = title,
                    employeeName = "",
                    amountIqd = 0L,
                    categoryKeyOrLabel = body,
                    note = "",
                )
            }
        }
    }

    companion object {
        private const val TAG = "YardFcmService"
    }
}
