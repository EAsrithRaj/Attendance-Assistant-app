package com.asrith.attendance.data.backup

import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject
import org.json.JSONTokener

internal class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Binary envelope. The authenticated payload is UTF-8 JSON. */
internal object BackupFormat {
    const val SCHEMA = 3
    private const val FORMAT: Byte = 1
    private const val MAX_FILE_SIZE = 16 * 1024 * 1024
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val ITERATIONS = 600_000
    private val magic = "AABK".toByteArray(Charsets.US_ASCII)
    private val random = SecureRandom()
    private val headerSize = magic.size + 1 + SALT_BYTES + NONCE_BYTES

    fun write(open: () -> OutputStream, password: CharArray, document: JSONObject) {
        if (password.size !in 8..256) throw BackupException("Use a password with 8 to 256 characters.")
        val bytes = document.toString().toByteArray(Charsets.UTF_8)
        try {
            if (bytes.size > MAX_FILE_SIZE - headerSize - TAG_BYTES) throw BackupException("This workspace exceeds the 16 MiB backup limit.")
            val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
            val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val header = magic + byteArrayOf(FORMAT) + salt + nonce
            val encrypted = cipher(Cipher.ENCRYPT_MODE, password, header).doFinal(bytes)
            // A document provider may truncate its destination as soon as we open it.
            open().use { output ->
                output.write(header)
                output.write(encrypted)
            }
        } finally {
            bytes.fill(0)
        }
    }

    fun read(input: InputStream, password: CharArray): JSONObject {
        if (password.size !in 8..256) throw BackupException("Enter the password used to create this backup.")
        val header = ByteArray(headerSize)
        if (input.readFully(header) != header.size || !header.copyOfRange(0, magic.size).contentEquals(magic)) {
            throw BackupException("This file is not an Attendance Assistant backup.")
        }
        if (header[magic.size] != FORMAT) throw BackupException("This backup format version is unsupported.")
        val ciphertext = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (ciphertext.size() + header.size + count > MAX_FILE_SIZE) {
                throw BackupException("This file exceeds the 16 MiB backup limit.")
            }
            ciphertext.write(buffer, 0, count)
        }
        val plaintext = try {
            cipher(Cipher.DECRYPT_MODE, password, header).doFinal(ciphertext.toByteArray())
        } catch (failure: GeneralSecurityException) {
            throw BackupException("The password is incorrect or the backup is damaged.", failure)
        }
        return try {
            val decoded = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(plaintext)).toString()
            requireShallowJson(decoded)
            val tokens = JSONTokener(decoded)
            val document = tokens.nextValue() as JSONObject
            require(tokens.nextClean() == '\u0000')
            document
        } catch (failure: Exception) {
            throw BackupException("The backup contents are invalid.", failure)
        } finally {
            plaintext.fill(0)
        }
    }

    private fun requireShallowJson(text: String) {
        var depth = 0
        var quoted = false
        var escaped = false
        for (character in text) {
            when {
                escaped -> escaped = false
                quoted && character == '\\' -> escaped = true
                character == '"' -> quoted = !quoted
                quoted -> Unit
                character == '{' || character == '[' -> require(++depth <= 12)
                character == '}' || character == ']' -> require(--depth >= 0)
                character == '\'' -> throw BackupException("The backup contents are invalid.")
            }
        }
        require(depth == 0 && !quoted)
    }

    private fun cipher(mode: Int, password: CharArray, header: ByteArray): Cipher {
        val boundary = magic.size + 1 + SALT_BYTES
        val spec = PBEKeySpec(password, header.copyOfRange(magic.size + 1, boundary), ITERATIONS, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, header.copyOfRange(boundary, header.size)))
                updateAAD(header)
            }
        } finally {
            key.fill(0)
        }
    }

    private fun InputStream.readFully(bytes: ByteArray): Int {
        var offset = 0
        while (offset < bytes.size) {
            val count = read(bytes, offset, bytes.size - offset)
            if (count < 0) break
            offset += count
        }
        return offset
    }
}

internal fun JSONObject.strictLong(key: String): Long = when (val value = get(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> throw BackupException("A required backup number is invalid.")
}

internal fun JSONObject.strictString(key: String) =
    get(key) as? String ?: throw BackupException("A required backup text field is invalid.")

internal fun JSONObject.strictBoolean(key: String) =
    get(key) as? Boolean ?: throw BackupException("A required backup setting is invalid.")
