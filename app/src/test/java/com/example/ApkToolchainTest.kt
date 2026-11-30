package com.example

import com.example.data.model.CustomizationState
import com.example.engine.apk.ApkBuilder
import com.example.engine.apk.BinaryApkPatcher
import com.example.engine.apk.BinaryXmlDecoder
import com.example.engine.apk.ManifestPatchRequest
import com.example.engine.signing.ApkSignerService
import com.example.engine.signing.LoadedSigningMaterial
import kotlinx.coroutines.test.runTest
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Security
import java.util.Date
import java.util.zip.ZipFile

class ApkToolchainTest {

    @Test
    fun `binary manifest build and patch round trip succeeds`() {
        val raw = BinaryApkPatcher.buildMinimalBinaryManifest(
            packageName = "com.test.sample",
            appName = "Sample App",
            versionName = "1.2.3",
            versionCode = 12,
            minSdk = 24,
            targetSdk = 35
        )
        val parsed = BinaryXmlDecoder.parseManifest(raw)
        assertEquals("com.test.sample", parsed.packageName)
        assertEquals("1.2.3", parsed.versionName)
        assertEquals(12L, parsed.versionCode)
        assertEquals(24, parsed.minSdk)
        assertEquals(35, parsed.targetSdk)
        assertEquals("Sample App", parsed.labelLiteral)

        val patched = BinaryApkPatcher.patchBinaryManifest(
            raw,
            ManifestPatchRequest(
                packageName = "com.test.renamed",
                versionName = "2.0.0",
                versionCode = 20L,
                appLabelLiteral = "Renamed App"
            )
        )
        val parsedPatched = BinaryXmlDecoder.parseManifest(patched)
        assertEquals("com.test.renamed", parsedPatched.packageName)
        assertEquals("2.0.0", parsedPatched.versionName)
        assertEquals(20L, parsedPatched.versionCode)
        assertEquals("Renamed App", parsedPatched.labelLiteral)
    }

    @Test
    fun `build smali project and sign with BouncyCastle X509 cert verifies cleanly`() = runTest {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }

        val tempRoot = Files.createTempDirectory("apk_studio_test").toFile()
        try {
            val decoded = File(tempRoot, "decoded").apply { mkdirs() }
            val smaliPkgDir = File(decoded, "smali/com/test/hello").apply { mkdirs() }
            File(smaliPkgDir, "MainActivity.smali").writeText(
                BinaryApkPatcher.generateStarterActivitySmali("com.test.hello", "Hello APK")
            )
            val manifestBin = BinaryApkPatcher.buildMinimalBinaryManifest(
                packageName = "com.test.hello",
                appName = "Hello APK",
                versionName = "1.0.0",
                versionCode = 1,
                minSdk = 24,
                targetSdk = 35
            )
            File(decoded, "AndroidManifest.xml").writeText(BinaryXmlDecoder.decodeToXml(manifestBin))

            val buildRes = ApkBuilder.buildApk(
                projectDir = tempRoot,
                customization = CustomizationState(
                    appName = "Hello APK",
                    packageName = "com.test.hello",
                    versionName = "1.0.0",
                    versionCode = "1",
                    minSdk = "24",
                    targetSdk = "35"
                ),
                smaliModified = true,
                isBlankProject = true,
                onProgress = {}
            )
            assertTrue("Build should succeed: ${buildRes.exceptionOrNull()}", buildRes.isSuccess)
            val unsignedApk = File(buildRes.getOrThrow().outputApkPath!!)
            assertTrue(unsignedApk.exists())
            ZipFile(unsignedApk).use { zip ->
                assertTrue(zip.getEntry("AndroidManifest.xml") != null)
                assertTrue(zip.getEntry("classes.dex") != null)
            }

            // Generate RSA-2048 X.509 cert via BouncyCastle & sign using apksig
            val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
            val now = System.currentTimeMillis()
            val dn = X500Name("CN=Test Dev, O=APK Studio")
            val certHolder = JcaX509v3CertificateBuilder(
                dn,
                BigInteger.ONE,
                Date(now - 60_000L),
                Date(now + 365L * 24 * 3600 * 1000L),
                dn,
                keyPair.public
            ).build(JcaContentSignerBuilder("SHA256WithRSA").build(keyPair.private))
            val cert = JcaX509CertificateConverter().getCertificate(certHolder)

            val signedApk = File(tempRoot, "build/signed-test.apk")
            val verifyRes = ApkSignerService.signApk(
                alignedInputApk = unsignedApk,
                signedOutputApk = signedApk,
                alias = "testalias",
                material = LoadedSigningMaterial(keyPair.private, cert, listOf(cert)),
                minSdkVersion = 24
            )
            assertTrue("Signing failed: ${verifyRes.exceptionOrNull()}", verifyRes.isSuccess)
            val verification = verifyRes.getOrThrow()
            assertTrue("Signed APK should verify cleanly", verification.isVerified)
            assertTrue("v2 scheme should verify", verification.v2Verified)
            assertTrue("v3 scheme should verify", verification.v3Verified)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
