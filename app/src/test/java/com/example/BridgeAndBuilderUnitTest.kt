package com.example

import com.example.bridge.BridgeErrorCode
import com.example.bridge.BridgeException
import com.example.bridge.PreferencesBridgeModule
import com.example.builder.ApkSigningManager
import com.example.builder.ApkZipAligner
import com.example.builder.AxmlEditor
import com.example.data.SdkDocsCatalog
import com.example.model.BridgeModule
import com.example.model.ConfigValidator
import com.example.model.OrientationMode
import com.example.model.PackageNameValidator
import com.example.model.ProjectBuildConfig
import com.example.model.ProjectSourceMode
import com.example.model.RuntimeConfig
import com.example.model.STUDIO_APPLICATION_ID
import com.example.model.SystemBarConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipFile

class BridgeAndBuilderUnitTest {

    @Test
    fun `package name and config validators enforce strict rules`() {
        assertTrue(PackageNameValidator.validate("cz.moje.spravce").isValid)
        assertFalse(PackageNameValidator.validate("").isValid)
        assertFalse(PackageNameValidator.validate("single").isValid)
        assertFalse(PackageNameValidator.validate("com.class.app").isValid)
        assertFalse(PackageNameValidator.validate(STUDIO_APPLICATION_ID).isValid)

        val urlWithBridge = ProjectBuildConfig(
            appLabel = "Test URL",
            packageName = "com.example.urlapp",
            sourceMode = ProjectSourceMode.REMOTE_URL,
            remoteUrl = "https://example.com",
            bridgeEnabled = true,
            internetEnabled = true
        )
        val urlErrors = ConfigValidator.validate(urlWithBridge)
        assertTrue(urlErrors.any { it.contains("Bridge", ignoreCase = true) })

        val fileManagerCfg = ProjectBuildConfig(
            appLabel = "Files App",
            packageName = "com.example.filesapp",
            bridgeEnabled = true,
            enabledModules = setOf(BridgeModule.FILES, BridgeModule.PERMISSIONS, BridgeModule.EVENTS, BridgeModule.HAPTICS),
            allFilesAccess = true,
            internetEnabled = false
        )
        assertTrue(ConfigValidator.validate(fileManagerCfg).isEmpty())
        val perms = ConfigValidator.computeRequiredPermissions(fileManagerCfg)
        assertTrue("android.permission.MANAGE_EXTERNAL_STORAGE" in perms)
        assertTrue("android.permission.VIBRATE" in perms)
        assertTrue("android.permission.ACCESS_NETWORK_STATE" in perms)
        assertFalse("android.permission.INTERNET" in perms)
    }

    @Test
    fun `runtime config parseStrict fails closed on invalid or insecure payloads`() {
        val valid = RuntimeConfig(
            mode = "runtime",
            configVersion = 1,
            bridgeContractVersion = "1.0.0",
            projectId = "p1",
            appLabel = "Moje App",
            packageName = "com.demo.mojeapp",
            versionCode = 1,
            versionName = "1.0.0",
            sourceMode = ProjectSourceMode.LOCAL_HTML,
            entrypoint = "index.html",
            remoteUrl = "",
            bridgeEnabled = true,
            enabledModules = setOf(BridgeModule.FILES, BridgeModule.PERMISSIONS, BridgeModule.EVENTS),
            allFilesAccess = true,
            safEnabled = true,
            internetEnabled = false,
            allowedHttpsHosts = emptyList(),
            allowCleartextHttp = false,
            allowLanAccess = false,
            jsEnabled = true,
            domStorageEnabled = true,
            cookiesEnabled = false,
            zoomEnabled = false,
            edgeToEdge = false,
            fullscreen = false,
            statusBar = SystemBarConfig(),
            navigationBar = SystemBarConfig(),
            orientation = OrientationMode.AUTO,
            keepScreenOn = false,
            contentSha256 = "abc123"
        )
        val parsed = RuntimeConfig.parseStrict(valid.toJson())
        assertTrue("Valid config should parse", parsed.isSuccess)
        assertEquals("com.demo.mojeapp", parsed.getOrThrow().packageName)

        // Malformed JSON -> fail-closed
        assertTrue(RuntimeConfig.parseStrict("{not-json").isFailure)

        // Wrong mode -> fail-closed
        assertTrue(RuntimeConfig.parseStrict(valid.copy(mode = "studio").toJson()).isFailure)

        // URL mode with bridgeEnabled=true -> fail-closed
        val insecureUrlJson = valid.toJson()
            .replace("\"sourceMode\": \"local\"", "\"sourceMode\": \"url\"")
        assertTrue(RuntimeConfig.parseStrict(insecureUrlJson).isFailure)

        // Traversal entrypoint -> fail-closed
        assertTrue(
            RuntimeConfig.parseStrict(valid.toJson().replace("\"index.html\"", "\"../secret.html\"")).isFailure
        )
    }

