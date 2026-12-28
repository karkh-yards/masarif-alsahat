package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.firebase.FirebaseService
import com.example.data.firebase.OperationType
import com.example.data.firebase.await
import com.example.data.local.ExpenseCategory
import com.example.data.local.UserEntity
import com.example.ui.AppScreen
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessaging
import java.security.MessageDigest

object PushNotificationHelper {

    const val CHANNEL_ID = "yard_expenses_alerts"
    const val EXTRA_OPEN_SCREEN = "extra_open_screen"
    private const val PREFS_NAME = "yard_fcm_prefs"
    private const val KEY_LAST_TOKEN = "last_fcm_token"
    private const val TAG = "PushNotificationHelper"

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .build()

        val channel = NotificationChannel(
            CHANNEL_ID,
            "تنبيهات مصاريف الساحات",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "إشعارات فورية للمدراء عند تسجيل أي مصروف جديد في الساحات"
            enableLights(true)
            enableVibration(true)
            if (soundUri != null) {
                setSound(soundUri, audioAttributes)
            }
        }
        manager.createNotificationChannel(channel)
    }

    fun hasPostNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun areNotificationsEnabled(context: Context): Boolean {
        val osEnabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(true)
        return osEnabled && hasPostNotificationPermission(context)
    }

    fun openAppNotificationSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        runCatching { context.startActivity(intent) }.onFailure {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback) }
        }
    }

    fun buildOpenExpenseLogPendingIntent(
        context: Context,
        requestCode: Int,
    ): PendingIntent {
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_SCREEN, AppScreen.LOG.name)
        }
        val immutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getActivity(context, requestCode, tapIntent, immutableFlag)
    }

    fun showExpensePushNotification(
        context: Context,
        yardName: String,
        employeeName: String,
        amountIqd: Long,
        categoryKeyOrLabel: String,
        note: String = "",
        notificationId: Int = (System.currentTimeMillis() and 0x7FFFFFFF).toInt(),
    ) {
        val appContext = context.applicationContext ?: context
        ensureNotificationChannel(appContext)
        if (!areNotificationsEnabled(appContext)) return

        val categoryLabel = ExpenseCategory.entries.firstOrNull {
            it.name.equals(categoryKeyOrLabel, ignoreCase = true)
        }?.arabicLabel ?: categoryKeyOrLabel.ifBlank { ExpenseCategory.FOOD.arabicLabel }

        val safeYard = yardName.ifBlank { "ساحة" }
        val safeEmployee = employeeName.ifBlank { "موظف الساحة" }
        val amountText = FormatUtils.formatIqd(amountIqd)

        val title = "مصروف جديد • $safeYard"
        val summaryLine = "بواسطة $safeEmployee • $categoryLabel • $amountText"
        val bigText = if (note.isNotBlank()) "$summaryLine\nملاحظة: $note" else summaryLine

        val pendingIntent = buildOpenExpenseLogPendingIntent(appContext, notificationId)

        val builder = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(summaryLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)

        runCatching {
            NotificationManagerCompat.from(appContext).notify(notificationId, builder.build())
        }.onFailure { err ->
            Log.w(TAG, "Unable to post notification", err)
        }
    }

    fun saveCachedToken(context: Context, token: String) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_TOKEN, token)
            .apply()
    }

    fun getCachedToken(context: Context): String? {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_TOKEN, null)
            ?.takeIf { it.isNotBlank() }
    }

    fun tokenDocId(token: String, managerRole: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$managerRole:$token".toByteArray())
            .take(16)
            .joinToString("") { "%02x".format(it) }
        return "tok_$digest"
    }

    suspend fun syncManagerFcmToken(
        context: Context,
        firestore: FirebaseFirestore?,
        auth: FirebaseAuth?,
        currentUser: UserEntity?,
        explicitToken: String? = null,
    ) {
        val fs = firestore ?: return
        val firebaseUser = auth?.currentUser ?: return
        if (!FirebaseService.isBootstrappedManager(firebaseUser)) return

        val token = explicitToken?.takeIf { it.isNotBlank() }
            ?: runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull()
            ?: getCachedToken(context)
            ?: return

        if (currentUser == null || !currentUser.isManager) {
            // Ensure yard accounts NEVER remain registered to receive manager push notifications
            for (role in listOf("MANAGER", "EXECUTIVE_MANAGER", "SUPERVISOR")) {
                val docId = tokenDocId(token, role)
                runCatching {
                    fs.collection("manager_fcm_tokens").document(docId).delete().await()
                }
            }
            return
        }

        saveCachedToken(context, token)
        val docId = tokenDocId(token, currentUser.role)
        val payload = mapOf(
            "ownerUid" to firebaseUser.uid,
            "token" to token.take(512),
            "managerName" to currentUser.fullName.take(100),
            "role" to currentUser.role,
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp(),
        )
        try {
            fs.collection("manager_fcm_tokens").document(docId).set(payload).await()
        } catch (e: Exception) {
            FirebaseService.handleFirestoreError(e, OperationType.WRITE, "manager_fcm_tokens/$docId")
        }
    }
}
