package com.example.builder

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.model.SigningKeyRecord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Isolated signing key vault stored in noBackupFilesDir/keystore_vault/.
 * Private PKCS12 blobs are encrypted at rest with an AndroidKeyStore AES-GCM wrapping key
 * (or software AES wrapping key when running in non-hardware JVM unit tests).
 * Supports password-encrypted portable backup export and import.
 */
class KeyVaultManager(private val context: Context) {

    private val vaultDir = File(context.noBackupFilesDir, "keystore_vault").apply { mkdirs() }
    private val indexFile = File(vaultDir, "keys_index.json")

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val WRAPPING_KEY_ALIAS = "html_apk_studio_vault_wrap_v1"
        private const val GCM_TAG_BITS = 128
        private const val PBKDF2_ITERATIONS = 120_000
    }

    @Synchronized
    fun listKeys(): List<SigningKeyRecord> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(indexFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        SigningKeyRecord(
                            id = o.getString("id"),
                            alias = o.getString("alias"),
                            displayName = o.getString("displayName"),
                            subjectDn = o.getString("subjectDn"),
                            sha256Fingerprint = o.getString("sha256Fingerprint"),
                            algorithm = o.getString("algorithm"),
                            createdAtEpochMs = o.getLong("createdAtEpochMs"),
                            expiresAtEpochMs = o.getLong("expiresAtEpochMs"),
                            vaultFileName = o.getString("vaultFileName")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun getKeyById(keyId: String): SigningKeyRecord? = listKeys().firstOrNull { it.id == keyId }

    @Synchronized
    fun generateProjectKey(
        displayName: String,
        commonName: String,
        organization: String = "HTML APK Studio",
        algorithm: ApkSigningManager.KeyAlgorithm = ApkSigningManager.KeyAlgorithm.RSA_2048
    ): SigningKeyRecord {
        val keyId = UUID.randomUUID().toString()
        val alias = "proj_${keyId.take(8)}"
        val internalPass = generateRandomPassword()
        val generated = ApkSigningManager.generateSelfSignedPkcs12(
            commonName = commonName,
            organization = organization,
            alias = alias,
            storePassword = internalPass,
            algorithm = algorithm
        )

        val vaultFileName = "$keyId.vault"
        saveEncryptedVaultEntry(vaultFileName, generated.pkcs12Bytes, internalPass)
        internalPass.fill('\u0000')

        val record = SigningKeyRecord(
            id = keyId,
            alias = generated.alias,
            displayName = displayName.ifBlank { commonName },
            subjectDn = generated.subjectDn,
            sha256Fingerprint = generated.sha256Fingerprint,
            algorithm = algorithm.name,
            createdAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = generated.expiresAtEpochMs,
            vaultFileName = vaultFileName
        )

        val updated = listKeys() + record
        saveIndex(updated)
        return record
    }

    @Synchronized
    fun deleteKey(keyId: String): Boolean {
        val existing = listKeys()
        val target = existing.firstOrNull { it.id == keyId } ?: return false
        File(vaultDir, target.vaultFileName).delete()
        saveIndex(existing.filterNot { it.id == keyId })
        return true
    }

    @Synchronized
    fun loadForSigning(keyId: String): Pair<ByteArray, CharArray> {
        val record = getKeyById(keyId)
            ?: error("Podpisový klíč nebyl nalezen v trezoru.")
        return loadDecryptedVaultEntry(record.vaultFileName)
    }

    /**
     * Exports a password-encrypted portable backup bundle (.studiokey) containing the PKCS12
     * and metadata without exposing the vault's internal storage password.
     */
    @Synchronized
    fun exportEncryptedBackup(keyId: String, backupPassword: CharArray): ByteArray {
        require(backupPassword.size >= 6) { "Heslo zálohy musí mít alespoň 6 znaků." }
        val record = getKeyById(keyId) ?: error("Klíč neexistuje.")
        val (p12Bytes, internalPass) = loadDecryptedVaultEntry(record.vaultFileName)

        // Re-wrap PKCS12 with user's backup password so imported .p12 works cleanly too
        val ks = KeyStore.getInstance("PKCS12")
        p12Bytes.inputStream().use { ks.load(it, internalPass) }
        internalPass.fill('\u0000')

        val rewrappedOut = java.io.ByteArrayOutputStream()
        ks.store(rewrappedOut, backupPassword)
        val userProtectedP12 = rewrappedOut.toByteArray()

        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val aesKey = deriveKey(backupPassword, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(userProtectedP12)

        val payload = JSONObject().apply {
            put("format", "html-apk-studio-key-v1")
            put("displayName", record.displayName)
            put("algorithm", record.algorithm)
            put("sha256Fingerprint", record.sha256Fingerprint)
            put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        }
        return payload.toString(2).toByteArray(Charsets.UTF_8)
    }

    @Synchronized
    fun importEncryptedBackupOrPkcs12(
        rawBytes: ByteArray,
        password: CharArray,
        displayNameOverride: String? = null
    ): SigningKeyRecord {
        val textAttempt = runCatching { JSONObject(String(rawBytes, Charsets.UTF_8)) }.getOrNull()
        val p12Bytes: ByteArray
        val resolvedName: String
        val algoHint: String

        if (textAttempt != null && textAttempt.optString("format") == "html-apk-studio-key-v1") {
            val salt = Base64.decode(textAttempt.getString("salt"), Base64.DEFAULT)
            val iv = Base64.decode(textAttempt.getString("iv"), Base64.DEFAULT)
            val ciphertext = Base64.decode(textAttempt.getString("ciphertext"), Base64.DEFAULT)
            val aesKey = deriveKey(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            p12Bytes = cipher.doFinal(ciphertext)
            resolvedName = displayNameOverride?.takeIf { it.isNotBlank() }
                ?: textAttempt.optString("displayName", "Importovaný klíč")
            algoHint = textAttempt.optString("algorithm", "PKCS12")
        } else {
            p12Bytes = rawBytes
            resolvedName = displayNameOverride?.takeIf { it.isNotBlank() } ?: "Importovaný PKCS12"
            algoHint = "PKCS12"
        }

        val inspected = ApkSigningManager.inspectPkcs12(p12Bytes, password)
        val existingMatch = listKeys().firstOrNull { it.sha256Fingerprint == inspected.sha256Fingerprint }
        if (existingMatch != null) return existingMatch

        val keyId = UUID.randomUUID().toString()
        val vaultFileName = "$keyId.vault"
        saveEncryptedVaultEntry(vaultFileName, p12Bytes, password)

        val record = SigningKeyRecord(
            id = keyId,
            alias = inspected.alias,
            displayName = resolvedName,
            subjectDn = inspected.subjectDn,
            sha256Fingerprint = inspected.sha256Fingerprint,
            algorithm = algoHint,
            createdAtEpochMs = System.currentTimeMillis(),
            expiresAtEpochMs = inspected.expiresAtEpochMs,
            vaultFileName = vaultFileName
        )
        saveIndex(listKeys() + record)
        return record
    }

    private fun saveEncryptedVaultEntry(fileName: String, p12Bytes: ByteArray, internalPass: CharArray) {
        val secretPayload = JSONObject().apply {
            put("pass", String(internalPass))
            put("p12", Base64.encodeToString(p12Bytes, Base64.NO_WRAP))
        }.toString().toByteArray(Charsets.UTF_8)

        val wrapKey = getOrCreateWrappingKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(secretPayload)

        val envelope = JSONObject().apply {
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("data", Base64.encodeToString(encrypted, Base64.NO_WRAP))
        }
        val target = File(vaultDir, fileName)
        val tmp = File(vaultDir, "$fileName.tmp")
        tmp.writeText(envelope.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun loadDecryptedVaultEntry(fileName: String): Pair<ByteArray, CharArray> {
        val target = File(vaultDir, fileName)
        require(target.exists()) { "Soubor klíče v trezoru chybí." }
        val envelope = JSONObject(target.readText(Charsets.UTF_8))
        val iv = Base64.decode(envelope.getString("iv"), Base64.DEFAULT)
        val data = Base64.decode(envelope.getString("data"), Base64.DEFAULT)

        val wrapKey = getOrCreateWrappingKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plain = JSONObject(String(cipher.doFinal(data), Charsets.UTF_8))
        val pass = plain.getString("pass").toCharArray()
        val p12 = Base64.decode(plain.getString("p12"), Base64.DEFAULT)
        return p12 to pass
    }

    private fun getOrCreateWrappingKey(): SecretKey {
        return runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = ks.getKey(WRAPPING_KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            gen.init(
                KeyGenParameterSpec.Builder(
                    WRAPPING_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            gen.generateKey()
        }.getOrElse {
            // Software key fallback only if AndroidKeyStore is unavailable (e.g., Robolectric JVM)
            val fallbackFile = File(vaultDir, ".soft_wrap.key")
            if (fallbackFile.exists()) {
                SecretKeySpec(fallbackFile.readBytes(), "AES")
            } else {
                val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
                fallbackFile.writeBytes(raw)
                SecretKeySpec(raw, "AES")
            }
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKey {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, 256)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun generateRandomPassword(): CharArray {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(bytes, Base64.NO_WRAP).toCharArray()
    }

    private fun saveIndex(records: List<SigningKeyRecord>) {
        val arr = JSONArray()
        for (r in records) {
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("alias", r.alias)
                put("displayName", r.displayName)
                put("subjectDn", r.subjectDn)
                put("sha256Fingerprint", r.sha256Fingerprint)
                put("algorithm", r.algorithm)
                put("createdAtEpochMs", r.createdAtEpochMs)
                put("expiresAtEpochMs", r.expiresAtEpochMs)
                put("vaultFileName", r.vaultFileName)
            })
        }
        val tmp = File(vaultDir, "keys_index.json.tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(indexFile)) {
            tmp.copyTo(indexFile, overwrite = true)
            tmp.delete()
        }
    }
}