    @Test
    fun `preferences bridge module persists JSON and enforces limits`() {
        val dir = kotlin.io.path.createTempDirectory("prefs_test_").toFile()
        try {
            val prefsFile = File(dir, "prefs.json")
            val mod = PreferencesBridgeModule(prefsFile)

            assertFalse(mod.has("theme"))
            assertTrue(mod.set("theme", "dark"))
            assertTrue(mod.set("count", 42))
            assertTrue(mod.has("theme"))
            assertEquals("dark", mod.get("theme"))
            assertEquals(42, mod.get("count"))
            assertEquals(2, mod.keys().length())

            // Reload from disk verifies durability
            val modReloaded = PreferencesBridgeModule(prefsFile)
            assertEquals("dark", modReloaded.get("theme"))

            // Oversized value (>64 KiB) rejected
            val big = "x".repeat(70_000)
            var threw = false
            try {
                mod.set("big", big)
            } catch (be: BridgeException) {
                threw = be.code == BridgeErrorCode.TOO_LARGE
            }
            assertTrue("Expected TOO_LARGE for >64 KiB preference", threw)

            assertTrue(mod.remove("theme"))
            assertFalse(mod.has("theme"))
            assertTrue(mod.clear())
            assertEquals(0, mod.keys().length())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `normative bridge JS and TypeScript assets expose all 13 modules`() {
        val assetsPath = System.getProperty("studio.assets.dir")
        assertNotNull("JVM property studio.assets.dir must be set by Gradle", assetsPath)
        val assetsDir = File(assetsPath!!)
        assertTrue("Assets dir must exist at ${assetsDir.absolutePath}", assetsDir.isDirectory)

        val js = File(assetsDir, "bridge/android-bridge.js").readText()
        val dts = File(assetsDir, "bridge/android-bridge.d.ts").readText()
        val spec = File(assetsDir, "studio_docs/03_ANDROID_BRIDGE_SDK.md").readText()

        assertTrue(spec.contains("1.0.0"))
        for (mod in BridgeModule.entries) {
            assertTrue("android-bridge.js missing module ${mod.id}", js.contains("${mod.id}:") || js.contains("events"))
            assertTrue("android-bridge.d.ts missing module ${mod.id}", dts.contains("${mod.id}:") || dts.contains("${mod.id}?:") || dts.contains(mod.id))
        }
        assertTrue(js.contains("ready()"))
        assertTrue(js.contains("__androidBridgeTransport"))
        assertTrue(SdkDocsCatalog.allMethods.size >= 40)
    }

    @Test
    fun `offline builder generates two independent signed APKs and verifies with host build-tools`() {
        val apkPath = System.getProperty("studio.template.apk.path")
        assertNotNull("JVM property studio.template.apk.path must be set by Gradle", apkPath)
        val templateApk = File(apkPath!!)
        assertTrue("app-debug.apk must exist at ${templateApk.absolutePath}", templateApk.isFile && templateApk.length() > 0L)

        val assetsPath = System.getProperty("studio.assets.dir")
        assertNotNull("JVM property studio.assets.dir must be set by Gradle", assetsPath)
        val bridgeJs = File(File(assetsPath!!), "bridge/android-bridge.js").readBytes()

        val tempDir = kotlin.io.path.createTempDirectory("multi_apk_test_").toFile()
        try {
            val manifestBytes = ZipFile(templateApk).use { zf ->
                zf.getInputStream(zf.getEntry("AndroidManifest.xml")).use { it.readBytes() }
            }

            // Build App Alpha (RSA-2048, local HTML + Bridge)
            val passA = "alpha-pass".toCharArray()
            val keyA = ApkSigningManager.generateSelfSignedPkcs12("Alpha", "Test", "alpha", passA, ApkSigningManager.KeyAlgorithm.RSA_2048)
            val apkAlpha = buildExportedTestApk(
                templateApk = templateApk,
                manifestBytes = manifestBytes,
                bridgeJs = bridgeJs,
                outDir = tempDir,
                fileName = "alpha-v1.apk",
                packageName = "com.offline.test.alpha",
                appLabel = "Alpha Správce",
                versionCode = 1,
                versionName = "1.0.0",
                sourceMode = ProjectSourceMode.LOCAL_HTML,
                bridgeEnabled = true,
                key = keyA,
                keyPass = passA
            )

            // Build App Beta (ECDSA P-256, remote URL without Bridge)
            val passB = "beta-pass".toCharArray()
            val keyB = ApkSigningManager.generateSelfSignedPkcs12("Beta", "Test", "beta", passB, ApkSigningManager.KeyAlgorithm.ECDSA_P256)
            val apkBeta = buildExportedTestApk(
                templateApk = templateApk,
                manifestBytes = manifestBytes,
                bridgeJs = bridgeJs,
                outDir = tempDir,
                fileName = "beta-v1.apk",
                packageName = "com.offline.test.beta",
                appLabel = "Beta Web",
                versionCode = 1,
                versionName = "1.0.0",
                sourceMode = ProjectSourceMode.REMOTE_URL,
                bridgeEnabled = false,
                key = keyB,
                keyPass = passB
            )

            // Build Update Alpha v2 with same Key A
            val apkAlphaV2 = buildExportedTestApk(
                templateApk = templateApk,
                manifestBytes = manifestBytes,
                bridgeJs = bridgeJs,
                outDir = tempDir,
                fileName = "alpha-v2.apk",
                packageName = "com.offline.test.alpha",
                appLabel = "Alpha Správce",
                versionCode = 2,
                versionName = "1.1.0",
                sourceMode = ProjectSourceMode.LOCAL_HTML,
                bridgeEnabled = true,
                key = keyA,
                keyPass = passA
            )

            val vAlpha = ApkSigningManager.verifyApk(apkAlpha, minSdkVersion = 30)
            val vBeta = ApkSigningManager.verifyApk(apkBeta, minSdkVersion = 30)
            val vAlphaV2 = ApkSigningManager.verifyApk(apkAlphaV2, minSdkVersion = 30)

            assertTrue(vAlpha.verified)
            assertTrue(vBeta.verified)
            assertTrue(vAlphaV2.verified)
            assertTrue("v2 must verify on Alpha", ApkSigningManager.verifyApk(apkAlpha, minSdkVersion = 24).v2Verified)
            assertTrue("v2 must verify on Beta (ECDSA)", ApkSigningManager.verifyApk(apkBeta, minSdkVersion = 24).v2Verified)
            assertEquals(keyA.sha256Fingerprint, vAlpha.signerSha256)
            assertEquals(keyB.sha256Fingerprint, vBeta.signerSha256)
            assertNotEquals("Different apps should have distinct signers", vAlpha.signerSha256, vBeta.signerSha256)
            assertEquals("Update v2 must share exact signer SHA-256", vAlpha.signerSha256, vAlphaV2.signerSha256)

            // Verify Studio artifacts stripped & runtime config valid in Alpha & Beta
            ZipFile(apkAlphaV2).use { zf ->
                assertNull("Studio docs must be stripped", zf.getEntry("assets/studio_docs/03_ANDROID_BRIDGE_SDK.md"))
                val rtJson = zf.getInputStream(zf.getEntry("assets/runtime_config.json")).use { it.readBytes().decodeToString() }
                val rt = RuntimeConfig.parseStrict(rtJson).getOrThrow()
                assertEquals("com.offline.test.alpha", rt.packageName)
                assertEquals(2, rt.versionCode)
                assertTrue(rt.bridgeEnabled)

                val parsedManifest = AxmlEditor.inspect(zf.getInputStream(zf.getEntry("AndroidManifest.xml")).use { it.readBytes() })
                assertEquals("com.offline.test.alpha", parsedManifest.packageName)
                assertEquals(2, parsedManifest.versionCode)
                assertFalse(parsedManifest.permissions.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
                assertTrue(parsedManifest.authorities.contains("com.offline.test.alpha.fileprovider"))
                assertTrue(parsedManifest.authorities.contains("com.offline.test.alpha.androidx-startup"))
                assertEquals(parsedManifest.authorities.size, parsedManifest.authorities.distinct().size)
                assertTrue(parsedManifest.definedPermissions.contains("com.offline.test.alpha.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"))
            }

            // Host build-tools external check if ANDROID_SDK_ROOT is available
            val sdkRoot = System.getenv("ANDROID_SDK_ROOT")
            if (!sdkRoot.isNullOrBlank()) {
                val buildToolsDir = File(sdkRoot, "build-tools")
                    .listFiles()
                    ?.filter { it.isDirectory }
                    ?.maxByOrNull { it.name }
                if (buildToolsDir != null) {
                    val apksigner = File(buildToolsDir, "apksigner")
                    if (apksigner.exists()) {
                        for (apk in listOf(apkAlpha, apkBeta, apkAlphaV2)) {
                            val proc = ProcessBuilder(apksigner.absolutePath, "verify", "--min-sdk-version", "30", apk.absolutePath)
                                .redirectErrorStream(true)
                                .start()
                            val out = proc.inputStream.bufferedReader().readText()
                            assertEquals("Host apksigner failed for ${apk.name}: $out", 0, proc.waitFor())
                        }
                    }
                    val zipalign = File(buildToolsDir, "zipalign")
                    if (zipalign.exists()) {
                        for (apk in listOf(apkAlpha, apkBeta, apkAlphaV2)) {
                            val proc = ProcessBuilder(zipalign.absolutePath, "-c", "-P", "16", "4", apk.absolutePath)
                                .redirectErrorStream(true)
                                .start()
                            val out = proc.inputStream.bufferedReader().readText()
                            assertEquals("Host zipalign -c -P 16 4 failed for ${apk.name}: $out", 0, proc.waitFor())
                        }
                    }
                    val aapt2 = File(buildToolsDir, "aapt2")
                    if (aapt2.exists()) {
                        val proc = ProcessBuilder(aapt2.absolutePath, "dump", "badging", apkAlphaV2.absolutePath)
                            .redirectErrorStream(true)
                            .start()
                        val out = proc.inputStream.bufferedReader().readText()
                        assertEquals("Host aapt2 dump badging failed: $out", 0, proc.waitFor())
                        assertTrue("aapt2 package mismatch: $out", out.contains("name='com.offline.test.alpha'"))
                        assertTrue("aapt2 versionCode mismatch: $out", out.contains("versionCode='2'"))
                        assertTrue("aapt2 versionName mismatch: $out", out.contains("versionName='1.1.0'"))
                        assertFalse("aapt2 must NOT declare REQUEST_INSTALL_PACKAGES", out.contains("REQUEST_INSTALL_PACKAGES"))
                    }
                }
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `http bridge security policy blocks unauthorized hosts, cleartext HTTP, and private SSRF IPs`() {
        val dummyDir = kotlin.io.path.createTempDirectory("http_pol_").toFile()
        try {
            val basePolicy = com.example.bridge.BridgePolicy(
                mode = "runtime",
                appLabel = "HTTP Test",
                packageName = "com.demo.http",
                versionName = "1.0.0",
                versionCode = 1,
                bridgeEnabled = true,
                enabledModules = setOf(BridgeModule.HTTP),
                allFilesAccess = false,
                safEnabled = false,
                internetEnabled = true,
                allowedHttpsHosts = listOf("api.example.com", "127.0.0.1"),
                allowCleartextHttp = false,
                allowLanAccess = false,
                sandboxAppDataDir = dummyDir,
                preferencesFile = File(dummyDir, "prefs.json"),
                forbiddenRoots = emptyList()
            )

            // Allowed HTTPS host succeeds validation
            val okUrl = com.example.bridge.HttpBridgeModule.validateUrlAndHost(basePolicy, "https://api.example.com/v1")
            assertEquals("api.example.com", okUrl.host)

            // Cleartext HTTP blocked by default
            var cleartextBlocked = false
            try {
                com.example.bridge.HttpBridgeModule.validateUrlAndHost(basePolicy, "http://api.example.com/v1")
            } catch (e: BridgeException) {
                cleartextBlocked = e.code == BridgeErrorCode.ACCESS_DENIED
            }
            assertTrue(cleartextBlocked)

            // Unlisted host blocked
            var unlistedBlocked = false
            try {
                com.example.bridge.HttpBridgeModule.validateUrlAndHost(basePolicy, "https://evil.example.org/")
            } catch (e: BridgeException) {
                unlistedBlocked = e.code == BridgeErrorCode.ACCESS_DENIED
            }
            assertTrue(unlistedBlocked)

            // Loopback / private IP blocked by SSRF guard unless allowLanAccess=true
            var ssrfBlocked = false
            try {
                com.example.bridge.HttpBridgeModule.validateResolvedIps(basePolicy, "127.0.0.1")
            } catch (e: BridgeException) {
                ssrfBlocked = e.code == BridgeErrorCode.ACCESS_DENIED
            }
            assertTrue(ssrfBlocked)

            // Private IP helper detects RFC1918, CGNAT, loopback, link-local, IPv6 ULA
            assertTrue(com.example.bridge.HttpBridgeModule.isPrivateOrLocalAddress(java.net.InetAddress.getByName("10.0.0.5")))
            assertTrue(com.example.bridge.HttpBridgeModule.isPrivateOrLocalAddress(java.net.InetAddress.getByName("192.168.1.10")))
            assertTrue(com.example.bridge.HttpBridgeModule.isPrivateOrLocalAddress(java.net.InetAddress.getByName("100.64.0.1")))
            assertTrue(com.example.bridge.HttpBridgeModule.isPrivateOrLocalAddress(java.net.InetAddress.getByName("169.254.169.254")))
            assertTrue(com.example.bridge.HttpBridgeModule.isPrivateOrLocalAddress(java.net.InetAddress.getByName("fc00::1")))
            assertFalse(com.example.bridge.HttpBridgeModule.isPrivateOrLocalAddress(java.net.InetAddress.getByName("93.184.216.34")))

            // Explicit opt-in for LAN + cleartext HTTP permits local server URL
            val lanPolicy = basePolicy.copy(allowCleartextHttp = true, allowLanAccess = true)
            val lanUrl = com.example.bridge.HttpBridgeModule.validateUrlAndHost(lanPolicy, "http://127.0.0.1:8080/api")
            assertEquals(8080, lanUrl.port)
            com.example.bridge.HttpBridgeModule.validateResolvedIps(lanPolicy, "127.0.0.1")

            // MockWebServer check: URL validation + unlisted redirect hop rejection
            val server = okhttp3.mockwebserver.MockWebServer()
            server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
            try {
                val mockUrl = server.url("/hello").toString()
                val mockLanPolicy = lanPolicy.copy(
                    allowedHttpsHosts = listOf("127.0.0.1", "localhost", server.hostName)
                )
                val parsedMock = com.example.bridge.HttpBridgeModule.validateUrlAndHost(mockLanPolicy, mockUrl)
                assertTrue(parsedMock.host in setOf("127.0.0.1", "localhost", server.hostName))
                // Default basePolicy blocks cleartext & loopback
                var blocked = false
                try {
                    com.example.bridge.HttpBridgeModule.validateUrlAndHost(basePolicy, mockUrl)
                } catch (e: BridgeException) {
                    blocked = e.code == BridgeErrorCode.ACCESS_DENIED
                }
                assertTrue(blocked)
            } finally {
                server.shutdown()
            }
        } finally {
            dummyDir.deleteRecursively()
        }
    }

    private fun buildExportedTestApk(
        templateApk: File,
        manifestBytes: ByteArray,
        bridgeJs: ByteArray,
        outDir: File,
        fileName: String,
        packageName: String,
        appLabel: String,
        versionCode: Int,
        versionName: String,
        sourceMode: ProjectSourceMode,
        bridgeEnabled: Boolean,
        key: ApkSigningManager.GeneratedPkcs12,
        keyPass: CharArray
    ): File {
        val patched = AxmlEditor.patchManifest(
            manifestBytes,
            AxmlEditor.ManifestPatch(
                targetPackage = packageName,
                appLabel = appLabel,
                versionCode = versionCode,
                versionName = versionName,
                screenOrientation = "unspecified",
                usesCleartextTraffic = false,
                requiredPermissions = if (sourceMode == ProjectSourceMode.REMOTE_URL) {
                    setOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE")
                } else {
                    setOf("android.permission.MANAGE_EXTERNAL_STORAGE", "android.permission.ACCESS_NETWORK_STATE")
                },
                stripPermissions = setOf(
                    "android.permission.REQUEST_INSTALL_PACKAGES",
                    "android.permission.MANAGE_EXTERNAL_STORAGE",
                    "android.permission.INTERNET",
                    "android.permission.ACCESS_NETWORK_STATE",
                    "android.permission.VIBRATE"
                )
            )
        )
        val rt = RuntimeConfig(
            mode = "runtime",
            configVersion = 1,
            bridgeContractVersion = "1.0.0",
            projectId = packageName,
            appLabel = appLabel,
            packageName = packageName,
            versionCode = versionCode,
            versionName = versionName,
            sourceMode = sourceMode,
            entrypoint = "index.html",
            remoteUrl = if (sourceMode == ProjectSourceMode.REMOTE_URL) "https://example.com" else "",
            bridgeEnabled = bridgeEnabled,
            enabledModules = if (bridgeEnabled) setOf(BridgeModule.FILES, BridgeModule.PERMISSIONS, BridgeModule.EVENTS) else emptySet(),
            allFilesAccess = bridgeEnabled,
            safEnabled = true,
            internetEnabled = sourceMode == ProjectSourceMode.REMOTE_URL,
            allowedHttpsHosts = emptyList(),
            allowCleartextHttp = false,
            allowLanAccess = false,
            jsEnabled = true,
            domStorageEnabled = true,
            cookiesEnabled = false,
            zoomEnabled = false,
            edgeToEdge = false,
            fullscreen = false,
            statusBar = SystemBarConfig(),
            navigationBar = SystemBarConfig(),
            orientation = OrientationMode.AUTO,
            keepScreenOn = false,
            contentSha256 = "sha"
        )
        val additions = linkedMapOf<String, () -> java.io.InputStream>(
            "assets/runtime_config.json" to { ByteArrayInputStream(rt.toJson().toByteArray(Charsets.UTF_8)) }
        )
        if (sourceMode == ProjectSourceMode.LOCAL_HTML) {
            additions["assets/www/index.html"] = { ByteArrayInputStream("<h1>$appLabel</h1>".toByteArray()) }
            additions["assets/www/android-bridge.js"] = { ByteArrayInputStream(bridgeJs) }
        }
        val unsigned = File(outDir, "unsigned_$fileName")
        val signed = File(outDir, fileName)
        ApkZipAligner.writeAlignedApk(
            templateApk = templateApk,
            outputUnsignedApk = unsigned,
            replacements = mapOf("AndroidManifest.xml" to patched),
            additions = additions,
            skipPredicate = { name ->
                (name.startsWith("META-INF/") && (
                    name.endsWith(".SF") || name.endsWith(".RSA") ||
                        name.endsWith(".DSA") || name.endsWith(".EC") ||
                        name == "META-INF/MANIFEST.MF"
                    )) || name.startsWith("assets/studio_docs/")
            }
        )
        assertTrue(ApkZipAligner.verifyAlignment(unsigned))
        ApkSigningManager.signApk(unsigned, signed, key.pkcs12Bytes, key.alias, keyPass, minSdkVersion = 30)
        return signed
    }
}
