package com.example

import com.example.builder.ApkSigningManager
import com.example.builder.ApkZipAligner
import com.example.builder.AxmlEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile

class ApkBuilderPocUnitTest {

    @Test
    fun `generate RSA and ECDSA pkcs12 keystores`() {
        val pass = "test-secret-123".toCharArray()
        val rsa = ApkSigningManager.generateSelfSignedPkcs12(
            commonName = "Test App",
            organization = "Studio",
            alias = "project_key",
            storePassword = pass,
            algorithm = ApkSigningManager.KeyAlgorithm.RSA_2048
        )
        assertTrue(rsa.pkcs12Bytes.isNotEmpty())
        assertEquals(64, rsa.sha256Fingerprint.length)

        val inspected = ApkSigningManager.inspectPkcs12(rsa.pkcs12Bytes, pass)
        assertEquals("project_key", inspected.alias)
        assertEquals(rsa.sha256Fingerprint, inspected.sha256Fingerprint)

        val ec = ApkSigningManager.generateSelfSignedPkcs12(
            commonName = "Test EC App",
            organization = "Studio",
            alias = "ec_key",
            storePassword = pass,
            algorithm = ApkSigningManager.KeyAlgorithm.ECDSA_P256
        )
        assertTrue(ec.pkcs12Bytes.isNotEmpty())
        assertEquals(64, ec.sha256Fingerprint.length)
    }

    @Test
    fun `patch AXML, align ZIP, sign v2_v3, and verify real debug APK`() {
        val apkPath = System.getProperty("studio.template.apk.path")
        assertNotNull("JVM property studio.template.apk.path must be set by Gradle", apkPath)
        val debugApk = File(apkPath!!)
        assertTrue("app-debug.apk must exist at ${debugApk.absolutePath}", debugApk.isFile && debugApk.length() > 0L)

        val tempDir = kotlin.io.path.createTempDirectory("poc_apk_").toFile()
        try {
            val manifestBytes = ZipFile(debugApk).use { zf ->
                val entry = zf.getEntry("AndroidManifest.xml")
                assertNotNull("AndroidManifest.xml must exist in template", entry)
                zf.getInputStream(entry).use { it.readBytes() }
            }

            val parsedBefore = AxmlEditor.inspect(manifestBytes)
            assertEquals("com.aistudio.htmlapkstudio.vkmqrx", parsedBefore.packageName)

            val targetPkg = "com.custom.pocapp.demo1"
            val patchedBytes = AxmlEditor.patchManifest(
                manifestBytes,
                AxmlEditor.ManifestPatch(
                    targetPackage = targetPkg,
                    appLabel = "Moje PoC Aplikace",
                    versionCode = 42,
                    versionName = "2.4.0",
                    screenOrientation = "portrait",
                    usesCleartextTraffic = false,
                    requiredPermissions = setOf(
                        "android.permission.VIBRATE",
                        "android.permission.ACCESS_NETWORK_STATE"
                    ),
                    stripPermissions = setOf("android.permission.REQUEST_INSTALL_PACKAGES")
                )
            )

            val parsedAfter = AxmlEditor.inspect(patchedBytes)
            assertEquals(targetPkg, parsedAfter.packageName)
            assertEquals("Moje PoC Aplikace", parsedAfter.label)
            assertEquals(42, parsedAfter.versionCode)
            assertEquals("2.4.0", parsedAfter.versionName)
            assertTrue("Fully qualified MainActivity preserved", parsedAfter.componentClasses.any { it == "com.example.MainActivity" })
            assertFalse("REQUEST_INSTALL_PACKAGES stripped", parsedAfter.permissions.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
            assertTrue("FileProvider authority updated", parsedAfter.authorities.contains("$targetPkg.fileprovider"))
            assertTrue("InitializationProvider authority updated distinctly", parsedAfter.authorities.contains("$targetPkg.androidx-startup"))
            assertEquals("No duplicate provider authorities allowed", parsedAfter.authorities.size, parsedAfter.authorities.distinct().size)
            assertFalse(
                "No Studio package prefix allowed in provider authorities: ${parsedAfter.authorities}",
                parsedAfter.authorities.any { it.startsWith("com.aistudio.htmlapkstudio.vkmqrx.") }
            )
            assertFalse(
                "Custom defined permissions must be rewritten from Studio package",
                parsedAfter.definedPermissions.any { it.startsWith("com.aistudio.htmlapkstudio.vkmqrx.") }
            )
            assertTrue(
                "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION rewritten to target package",
                parsedAfter.definedPermissions.contains("$targetPkg.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") &&
                    parsedAfter.permissions.contains("$targetPkg.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
            )

            val unsignedAligned = File(tempDir, "unsigned-aligned.apk")
            val signedApk = File(tempDir, "signed-poc.apk")
            val runtimeJson = """{"mode":"runtime","appId":"$targetPkg"}""".toByteArray()

            ApkZipAligner.writeAlignedApk(
                templateApk = debugApk,
                outputUnsignedApk = unsignedAligned,
                replacements = mapOf("AndroidManifest.xml" to patchedBytes),
                additions = mapOf(
                    "assets/runtime_config.json" to { ByteArrayInputStream(runtimeJson) },
                    "assets/www/index.html" to { ByteArrayInputStream("<h1>OK</h1>".toByteArray()) }
                ),
                skipPredicate = { name ->
                    name.startsWith("META-INF/") && (
                        name.endsWith(".SF") || name.endsWith(".RSA") ||
                            name.endsWith(".DSA") || name.endsWith(".EC") ||
                            name == "META-INF/MANIFEST.MF"
                        )
                }
            )

            assertTrue("Aligned APK should verify 4B/16KB alignment", ApkZipAligner.verifyAlignment(unsignedAligned))
            ZipFile(unsignedAligned).use { zf ->
                assertNull("Old template JAR signature MF must be stripped before signing", zf.getEntry("META-INF/MANIFEST.MF"))
            }

            val pass = "pocpass".toCharArray()
            val key = ApkSigningManager.generateSelfSignedPkcs12("PoC", "Studio", "poc", pass)
            ApkSigningManager.signApk(unsignedAligned, signedApk, key.pkcs12Bytes, key.alias, pass, minSdkVersion = 30)

            val verification = ApkSigningManager.verifyApk(signedApk, minSdkVersion = 30)
            assertTrue("ApkVerifier errors: ${verification.errors}", verification.verified)
            assertTrue("v2 or v3 signature must be verified (v2=${verification.v2Verified}, v3=${verification.v3Verified})", verification.v2Verified || verification.v3Verified)
            val verificationV2 = ApkSigningManager.verifyApk(signedApk, minSdkVersion = 24)
            assertTrue("v2 signature must also verify for minSdk 24", verificationV2.v2Verified)
            assertEquals(key.sha256Fingerprint, verification.signerSha256)

            ZipFile(signedApk).use { zf ->
                assertNotNull(zf.getEntry("assets/runtime_config.json"))
                assertNotNull(zf.getEntry("assets/www/index.html"))
                val resEntry = zf.getEntry("resources.arsc")
                assertNotNull(resEntry)
                assertEquals(java.util.zip.ZipEntry.STORED, resEntry.method)
                assertNotNull("Fresh v1 signature manifest should be created by apksig", zf.getEntry("META-INF/MANIFEST.MF"))
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
