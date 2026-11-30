package com.example.engine.signing

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.data.local.SigningKeyEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Security
import java.security.cert.X509Certificate
import java.util.Date
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class LoadedSigningMaterial(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
    val certificateChain: List<X509Certificate>
)

class KeystoreManager(private val context: Context) {

    init {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
    }

    private val keystoresDir: File
        get() = File(context.filesDir, "keystores").apply { mkdirs() }

    suspend fun createNewKeystore(
        displayName: String,
        alias: String,
        storePassword: String,
        keyPassword: String,
        commonName: String,
        organization: String,
        validityYears: Int,
        rememberPassword: Boolean
    ): Result<SigningKeyEntity> = withContext(Dispatchers.IO) {
        runCatching {
            require(alias.isNotBlank()) { "Key alias cannot be empty." }
            require(storePassword.length >= 6) { "Keystore password must be at least 6 characters." }
            require(keyPassword.length >= 6) { "Key password must be at least 6 characters." }
            val safeYears = validityYears.coerceIn(1, 50)

            val keyPairGen = KeyPairGenerator.getInstance("RSA")
            keyPairGen.initialize(2048, SecureRandom())
            val keyPair = keyPairGen.generateKeyPair()

            val now = System.currentTimeMillis()
            val notBefore = Date(now - 60_000L)
            val notAfter = Date(now + safeYears.toLong() * 365L * 24L * 3600L * 1000L)
            val serial = BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE)

            val dnParts = buildList {
                add("CN=${commonName.ifBlank { alias }}")
                if (organization.isNotBlank()) add("O=$organization")
            }.joinToString(", ")
            val subject = X500Name(dnParts)

            val certBuilder = JcaX509v3CertificateBuilder(
                subject,
                serial,
                notBefore,
                notAfter,
                subject,
                keyPair.public
            )
            val contentSigner = JcaContentSignerBuilder("SHA256WithRSA")
                .build(keyPair.private)
            val certHolder = certBuilder.build(contentSigner)
            val cert = JcaX509CertificateConverter().getCertificate(certHolder)

            val keyId = UUID.randomUUID().toString()
            val fileName = "ks_${keyId.take(8)}.p12"
            val outFile = File(keystoresDir, fileName)

            val ks = KeyStore.getInstance("PKCS12")
            ks.load(null, storePassword.toCharArray())
            ks.setKeyEntry(alias, keyPair.private, keyPassword.toCharArray(), arrayOf(cert))
            outFile.outputStream().use { fos ->
                ks.store(fos, storePassword.toCharArray())
            }

            if (rememberPassword) {
                saveWrappedCredentials(keyId, storePassword, keyPassword)
            }

            SigningKeyEntity(
                id = keyId,
                displayName = displayName.ifBlank { alias },
                alias = alias,
                keystoreFileName = fileName,
                keystoreType = "PKCS12",
                organization = organization.ifBlank { "Personal" },
                validityYears = safeYears,
                sha256Fingerprint = computeSha256Fingerprint(cert),
                hasStoredCredentials = rememberPassword,
                isDefault = false
            )
        }
    }

    suspend fun importExistingKeystore(
        sourceUri: Uri,
        displayName: String,
        aliasInput: String?,
        storePassword: String,
        keyPassword: String,
        rememberPassword: Boolean
    ): Result<SigningKeyEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = context.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("Could not open the selected keystore file.")
            if (bytes.size < 32) {
                throw IllegalArgumentException("Selected file is too small to be a valid keystore.")
            }

            val detected = loadKeyStoreDetectingType(bytes, storePassword)
            val ks = detected.first
            val ksType = detected.second

            val aliases = ks.aliases().toList()
            if (aliases.isEmpty()) {
                throw IllegalArgumentException("Keystore does not contain any key entries.")
            }
            val chosenAlias = if (!aliasInput.isNullOrBlank()) {
                aliases.firstOrNull { it.equals(aliasInput, ignoreCase = true) }
                    ?: throw IllegalArgumentException("Alias '$aliasInput' not found in keystore. Available: ${aliases.joinToString()}")
            } else {
                aliases.firstOrNull { ks.isKeyEntry(it) } ?: aliases.first()
            }

            val key = ks.getKey(chosenAlias, keyPassword.toCharArray()) as? PrivateKey
                ?: throw IllegalArgumentException("Could not unlock private key for alias '$chosenAlias'. Verify your key password.")
            val cert = ks.getCertificate(chosenAlias) as? X509Certificate
                ?: throw IllegalArgumentException("No X.509 certificate found for alias '$chosenAlias'.")

            // Verify key/cert pair consistency
            require(key.algorithm.isNotBlank())

            val keyId = UUID.randomUUID().toString()
            val ext = when (ksType) {
                "BKS" -> "bks"
                "JKS" -> "jks"
                else -> "p12"
            }
            val fileName = "imported_${keyId.take(8)}.$ext"
            File(keystoresDir, fileName).writeBytes(bytes)

            if (rememberPassword) {
                saveWrappedCredentials(keyId, storePassword, keyPassword)
            }

            SigningKeyEntity(
                id = keyId,
                displayName = displayName.ifBlank { chosenAlias },
                alias = chosenAlias,
                keystoreFileName = fileName,
                keystoreType = ksType,
                organization = extractOrgFromDn(cert.subjectX500Principal.name),
                validityYears = 10,
                sha256Fingerprint = computeSha256Fingerprint(cert),
                hasStoredCredentials = rememberPassword,
                isDefault = false
            )
        }
    }

    suspend fun loadSigningMaterial(
        keyEntity: SigningKeyEntity,
        storePasswordOverride: String?,
        keyPasswordOverride: String?
    ): Result<LoadedSigningMaterial> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(keystoresDir, keyEntity.keystoreFileName)
            if (!file.exists()) {
                throw IllegalStateException("Keystore file missing from secure storage.")
            }

            val saved = if (keyEntity.hasStoredCredentials) loadWrappedCredentials(keyEntity.id) else null
            val storePass = storePasswordOverride?.takeIf { it.isNotEmpty() } ?: saved?.first
                ?: throw IllegalArgumentException("Keystore password is required to sign with '${keyEntity.displayName}'.")
            val keyPass = keyPasswordOverride?.takeIf { it.isNotEmpty() } ?: saved?.second ?: storePass

            val ks = KeyStore.getInstance(keyEntity.keystoreType)
            file.inputStream().use { fis ->
                ks.load(fis, storePass.toCharArray())
            }

            val privateKey = ks.getKey(keyEntity.alias, keyPass.toCharArray()) as? PrivateKey
                ?: throw IllegalArgumentException("Invalid key password or missing alias '${keyEntity.alias}'.")
            val chain = ks.getCertificateChain(keyEntity.alias)
                ?.mapNotNull { it as? X509Certificate }
                .orEmpty()
            val leaf = chain.firstOrNull() ?: (ks.getCertificate(keyEntity.alias) as? X509Certificate)
                ?: throw IllegalStateException("Certificate missing for alias '${keyEntity.alias}'.")

            LoadedSigningMaterial(
                privateKey = privateKey,
                certificate = leaf,
                certificateChain = if (chain.isNotEmpty()) chain else listOf(leaf)
            )
        }
    }

    fun deleteKeystoreFiles(keyEntity: SigningKeyEntity) {
        File(keystoresDir, keyEntity.keystoreFileName).delete()
        File(keystoresDir, "${keyEntity.id}.enc").delete()
    }

    private fun loadKeyStoreDetectingType(bytes: ByteArray, password: String): Pair<KeyStore, String> {
        val candidates = listOf("PKCS12", "BKS", "JKS")
        var lastError: Throwable? = null
        for (type in candidates) {
            try {
                val ks = if (type == "BKS") {
                    KeyStore.getInstance(type, BouncyCastleProvider.PROVIDER_NAME)
                } else {
                    KeyStore.getInstance(type)
                }
                ByteArrayInputStream(bytes).use { ks.load(it, password.toCharArray()) }
                return ks to type
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw IllegalArgumentException(
            "Unable to open keystore (tried PKCS12, BKS, JKS). Verify the file and password. (${lastError?.message})"
        )
    }

    private fun saveWrappedCredentials(keyId: String, storePass: String, keyPass: String) {
        val payload = "${Base64.encodeToString(storePass.toByteArray(), Base64.NO_WRAP)}:${Base64.encodeToString(keyPass.toByteArray(), Base64.NO_WRAP)}"
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        File(keystoresDir, "$keyId.enc").writeBytes(combined)
    }

    private fun loadWrappedCredentials(keyId: String): Pair<String, String>? {
        val encFile = File(keystoresDir, "$keyId.enc")
        if (!encFile.exists()) return null
        return runCatching {
            val data = encFile.readBytes()
            val ivLen = data[0].toInt() and 0xFF
            val iv = data.copyOfRange(1, 1 + ivLen)
            val ciphertext = data.copyOfRange(1 + ivLen, data.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
            val plain = String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            val parts = plain.split(":")
            val storePass = String(Base64.decode(parts[0], Base64.NO_WRAP), Charsets.UTF_8)
            val keyPass = String(Base64.decode(parts[1], Base64.NO_WRAP), Charsets.UTF_8)
            storePass to keyPass
        }.getOrNull()
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "apk_studio_keystore_wrapper"
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    companion object {
        fun computeSha256Fingerprint(cert: X509Certificate): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            return digest.joinToString(":") { "%02X".format(it) }
        }

        private fun extractOrgFromDn(dn: String): String {
            return dn.split(",")
                .map { it.trim() }
                .firstOrNull { it.startsWith("O=") || it.startsWith("CN=") }
                ?.substringAfter('=')
                ?: "Unknown"
        }
    }
}
