package com.example.data.firebase

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.example.R
import com.example.data.local.EmployeeChangeLogEntity
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.NotificationEntity
import com.example.data.local.ReceivedAmountEntity
import com.example.data.local.ReceivedSource
import com.example.data.local.SyncActivityLogEntity
import com.example.data.local.SyncStatus
import com.example.data.local.YardEntity

import com.google.android.gms.tasks.Task
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write"),
}

@Keep
@IgnoreExtraProperties
data class FirestoreExpense(
    @DocumentId val docId: String = "",
    val ownerUid: String = "",
    val numericId: Long = 0L,
    val yardId: Long = 1L,
    val userId: Long = 1L,
    val yardNameSnapshot: String = "",
    val userNameSnapshot: String = "",
    val category: String = ExpenseCategory.FOOD.name,
    val amountIqd: Long = 0L,
    val note: String = "",
    val audited: Boolean = false,
    val auditedByName: String? = null,
    @ServerTimestamp val auditedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreReceivedAmount(
    @DocumentId val docId: String = "",
    val ownerUid: String = "",
    val numericId: Long = 0L,
    val yardId: Long = 1L,
    val userId: Long = 1L,
    val yardNameSnapshot: String = "",
    val userNameSnapshot: String = "",
    val source: String = ReceivedSource.EXCHANGE.name,
    val customSourceTitle: String = "",
    val amountIqd: Long = 0L,
    val note: String = "",
    val audited: Boolean = false,
    val auditedByName: String? = null,
    @ServerTimestamp val auditedAt: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreNotification(
    @DocumentId val docId: String = "",
    val ownerUid: String = "",
    val numericId: Long = 0L,
    val yardId: Long = 1L,
    val yardName: String = "",
    val userName: String = "",
    val category: String = ExpenseCategory.FOOD.name,
    val amountIqd: Long = 0L,
    val note: String = "",
    val read: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreYard(
    @DocumentId val docId: String = "",
    val ownerUid: String = "",
    val numericId: Long = 0L,
    val name: String = "",
    val currentEmployeeName: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreEmployeeChangeLog(
    @DocumentId val docId: String = "",
    val ownerUid: String = "",
    val numericId: Long = 0L,
    val yardId: Long = 1L,
    val yardName: String = "",
    val oldName: String = "",
    val newName: String = "",
    val changedByName: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class FirestoreSyncActivityLog(
    @DocumentId val docId: String = "",
    val ownerUid: String = "",
    val numericId: Long = 0L,
    val enabled: Boolean = true,
    val actionLabel: String = "",
    val changedByName: String = "",
    val changedByRole: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)


data class FirebaseConfigStatus(
    val isConfigured: Boolean,
    val isInitialized: Boolean,
    val projectId: String,
    val apiKey: String,
    val appId: String,
    val authDomain: String,
    val firestoreDatabaseId: String,
    val webClientId: String,
    val errorMessage: String? = null,
)

object FirebaseService {
    const val BOOTSTRAPPED_MANAGER_EMAIL = "shrktfydkrbla@gmail.com"
    private const val TAG = "FirebaseService"

    @Volatile
    private var lastInitError: String? = null

    fun getLastInitError(): String? = lastInitError

    /**
     * Reads and validates the generated Firebase configuration resources without throwing.
     * Note: Android google-services.json does not store a Web authDomain field; Firebase Auth
     * derives it from project_id as "<project_id>.firebaseapp.com".
     */
    fun readConfigStatus(context: Context): FirebaseConfigStatus {
        val appContext = context.applicationContext ?: context
        fun readString(resId: Int): String = runCatching {
            appContext.getString(resId).trim()
        }.getOrDefault("")

        val projectId = readString(R.string.project_id)
        val apiKey = readString(R.string.google_api_key)
        val appId = readString(R.string.google_app_id)
        val firestoreDatabaseId = readString(R.string.firestore_database_id)
        val webClientId = readString(R.string.default_web_client_id)
        val authDomain = if (projectId.isNotBlank()) "$projectId.firebaseapp.com" else ""

        val missing = buildList {
            if (projectId.isBlank()) add("projectId")
            if (apiKey.isBlank()) add("apiKey")
            if (appId.isBlank()) add("appId")
            if (authDomain.isBlank()) add("authDomain")
            if (firestoreDatabaseId.isBlank()) add("firestoreDatabaseId")
        }

        val isInitialized = runCatching {
            FirebaseApp.getApps(appContext).isNotEmpty()
        }.getOrDefault(false)

        val configError = if (missing.isNotEmpty()) {
            "إعدادات Firebase غير مكتملة: ${missing.joinToString(", ")}"
        } else {
            lastInitError
        }

        return FirebaseConfigStatus(
            isConfigured = missing.isEmpty(),
            isInitialized = isInitialized,
            projectId = projectId,
            apiKey = apiKey,
            appId = appId,
            authDomain = authDomain,
            firestoreDatabaseId = firestoreDatabaseId,
            webClientId = webClientId,
            errorMessage = configError,
        )
    }

    /**
     * Ensures FirebaseApp is initialized idempotently using google-services.json resources.
     * Never throws; captures any Throwable so the app stays usable with local login.
     */
    @Synchronized
    fun ensureInitialized(context: Context): FirebaseApp? {
        val appContext = context.applicationContext ?: context

        runCatching { FirebaseApp.getApps(appContext).firstOrNull() }
            .getOrNull()
            ?.let { existing ->
                lastInitError = null
                return existing
            }

        val status = readConfigStatus(appContext)
        if (!status.isConfigured) {
            lastInitError = status.errorMessage ?: "إعدادات Firebase غير مكتملة"
            Log.e(TAG, lastInitError.orEmpty())
            return null
        }

        val defaultInit = runCatching { FirebaseApp.initializeApp(appContext) }
        defaultInit.getOrNull()?.let { app ->
            lastInitError = null
            return app
        }

        return try {
            val storageBucket = runCatching { appContext.getString(R.string.google_storage_bucket) }.getOrNull()
            val senderId = runCatching { appContext.getString(R.string.gcm_defaultSenderId) }.getOrNull()

            val options = FirebaseOptions.Builder()
                .setApplicationId(status.appId)
                .setApiKey(status.apiKey)
                .setProjectId(status.projectId)
                .apply {
                    if (!storageBucket.isNullOrBlank()) setStorageBucket(storageBucket)
                    if (!senderId.isNullOrBlank()) setGcmSenderId(senderId)
                }
                .build()
            FirebaseApp.initializeApp(appContext, options).also {
                lastInitError = null
            }
        } catch (t: Throwable) {
            val detail = t.localizedMessage ?: t.javaClass.simpleName
            lastInitError = "تعذر تهيئة Firebase: $detail"
            Log.e(TAG, "Failed to initialize FirebaseApp", t)
            null
        }
    }

    fun getAuth(): FirebaseAuth = Firebase.auth

    fun getAuthOrNull(context: Context): FirebaseAuth? {
        val app = ensureInitialized(context) ?: return null
        return try {
            FirebaseAuth.getInstance(app).also {
                lastInitError = null
            }
        } catch (t: Throwable) {
            val detail = t.localizedMessage ?: t.javaClass.simpleName
            lastInitError = "تعذر تشغيل خدمة المصادقة (Firebase Auth): $detail"
            Log.e(TAG, "Failed to obtain FirebaseAuth", t)
            null
        }
    }

    fun getAuth(context: Context): FirebaseAuth {
        return getAuthOrNull(context) ?: Firebase.auth
    }

    /**
     * Always connects to the provisioned Firestore Enterprise named database ID
     * from firebase_applet_config.xml — never the unprovisioned (default) database.
     */
    fun getFirestoreOrNull(context: Context): FirebaseFirestore? {
        val appContext = context.applicationContext ?: context
        val app = ensureInitialized(appContext) ?: return null
        return try {
            val dbId = appContext.getString(R.string.firestore_database_id).trim()
            if (dbId.isBlank()) {
                lastInitError = "معرّف قاعدة بيانات Firestore غير موجود"
                return null
            }
            FirebaseFirestore.getInstance(app, dbId)
        } catch (t: Throwable) {
            val detail = t.localizedMessage ?: t.javaClass.simpleName
            lastInitError = "تعذر الاتصال بقاعدة بيانات Firestore: $detail"
            Log.e(TAG, "Failed to obtain FirebaseFirestore", t)
            null
        }
    }

    fun getFirestore(context: Context): FirebaseFirestore {
        val appContext = context.applicationContext ?: context
        val dbId = appContext.getString(R.string.firestore_database_id)
        return getFirestoreOrNull(appContext) ?: FirebaseFirestore.getInstance(dbId)
    }

    fun isBootstrappedManager(user: FirebaseUser?): Boolean {
        if (user == null) return false
        return user.email.equals(BOOTSTRAPPED_MANAGER_EMAIL, ignoreCase = true) && user.isEmailVerified
    }

    fun handleFirestoreError(
        exception: Throwable,
        operationType: OperationType,
        path: String?,
    ): String {
        val causes = generateSequence(exception) { it.cause }
        val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
            ?: causes.firstOrNull { it !is CancellationException }
            ?: exception

        val currentUser = try {
            Firebase.auth.currentUser
        } catch (_: Throwable) {
            null
        }

        val providerInfoList = currentUser?.providerData?.map { provider ->
            JSONObject().apply {
                put("providerId", provider.providerId)
                put("email", provider.email)
            }
        } ?: emptyList()

        val authInfoJson = JSONObject().apply {
            put("userId", currentUser?.uid)
            put("email", currentUser?.email)
            put("emailVerified", currentUser?.isEmailVerified)
            put("tenantId", currentUser?.tenantId)
            put("providerInfo", JSONArray(providerInfoList))
        }

        val errorInfoJson = JSONObject().apply {
            put("error", rootError.message ?: rootError.toString())
            put("operationType", operationType.value)
            put("path", path)
            put("authInfo", authInfoJson)
        }

        val jsonString = errorInfoJson.toString()
        Log.e("FirestoreError", "Firestore Error: $jsonString")
        return jsonString
    }

    private fun readLong(doc: DocumentSnapshot, field: String, default: Long = 0L): Long {
        val raw = doc.get(field) ?: return default
        return when (raw) {
            is Number -> raw.toLong()
            is String -> com.example.util.FormatUtils.convertArabicDigitsToLatin(raw.trim())
                .toLongOrNull() ?: default
            else -> default
        }
    }

    private fun readString(doc: DocumentSnapshot, field: String, default: String = ""): String {
        val raw = doc.get(field) ?: return default
        return when (raw) {
            is String -> raw.trim()
            else -> raw.toString().trim()
        }
    }

    private fun readBoolean(doc: DocumentSnapshot, field: String, default: Boolean = false): Boolean {
        return (doc.get(field) as? Boolean) ?: default
    }

    private fun readTimestampMillis(
        doc: DocumentSnapshot,
        field: String,
    ): Long? {
        val raw = runCatching {
            doc.getTimestamp(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
        }.getOrNull()
        if (raw != null) return raw.toDate().time
        val fallback = doc.get(field) ?: return null
        return when (fallback) {
            is Timestamp -> fallback.toDate().time
            is Number -> fallback.toLong()
            else -> null
        }
    }

    fun docToExpense(doc: DocumentSnapshot): ExpenseEntity? {
        return try {
            if (!doc.exists()) return null
            val rawCategory = readString(doc, "category", ExpenseCategory.FOOD.name)
            val safeCategory = ExpenseCategory.entries.firstOrNull { it.name == rawCategory }
                ?: ExpenseCategory.FOOD
            val createdMillis = readTimestampMillis(doc, "createdAt")
                ?: readTimestampMillis(doc, "updatedAt")
                ?: System.currentTimeMillis()
            val updatedMillis = readTimestampMillis(doc, "updatedAt") ?: createdMillis
            val numericId = readLong(doc, "numericId", 0L)
            val id = if (numericId > 0L) numericId else safeNumericIdFromDocId(doc.id)
            val yardId = readLong(doc, "yardId", 1L).coerceAtLeast(1L)
            val userId = readLong(doc, "userId", 1L).coerceAtLeast(1L)
            val amountIqd = readLong(doc, "amountIqd", 0L).coerceAtLeast(0L)
            val yardName = readString(doc, "yardNameSnapshot").ifBlank { "ساحة" }
            val userName = readString(doc, "userNameSnapshot")
            val note = readString(doc, "note")
            val audited = readBoolean(doc, "audited", false)
            val auditedByName = readString(doc, "auditedByName").ifBlank { null }
            val auditedAt = readTimestampMillis(doc, "auditedAt")

            ExpenseEntity(
                id = id,
                yardId = yardId,
                userId = userId,
                yardNameSnapshot = yardName,
                userNameSnapshot = userName,
                category = safeCategory.name,
                amountIqd = amountIqd,
                note = note,
                isAudited = audited,
                auditedByName = auditedByName,
                auditedAt = auditedAt,
                createdAt = createdMillis,
                updatedAt = updatedMillis,
                syncId = doc.id,
                syncStatus = SyncStatus.SYNCED.name,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing expense doc ${doc.id}", e)
            null
        }
    }

    fun docToReceivedAmount(doc: DocumentSnapshot): ReceivedAmountEntity? {
        return try {
            if (!doc.exists()) return null
            val rawSource = readString(doc, "source", ReceivedSource.EXCHANGE.name)
            val safeSource = ReceivedSource.entries.firstOrNull { it.name == rawSource }
                ?: ReceivedSource.EXCHANGE
            val createdMillis = readTimestampMillis(doc, "createdAt")
                ?: readTimestampMillis(doc, "updatedAt")
                ?: System.currentTimeMillis()
            val numericId = readLong(doc, "numericId", 0L)
            val id = if (numericId > 0L) numericId else safeNumericIdFromDocId(doc.id)
            val yardId = readLong(doc, "yardId", 1L).coerceAtLeast(1L)
            val userId = readLong(doc, "userId", 1L).coerceAtLeast(1L)
            val amountIqd = readLong(doc, "amountIqd", 0L).coerceAtLeast(0L)
            val yardName = readString(doc, "yardNameSnapshot").ifBlank { "ساحة" }
            val userName = readString(doc, "userNameSnapshot")
            val customSourceTitle = readString(doc, "customSourceTitle")
            val note = readString(doc, "note")
            val audited = readBoolean(doc, "audited", false)
            val auditedByName = readString(doc, "auditedByName").ifBlank { null }
            val auditedAt = readTimestampMillis(doc, "auditedAt")

            ReceivedAmountEntity(
                id = id,
                yardId = yardId,
                userId = userId,
                yardNameSnapshot = yardName,
                userNameSnapshot = userName,
                source = safeSource.name,
                customSourceTitle = customSourceTitle,
                amountIqd = amountIqd,
                note = note,
                isAudited = audited,
                auditedByName = auditedByName,
                auditedAt = auditedAt,
                createdAt = createdMillis,
                syncId = doc.id,
                syncStatus = SyncStatus.SYNCED.name,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing received doc ${doc.id}", e)
            null
        }
    }

    fun docToNotification(doc: DocumentSnapshot): NotificationEntity? {
        return try {
            if (!doc.exists()) return null
            val rawCategory = readString(doc, "category", ExpenseCategory.FOOD.name)
            val safeCategory = ExpenseCategory.entries.firstOrNull { it.name == rawCategory }
                ?: ExpenseCategory.FOOD
            val createdMillis = readTimestampMillis(doc, "createdAt")
                ?: readTimestampMillis(doc, "updatedAt")
                ?: System.currentTimeMillis()
            val numericId = readLong(doc, "numericId", 0L)
            val id = if (numericId > 0L) numericId else safeNumericIdFromDocId(doc.id)
            val yardId = readLong(doc, "yardId", 1L).coerceAtLeast(1L)
            val amountIqd = readLong(doc, "amountIqd", 0L).coerceAtLeast(0L)

            NotificationEntity(
                id = id,
                yardId = yardId,
                yardName = readString(doc, "yardName"),
                userName = readString(doc, "userName"),
                category = safeCategory.name,
                amountIqd = amountIqd,
                note = readString(doc, "note"),
                isRead = readBoolean(doc, "read", false),
                createdAt = createdMillis,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing notification doc ${doc.id}", e)
            null
        }
    }

    fun docToYard(doc: DocumentSnapshot): YardEntity? {
        return try {
            if (!doc.exists()) return null
            val name = readString(doc, "name")
            if (name.isBlank()) return null
            val numericId = readLong(doc, "numericId", 0L)
            val id = if (numericId > 0L) numericId else safeNumericIdFromDocId(doc.id)
            val currentEmployeeName = readString(doc, "currentEmployeeName")
            val createdMillis = readTimestampMillis(doc, "createdAt")
                ?: readTimestampMillis(doc, "updatedAt")
                ?: System.currentTimeMillis()
            YardEntity(
                id = id,
                name = name,
                currentEmployeeName = currentEmployeeName,
                createdAt = createdMillis,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing yard doc ${doc.id}", e)
            null
        }
    }

    fun docToEmployeeChangeLog(doc: DocumentSnapshot): EmployeeChangeLogEntity? {
        return try {
            if (!doc.exists()) return null
            val numericId = readLong(doc, "numericId", 0L)
            val id = if (numericId > 0L) numericId else safeNumericIdFromDocId(doc.id)
            val yardId = readLong(doc, "yardId", 1L).coerceAtLeast(1L)
            val createdMillis = readTimestampMillis(doc, "createdAt")
                ?: readTimestampMillis(doc, "updatedAt")
                ?: System.currentTimeMillis()
            EmployeeChangeLogEntity(
                id = id,
                yardId = yardId,
                yardName = readString(doc, "yardName"),
                oldName = readString(doc, "oldName"),
                newName = readString(doc, "newName"),
                changedByName = readString(doc, "changedByName"),
                createdAt = createdMillis,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing employee change log doc ${doc.id}", e)
            null
        }
    }

    fun docToSyncActivityLog(doc: DocumentSnapshot): SyncActivityLogEntity? {
        return try {
            if (!doc.exists()) return null
            val numericId = readLong(doc, "numericId", 0L)
            val id = if (numericId > 0L) numericId else safeNumericIdFromDocId(doc.id)
            val createdMillis = readTimestampMillis(doc, "createdAt")
                ?: readTimestampMillis(doc, "updatedAt")
                ?: System.currentTimeMillis()
            val enabled = readBoolean(doc, "enabled", true)
            val actionLabel = readString(doc, "actionLabel").ifBlank {
                if (enabled) "تشغيل" else "إيقاف"
            }
            SyncActivityLogEntity(
                id = id,
                enabled = enabled,
                actionLabel = actionLabel,
                changedByName = readString(doc, "changedByName"),
                changedByRole = readString(doc, "changedByRole"),
                createdAt = createdMillis,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing sync activity log doc ${doc.id}", e)
            null
        }
    }


    /**
     * Generates a stable positive 53-bit-safe numeric ID from a Firestore document ID
     * so records from multiple devices never collide on local auto-increment IDs (1, 2, 3...).
     */
    fun safeNumericIdFromDocId(docId: String): Long {
        val asLong = docId.toLongOrNull()
        if (asLong != null && asLong > 0L) return asLong
        var hash = 1125899906842597L
        for (ch in docId) {
            hash = 31L * hash + ch.code.toLong()
        }
        return (hash and 0x001FFFFFFFFFFFFFL).coerceAtLeast(1L)
    }

    fun resolveYardIdForUser(fullName: String): Long? {
        return when {
            fullName.contains("غسان") || fullName.contains("عبدالله") || fullName.contains("خضير") -> null
            fullName.contains("حسنين") || fullName.contains("حيدر") -> 1L
            fullName.contains("أحمد") || fullName.contains("لعيبي") || fullName.contains("كاظم") -> 2L
            fullName.contains("ياسر") || fullName.contains("جاسم") -> 3L
            fullName.contains("مزهر") || fullName.contains("صادق") -> 4L
            else -> 1L
        }
    }
}

suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { exception ->
        if (cont.isActive) cont.resumeWithException(exception)
    }
    addOnCanceledListener {
        if (cont.isActive) cont.cancel()
    }
}
