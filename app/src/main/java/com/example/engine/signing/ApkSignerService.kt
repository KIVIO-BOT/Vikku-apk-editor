package com.example.engine.signing

import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import com.example.data.model.SignatureVerificationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object ApkSignerService {

    suspend fun signApk(
        alignedInputApk: File,
        signedOutputApk: File,
        alias: String,
        material: LoadedSigningMaterial,
        minSdkVersion: Int = 24
    ): Result<SignatureVerificationResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(alignedInputApk.exists()) { "Aligned unsigned APK not found. Run Build APK first." }
            signedOutputApk.parentFile?.mkdirs()
            if (signedOutputApk.exists()) signedOutputApk.delete()

            val signerConfig = ApkSigner.SignerConfig.Builder(
                alias,
                material.privateKey,
                material.certificateChain
            ).build()

            ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(alignedInputApk)
                .setOutputApk(signedOutputApk)
                .setCreatedBy("APK Studio")
                .setMinSdkVersion(minSdkVersion.coerceIn(14, 35))
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .build()
                .sign()

            verifyApkSignature(signedOutputApk).getOrThrow()
        }
    }

    suspend fun verifyApkSignature(apkFile: File): Result<SignatureVerificationResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(apkFile.exists()) { "APK file not found for verification." }
                val result = ApkVerifier.Builder(apkFile).build().verify()
                val leafCert = result.signerCertificates.firstOrNull()
                val subject = leafCert?.subjectX500Principal?.name ?: "No signer certificate"
                val sha256 = leafCert?.let { KeystoreManager.computeSha256Fingerprint(it) } ?: "N/A"

                SignatureVerificationResult(
                    isVerified = result.isVerified,
                    v1Verified = result.isVerifiedUsingV1Scheme,
                    v2Verified = result.isVerifiedUsingV2Scheme,
                    v3Verified = result.isVerifiedUsingV3Scheme,
                    signerSubject = subject,
                    sha256Fingerprint = sha256,
                    errors = result.errors.map { it.toString() },
                    warnings = result.warnings.map { it.toString() }
                )
            }
        }
}
