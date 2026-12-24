package com.example.data.firebase

import android.content.Context
import android.util.Log
import androidx.annotation.Keep
import com.example.R
import com.example.data.local.ExpenseCategory
import com.example.data.local.ExpenseEntity
import com.example.data.local.NotificationEntity
import com.example.data.local.ReceivedAmountEntity
import com.example.data.local.ReceivedSource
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
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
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
    const val BOOTSTRAPPED_MANAGER_EMAIL = "kgccjxgvuyh@gmail.com"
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
     * Never throws; captures any Throwable so the app can still show LoginScreen with an error.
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

    fun docToExpense(doc: DocumentSnapshot): ExpenseEntity? {
        return try {
            val dto = doc.toObject(
                FirestoreExpense::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: return null
            val safeCategory = ExpenseCategory.entries.firstOrNull { it.name == dto.category }
                ?: ExpenseCategory.FOOD
            val createdMillis = (dto.createdAt ?: dto.updatedAt)?.toDate()?.time
                ?: System.currentTimeMillis()
            val updatedMillis = dto.updatedAt?.toDate()?.time ?: createdMillis
            val id = if (dto.numericId > 0L) dto.numericId else safeNumericIdFromDocId(doc.id)

            ExpenseEntity(
                id = id,
                yardId = dto.yardId.coerceAtLeast(1L),
                userId = dto.userId.coerceAtLeast(1L),
                yardNameSnapshot = dto.yardNameSnapshot.ifBlank { "ساحة" },
                userNameSnapshot = dto.userNameSnapshot,
                category = safeCategory.name,
                amountIqd = dto.amountIqd.coerceAtLeast(0L),
                note = dto.note,
                isAudited = dto.audited,
                auditedByName = dto.auditedByName,
                auditedAt = dto.auditedAt?.toDate()?.time,
                createdAt = createdMillis,
                updatedAt = updatedMillis,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing expense doc ${doc.id}", e)
            null
        }
    }

    fun docToReceivedAmount(doc: DocumentSnapshot): ReceivedAmountEntity? {
        return try {
            val dto = doc.toObject(
                FirestoreReceivedAmount::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: return null
            val safeSource = ReceivedSource.entries.firstOrNull { it.name == dto.source }
                ?: ReceivedSource.EXCHANGE
            val createdMillis = (dto.createdAt ?: dto.updatedAt)?.toDate()?.time
                ?: System.currentTimeMillis()
            val id = if (dto.numericId > 0L) dto.numericId else safeNumericIdFromDocId(doc.id)

            ReceivedAmountEntity(
                id = id,
                yardId = dto.yardId.coerceAtLeast(1L),
                userId = dto.userId.coerceAtLeast(1L),
                yardNameSnapshot = dto.yardNameSnapshot.ifBlank { "ساحة" },
                userNameSnapshot = dto.userNameSnapshot,
                source = safeSource.name,
                amountIqd = dto.amountIqd.coerceAtLeast(0L),
                note = dto.note,
                isAudited = dto.audited,
                auditedByName = dto.auditedByName,
                auditedAt = dto.auditedAt?.toDate()?.time,
                createdAt = createdMillis,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing received doc ${doc.id}", e)
            null
        }
    }

    fun docToNotification(doc: DocumentSnapshot): NotificationEntity? {
        return try {
            val dto = doc.toObject(
                FirestoreNotification::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: return null
            val safeCategory = ExpenseCategory.entries.firstOrNull { it.name == dto.category }
                ?: ExpenseCategory.FOOD
            val createdMillis = (dto.createdAt ?: dto.updatedAt)?.toDate()?.time
                ?: System.currentTimeMillis()
            val id = if (dto.numericId > 0L) dto.numericId else safeNumericIdFromDocId(doc.id)

            NotificationEntity(
                id = id,
                yardId = dto.yardId.coerceAtLeast(1L),
                yardName = dto.yardName,
                userName = dto.userName,
                category = safeCategory.name,
                amountIqd = dto.amountIqd.coerceAtLeast(0L),
                note = dto.note,
                isRead = dto.read,
                createdAt = createdMillis,
            )
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing notification doc ${doc.id}", e)
            null
        }
    }

    fun docToYard(doc: DocumentSnapshot): YardEntity? {
        return try {
            val dto = doc.toObject(
                FirestoreYard::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
            ) ?: return null
            if (dto.name.isBlank()) return null
            val id = if (dto.numericId > 0L) dto.numericId else safeNumericIdFromDocId(doc.id)
            val createdMillis = (dto.createdAt ?: dto.updatedAt)?.toDate()?.time
                ?: System.currentTimeMillis()
            YardEntity(id = id, name = dto.name, createdAt = createdMillis)
        } catch (e: Exception) {
            Log.e("FirebaseService", "Error parsing yard doc ${doc.id}", e)
            null
        }
    }

    fun safeNumericIdFromDocId(docId: String): Long {
        val asLong = docId.toLongOrNull()
        if (asLong != null && asLong > 0L) return asLong
        return (docId.hashCode().toLong() and 0x7FFFFFFFL).coerceAtLeast(1L)
    }

    fun resolveYardIdForUser(fullName: String): Long? {
        return when {
            fullName.contains("خضير") -> null
            fullName.contains("حيدر") -> 1L
            fullName.contains("كاظم") -> 2L
            fullName.contains("جاسم") -> 3L
            fullName.contains("صادق") -> 4L
            else -> 1L
        }
    }
}

fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        trySend(firebaseAuth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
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
