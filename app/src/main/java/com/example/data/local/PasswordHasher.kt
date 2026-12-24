package com.example.data.local

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PasswordHasher {
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 12_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    data class HashedPassword(val hash: String, val salt: String)

    fun hashPassword(password: String): HashedPassword {
        val saltBytes = ByteArray(SALT_BYTES)
        SecureRandom().nextBytes(saltBytes)
        val hashBytes = pbkdf2(password.toCharArray(), saltBytes)
        return HashedPassword(
            hash = Base64.encodeToString(hashBytes, Base64.NO_WRAP),
            salt = Base64.encodeToString(saltBytes, Base64.NO_WRAP),
        )
    }

    fun verifyPassword(password: String, expectedHash: String, salt: String): Boolean {
        return try {
            val saltBytes = Base64.decode(salt, Base64.NO_WRAP)
            val expectedHashBytes = Base64.decode(expectedHash, Base64.NO_WRAP)
            val actualHashBytes = pbkdf2(password.toCharArray(), saltBytes)
            MessageDigest.isEqual(actualHashBytes, expectedHashBytes)
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    private fun pbkdf2(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
