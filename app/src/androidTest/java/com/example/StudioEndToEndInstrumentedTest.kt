package com.example

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.bridge.BridgeDispatcher
import com.example.bridge.BridgeErrorCode
import com.example.bridge.BridgeException
import com.example.bridge.BridgeHostCallbacks
import com.example.bridge.BridgePolicy
import com.example.bridge.HttpBridgeModule
import com.example.bridge.InsetsSnapshot
import com.example.builder.ApkBuilderEngine
import com.example.builder.ApkSigningManager
import com.example.builder.AxmlEditor
import com.example.builder.BuildStage
import com.example.builder.KeyVaultManager
import com.example.builder.TemplatePreflight
import com.example.model.BridgeModule
import com.example.model.OrientationMode
import com.example.model.ProjectBuildConfig
import com.example.model.ProjectSourceMode
import com.example.model.RuntimeConfig
import com.example.model.StudioProject
import com.example.model.SystemBarConfig
import com.example.runtime.RuntimeWebHostConfig
import com.example.runtime.RuntimeWebViewHost
import com.example.ui.theme.HtmlApkStudioTheme
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class StudioEndToEndInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun studioUiBuildsVerifiedApkAndExportsStandaloneAlphaBetaUpdateAndRemoteApks() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        // 1. Verify Studio home & navigate to APK tab and run a real Compose-driven build
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("HTML APK Studio").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("nav_apk").performClick()
        composeRule.waitUntil(timeoutMillis = 15_000) {
            composeRule.onAllNodesWithText("Sestavit a podepsat APK offline").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("apk_build_button").performClick()
        composeRule.waitUntil(timeoutMillis = 120_000) {
            composeRule.onAllNodesWithText("OVĚŘENO").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Instalovat").assertIsDisplayed()
        composeRule.onNodeWithText("Export SAF").assertIsDisplayed()

        // 2. Also build deterministic E2E APKs (Alpha v1, Alpha v2, Beta v1, Remote URL) into external ci_e2e_apks dir
        // so the GitHub Actions adb step can pull, apksigner/aapt2 verify, install, upgrade, and verify independence.
        val preflight = TemplatePreflight.inspectActiveTemplate(context)
        assertTrue("Preflight must be ready: ${preflight.issues}", preflight.isReady)
        assertFalse("Default APK install must not be flagged as split", preflight.isSplitInstall)

        val vault = KeyVaultManager(context)
        val builder = ApkBuilderEngine(context, vault)
        val keyA = vault.generateProjectKey("E2E Alpha Key", "Alpha Corp", algorithm = ApkSigningManager.KeyAlgorithm.RSA_2048)
        val keyB = vault.generateProjectKey("E2E Beta Key", "Beta Corp", algorithm = ApkSigningManager.KeyAlgorithm.ECDSA_P256)

        val exportDir = File(context.getExternalFilesDir(null), "ci_e2e_apks").apply {
            deleteRecursively()
            mkdirs()
        }
        val workspaceRoot = File(context.cacheDir, "ci_projects_${UUID.randomUUID()}").apply { mkdirs() }

        try {
            // Alpha v1
            val alphaDirV1 = File(workspaceRoot, "alpha_v1").apply { mkdirs() }
            File(alphaDirV1, "index.html").writeText(
                """
                <!doctype html><html lang="cs"><head><meta charset="utf-8"><title>Alpha v1</title></head>
                <body>
                <h1 id="status">BOOTING</h1>
                <script>
                (async () => {
                  const info = await AndroidBridge.ready();
                  await AndroidBridge.preferences.set('persisted_key', 'v1_preserved');
                  localStorage.setItem('ls_key', 'alpha_v1');
                  const app = await AndroidBridge.device.getAppInfo();
                  const msg = 'E2E_ALPHA_V1_OK pkg=' + app.packageName + ' vc=' + app.versionCode + ' api=' + info.apiVersion;
                  document.getElementById('status').textContent = msg;
                  console.info(msg);
                })().catch(e => console.error('ALPHA_ERR:' + e.code + ':' + e.message));
                </script>
                </body></html>
                """.trimIndent()
            )
            val projAlphaV1 = StudioProject(
                id = "e2e_alpha",
                name = "Alpha E2E",
                updatedAtEpochMs = System.currentTimeMillis(),
                config = ProjectBuildConfig(
                    appLabel = "Alpha App",
                    packageName = "com.e2e.alpha",
                    versionCode = 1,
                    versionName = "1.0.0",
                    bridgeEnabled = true,
                    enabledModules = setOf(
                        BridgeModule.FILES,
                        BridgeModule.PERMISSIONS,
                        BridgeModule.EVENTS,
                        BridgeModule.PREFERENCES,
                        BridgeModule.DEVICE
                    ),
                    signingKeyId = keyA.id
                )
            )
            val resAlphaV1 = runBlocking { builder.buildApk(projAlphaV1, alphaDirV1).last() }
            assertEquals(BuildStage.COMPLETED, resAlphaV1.stage)
            val alphaV1Out = File(exportDir, "alpha-v1.apk")
            File(resAlphaV1.artifact!!.apkPath!!).copyTo(alphaV1Out, overwrite = true)

            // Alpha v2 (same package & same Key A, verifies persistence of preferences + localStorage across adb install -r)
            val alphaDirV2 = File(workspaceRoot, "alpha_v2").apply { mkdirs() }
            File(alphaDirV2, "index.html").writeText(
                """
                <!doctype html><html lang="cs"><head><meta charset="utf-8"><title>Alpha v2</title></head>
                <body>
                <h1 id="status">BOOTING_V2</h1>
                <script>
                (async () => {
                  await AndroidBridge.ready();
                  const pref = await AndroidBridge.preferences.get('persisted_key');
                  const ls = localStorage.getItem('ls_key');
                  const app = await AndroidBridge.device.getAppInfo();
                  const ok = (pref === 'v1_preserved' && ls === 'alpha_v1' && app.versionCode === 2);
                  const msg = (ok ? 'E2E_ALPHA_V2_UPGRADE_OK' : 'E2E_ALPHA_V2_FAIL') + ' pref=' + pref + ' ls=' + ls + ' vc=' + app.versionCode;
                  document.getElementById('status').textContent = msg;
                  console.info(msg);
                })().catch(e => console.error('ALPHA_V2_ERR:' + e.code + ':' + e.message));
                </script>
                </body></html>
                """.trimIndent()
            )
            val projAlphaV2 = projAlphaV1.copy(
                config = projAlphaV1.config.copy(versionCode = 2, versionName = "2.0.0")
            )
            val resAlphaV2 = runBlocking {
                builder.buildApk(projAlphaV2, alphaDirV2, existingArtifacts = listOf(resAlphaV1.artifact)).last()
            }
            assertEquals(BuildStage.COMPLETED, resAlphaV2.stage)
            val alphaV2Out = File(exportDir, "alpha-v2.apk")
            File(resAlphaV2.artifact!!.apkPath!!).copyTo(alphaV2Out, overwrite = true)

            // Beta v1 (different package, ECDSA Key B)
            val betaDir = File(workspaceRoot, "beta_v1").apply { mkdirs() }
            File(betaDir, "index.html").writeText(
                """
                <!doctype html><html lang="cs"><head><meta charset="utf-8"><title>Beta v1</title></head>
                <body>
                <h1 id="status">BETA</h1>
                <script>
                (async () => {
                  await AndroidBridge.ready();
                  const app = await AndroidBridge.device.getAppInfo();
                  const prefMissing = await AndroidBridge.preferences.has('persisted_key');
                  const msg = (!prefMissing && app.packageName === 'com.e2e.beta') ? 'E2E_BETA_OK' : 'E2E_BETA_FAIL';
                  console.info(msg + ' pkg=' + app.packageName);
                })();
                </script>
                </body></html>
                """.trimIndent()
            )
            val projBeta = StudioProject(
                id = "e2e_beta",
                name = "Beta E2E",
                updatedAtEpochMs = System.currentTimeMillis(),
                config = ProjectBuildConfig(
                    appLabel = "Beta App",
                    packageName = "com.e2e.beta",
                    versionCode = 1,
                    versionName = "1.0.0",
                    bridgeEnabled = true,
                    enabledModules = setOf(BridgeModule.DEVICE, BridgeModule.PREFERENCES),
                    signingKeyId = keyB.id
                )
            )
            val resBeta = runBlocking { builder.buildApk(projBeta, betaDir).last() }
            assertEquals(BuildStage.COMPLETED, resBeta.stage)
            val betaOut = File(exportDir, "beta-v1.apk")
            File(resBeta.artifact!!.apkPath!!).copyTo(betaOut, overwrite = true)

            // Remote URL APK (ZERO Bridge)
            val projRemote = StudioProject(
                id = "e2e_remote",
                name = "Remote URL E2E",
                updatedAtEpochMs = System.currentTimeMillis(),
                config = ProjectBuildConfig(
                    appLabel = "Remote Web",
                    packageName = "com.e2e.remote",
                    versionCode = 1,
                    versionName = "1.0.0",
                    sourceMode = ProjectSourceMode.REMOTE_URL,
                    remoteUrl = "https://example.com",
                    bridgeEnabled = false,
                    enabledModules = emptySet(),
                    internetEnabled = true,
                    signingKeyId = keyB.id
                )
            )
            val resRemote = runBlocking { builder.buildApk(projRemote, File(workspaceRoot, "unused")).last() }
            assertEquals(BuildStage.COMPLETED, resRemote.stage)
            val remoteOut = File(exportDir, "remote-url.apk")
            File(resRemote.artifact!!.apkPath!!).copyTo(remoteOut, overwrite = true)

            // Verify PackageManager & Zip invariants on generated APKs
            val pm = context.packageManager
            val pAlpha1 = pm.getPackageArchiveInfo(alphaV1Out.absolutePath, PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES)
            val pBeta = pm.getPackageArchiveInfo(betaOut.absolutePath, PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES)
            assertNotNull(pAlpha1)
            assertNotNull(pBeta)
            assertEquals("com.e2e.alpha", pAlpha1!!.packageName)
            assertEquals("com.e2e.beta", pBeta!!.packageName)
            assertNotEquals(resAlphaV1.artifact.signerSha256, resBeta.artifact.signerSha256)
            assertEquals(resAlphaV1.artifact.signerSha256, resAlphaV2.artifact.signerSha256)

            ZipFile(remoteOut).use { zf ->
                val manifest = AxmlEditor.inspect(zf.getInputStream(zf.getEntry("AndroidManifest.xml")).use { it.readBytes() })
                assertEquals("com.e2e.remote", manifest.packageName)
                assertFalse(manifest.permissions.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
                assertTrue(manifest.permissions.contains("android.permission.INTERNET"))
                val rt = RuntimeConfig.parseStrict(zf.getInputStream(zf.getEntry("assets/runtime_config.json")).use { it.readBytes().decodeToString() }).getOrThrow()
                assertFalse(rt.bridgeEnabled)
                assertEquals(ProjectSourceMode.REMOTE_URL, rt.sourceMode)
            }
        } finally {
            workspaceRoot.deleteRecursively()
        }
    }

    @Test
    fun bridgeDispatcherExecutesRealFilesCrudZipSlipProtectionClipboardPrefsAndHaptics() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sandboxDir = File(context.cacheDir, "bridge_test_data_${UUID.randomUUID()}").apply { mkdirs() }
        val vaultDir = File(context.noBackupFilesDir, "keystore_vault").apply { mkdirs() }
        val prefsFile = File(context.cacheDir, "bridge_test_prefs_${UUID.randomUUID()}.json")

        val policy = BridgePolicy(
            mode = "runtime",
            appLabel = "Bridge E2E",
            packageName = "com.e2e.bridgetest",
            versionName = "1.0.0",
            versionCode = 1,
            bridgeEnabled = true,
            enabledModules = BridgeModule.entries.toSet(),
            allFilesAccess = false,
            safEnabled = true,
            internetEnabled = false,
            allowedHttpsHosts = emptyList(),
            allowCleartextHttp = false,
            allowLanAccess = false,
            sandboxAppDataDir = sandboxDir,
            preferencesFile = prefsFile,
            forbiddenRoots = listOf(vaultDir, File(context.filesDir, "studio_store"))
        )

        val stubHost = object : BridgeHostCallbacks {
            override suspend fun launchFilePicker(mimeTypes: List<String>, multiple: Boolean, persist: Boolean): List<Uri> = emptyList()
            override suspend fun launchDirectoryPicker(persist: Boolean): Uri? = null
            override suspend fun requestAllFilesPermission(): Boolean = false
            override fun openAppSettings(): Boolean = true
            override fun openExternalFile(uri: Uri, mimeType: String?): Boolean = true
            override fun shareFiles(uris: List<Uri>): Boolean = true
            override fun shareText(text: String, title: String?): Boolean = true
            override suspend fun showAlert(title: String?, message: String, button: String): Boolean = true
            override suspend fun showConfirm(title: String?, message: String, positive: String, negative: String): Boolean = true
            override suspend fun showPrompt(title: String?, message: String, defaultValue: String, positive: String, negative: String): String? = defaultValue
            override suspend fun confirmDelete(targetName: String, recursive: Boolean): Boolean = true
            override suspend fun confirmOverwrite(targetName: String): Boolean = true
            override suspend fun confirmUpload(host: String, fileName: String, sizeBytes: Long): Boolean = true
            override fun updateStatusBar(visible: Boolean?, colorHex: String?, darkIcons: Boolean?) {}
            override fun updateNavigationBar(visible: Boolean?, colorHex: String?, darkIcons: Boolean?) {}
            override fun setFullscreen(enabled: Boolean) {}
            override fun setEdgeToEdge(enabled: Boolean) {}
            override fun getInsets(): InsetsSnapshot = InsetsSnapshot(0, 0, 0, 0, 0, false)
            override fun setOrientation(mode: OrientationMode) {}
            override fun setBrightness(value: Float?) {}
            override fun keepAwake(enabled: Boolean) {}
            override fun setBackHandlerEnabled(enabled: Boolean) {}
            override fun performDefaultBack() {}
            override fun exitApp() {}
            override fun registerContentMedia(token: String, ref: String, mimeType: String, sizeBytes: Long?) {}
            override fun revokeContentMedia(token: String): Boolean = true
        }

        val dispatcher = BridgeDispatcher(
            context = context,
            policy = policy,
            host = stubHost,
            isForegroundFocused = { true },
            emitEvent = { _, _ -> }
        )

        try {
            runBlocking {
                // Before handshake -> NOT_READY
                val notReadyResp = dispatcher.dispatchRaw("""{"id":"0","method":"device.getInfo","args":[]}""")
                assertFalse(notReadyResp.getBoolean("ok"))
                assertEquals("NOT_READY", notReadyResp.getJSONObject("error").getString("code"))

                // Handshake
                val hsResp = dispatcher.dispatchRaw("""{"id":"1","method":"bridge.handshake","args":[]}""")
                assertTrue(hsResp.getBoolean("ok"))
                assertEquals("1.0.0", hsResp.getJSONObject("result").getString("apiVersion"))

                // Real files CRUD + pagination + search + same-dir overwrite move guard
                val rootRef = dispatcher.files.getRoots().getJSONObject(0).getString("ref")
                val folderA = dispatcher.files.mkdir(rootRef, "folderA").getString("ref")
                val folderB = dispatcher.files.mkdir(rootRef, "folderB").getString("ref")

                val created = dispatcher.files.createFile(folderA, "hello.txt", "text/plain")
                val fileRef = created.getString("ref")
                dispatcher.files.writeText(fileRef, "Ahoj světe")
                dispatcher.files.append(fileRef, "!")
                assertEquals("Ahoj světe!", dispatcher.files.readText(fileRef, null))

                // Binary read/write
                dispatcher.files.createFile(folderA, "bin.dat", null).getString("ref").let { binRef ->
                    dispatcher.files.writeBytes(binRef, "AQIDBA==", null)
                    val readRes = dispatcher.files.readBytes(binRef, 1L, 2)
                    assertEquals(2, readRes.getInt("bytesRead"))
                    assertEquals("AgM=", readRes.getString("base64"))
                }

                // Create extra files for paginated list
                dispatcher.files.createFile(folderA, "z1.txt", "text/plain")
                dispatcher.files.createFile(folderA, "z2.txt", "text/plain")
                val page1 = dispatcher.files.list(folderA, JSONObject().put("limit", 2))
                assertEquals(2, page1.getJSONArray("items").length())
                assertFalse(page1.isNull("nextCursor"))
                val page2 = dispatcher.files.list(folderA, JSONObject().put("limit", 2).put("cursor", page1.getString("nextCursor")))
                assertEquals(2, page2.getJSONArray("items").length())
                assertTrue(page2.isNull("nextCursor"))

                // Search
                val searchRes = dispatcher.files.search(rootRef, "hello", null)
                assertEquals(1, searchRes.getJSONArray("items").length())

                // Regression check: move into same directory with conflict="overwrite" must NOT delete the file
                val selfMove = dispatcher.files.move(fileRef, folderA, JSONObject().put("conflict", "overwrite"))
                assertTrue(dispatcher.files.exists(selfMove.getString("ref")))
                assertEquals("Ahoj světe!", dispatcher.files.readText(selfMove.getString("ref"), null))

                // Copy -> Move -> Rename
                val copied = dispatcher.files.copy(fileRef, folderB, JSONObject().put("conflict", "error"))
                assertTrue(dispatcher.files.exists(copied.getString("ref")))
                val renamed = dispatcher.files.rename(copied.getString("ref"), "renamed.txt", null)
                assertEquals("renamed.txt", renamed.getString("name"))

                // Zip & Unzip
                val zipRes = dispatcher.files.zip(JSONArray().put(folderA), folderB, "archive.zip", null)
                val zipRef = zipRes.getString("ref")
                assertTrue(dispatcher.files.exists(zipRef))
                val unzipRes = dispatcher.files.unzip(zipRef, folderB, null)
                assertTrue(dispatcher.files.exists(unzipRes.getString("ref") + "/folderA/hello.txt"))

                // Zip Slip archive must be blocked with ACCESS_DENIED
                val maliciousZip = File(folderB, "evil.zip")
                ZipOutputStream(maliciousZip.outputStream()).use { zos ->
                    zos.putNextEntry(ZipEntry("../../escaped.txt"))
                    zos.write("pwned".toByteArray())
                    zos.closeEntry()
                }
                var zipSlipBlocked = false
                try {
                    dispatcher.files.unzip(maliciousZip.canonicalPath, folderB, null)
                } catch (e: BridgeException) {
                    zipSlipBlocked = e.code == BridgeErrorCode.ACCESS_DENIED
                }
                assertTrue("Zip Slip must be rejected", zipSlipBlocked)

                // Protected vault path must be blocked with ACCESS_DENIED
                var vaultBlocked = false
                try {
                    dispatcher.files.list(vaultDir.canonicalPath, null)
                } catch (e: BridgeException) {
                    vaultBlocked = e.code == BridgeErrorCode.ACCESS_DENIED
                }
                assertTrue("Protected keystore vault must be rejected", vaultBlocked)

                // getContentUrl allows .txt (non-executable) and blocks .html (executable XSS risk)
                val txtUrl = dispatcher.files.getContentUrl(fileRef)
                assertTrue(txtUrl.startsWith("https://appassets.androidplatform.net/__bridge_media__/"))
                assertTrue(dispatcher.files.revokeContentUrl(txtUrl))
                assertFalse(dispatcher.files.revokeContentUrl(txtUrl))

                val htmlRef = dispatcher.files.createFile(folderA, "trap.html", "text/html").getString("ref")
                var htmlUrlBlocked = false
                try {
                    dispatcher.files.getContentUrl(htmlRef)
                } catch (e: BridgeException) {
                    htmlUrlBlocked = e.code == BridgeErrorCode.ACCESS_DENIED
                }
                assertTrue("HTML content URL must be denied", htmlUrlBlocked)

                // Preferences
                dispatcher.preferences.set("k", "val")
                assertEquals("val", dispatcher.preferences.get("k"))
                assertTrue(dispatcher.preferences.has("k"))
                assertTrue(dispatcher.preferences.remove("k"))

                // Clipboard on Main thread
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    dispatcher.clipboard.writeText("StudioClipboard123")
                    assertTrue(dispatcher.clipboard.hasText())
                    assertEquals("StudioClipboard123", dispatcher.clipboard.readText())
                    dispatcher.clipboard.clear()
                }

                // Haptics API contract check (hardware motor varies by emulator)
                val supported = dispatcher.haptics.isSupported()
                if (supported) {
                    assertTrue(dispatcher.haptics.vibrate(25))
                } else {
                    var notSup = false
                    try {
                        dispatcher.haptics.vibrate(25)
                    } catch (e: BridgeException) {
                        notSup = e.code == BridgeErrorCode.NOT_SUPPORTED
                    }
                    assertTrue(notSup)
                }

                // Device info & capabilities
                val caps = dispatcher.device.getCapabilities()
                assertEquals("1.0.0", caps.getString("apiVersion"))
                assertTrue(dispatcher.device.getMemory().getLong("totalBytes") > 0L)
                assertTrue(dispatcher.device.getStorage().getLong("totalBytes") > 0L)
            }
        } finally {
            sandboxDir.deleteRecursively()
            prefsFile.delete()
        }
    }

    @Test
    fun httpBridgeModuleTestsMockWebServerAllowlistAndSsrfRedirectProtection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sandboxDir = File(context.cacheDir, "http_e2e_${UUID.randomUUID()}").apply { mkdirs() }
        val prefsFile = File(context.cacheDir, "http_e2e_prefs_${UUID.randomUUID()}.json")

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/json" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody("""{"ok":true,"msg":"hello_android"}""")
                    "/echo" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/json")
                        .setBody(request.body.readUtf8())
                    "/file.bin" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("BINARY_PAYLOAD_123456")
                    "/redirect-evil" -> MockResponse()
                        .setResponseCode(302)
                        .addHeader("Location", "https://unauthorized.invalid/secret")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)

        try {
            val hostStub = object : BridgeHostCallbacks {
                override suspend fun launchFilePicker(mimeTypes: List<String>, multiple: Boolean, persist: Boolean) = emptyList<Uri>()
                override suspend fun launchDirectoryPicker(persist: Boolean): Uri? = null
                override suspend fun requestAllFilesPermission(): Boolean = false
                override fun openAppSettings() = false
                override fun openExternalFile(uri: Uri, mimeType: String?) = false
                override fun shareFiles(uris: List<Uri>) = false
                override fun shareText(text: String, title: String?) = false
                override suspend fun showAlert(title: String?, message: String, button: String) = true
                override suspend fun showConfirm(title: String?, message: String, positive: String, negative: String) = true
                override suspend fun showPrompt(title: String?, message: String, defaultValue: String, positive: String, negative: String): String? = null
                override suspend fun confirmDelete(targetName: String, recursive: Boolean) = true
                override suspend fun confirmOverwrite(targetName: String) = true
                override suspend fun confirmUpload(host: String, fileName: String, sizeBytes: Long) = true
                override fun updateStatusBar(visible: Boolean?, colorHex: String?, darkIcons: Boolean?) {}
                override fun updateNavigationBar(visible: Boolean?, colorHex: String?, darkIcons: Boolean?) {}
                override fun setFullscreen(enabled: Boolean) {}
                override fun setEdgeToEdge(enabled: Boolean) {}
                override fun getInsets() = InsetsSnapshot(0, 0, 0, 0, 0, false)
                override fun setOrientation(mode: OrientationMode) {}
                override fun setBrightness(value: Float?) {}
                override fun keepAwake(enabled: Boolean) {}
                override fun setBackHandlerEnabled(enabled: Boolean) {}
                override fun performDefaultBack() {}
                override fun exitApp() {}
                override fun registerContentMedia(token: String, ref: String, mimeType: String, sizeBytes: Long?) {}
                override fun revokeContentMedia(token: String) = true
            }

            // 1. Strict policy: loopback/LAN SSRF blocked even if host is listed
            val strictPolicy = BridgePolicy(
                mode = "runtime",
                appLabel = "Strict HTTP",
                packageName = "com.e2e.http.strict",
                versionName = "1.0.0",
                versionCode = 1,
                bridgeEnabled = true,
                enabledModules = setOf(BridgeModule.HTTP, BridgeModule.FILES),
                allFilesAccess = false,
                safEnabled = false,
                internetEnabled = true,
                allowedHttpsHosts = listOf("127.0.0.1", "localhost", server.hostName).distinct(),
                allowCleartextHttp = true,
                allowLanAccess = false,
                sandboxAppDataDir = sandboxDir,
                preferencesFile = prefsFile,
                forbiddenRoots = emptyList()
            )
            val strictDispatcher = BridgeDispatcher(context, strictPolicy, hostStub, { true }, { _, _ -> })
            runBlocking {
                var ssrfBlocked = false
                try {
                    strictDispatcher.http.request("GET", server.url("/json").toString(), null)
                } catch (e: BridgeException) {
                    ssrfBlocked = e.code == BridgeErrorCode.ACCESS_DENIED
                }
                assertTrue("127.0.0.1 must be blocked without allowLanAccess", ssrfBlocked)
            }

            // 2. Explicit LAN + Cleartext opt-in: GET, POST, download, and redirect protection work
            val lanPolicy = strictPolicy.copy(allowLanAccess = true)
            val lanDispatcher = BridgeDispatcher(context, lanPolicy, hostStub, { true }, { _, _ -> })
            runBlocking {
                val getRes = lanDispatcher.http.request(
                    "GET",
                    server.url("/json").toString(),
                    JSONObject().put("responseType", "json")
                )
                assertEquals(200, getRes.getInt("status"))
                assertEquals("hello_android", getRes.getJSONObject("data").getString("msg"))

                val postRes = lanDispatcher.http.request(
                    "POST",
                    server.url("/echo").toString(),
                    JSONObject()
                        .put("responseType", "json")
                        .put("body", JSONObject().put("type", "json").put("data", JSONObject().put("k", 42)))
                )
                assertEquals(42, postRes.getJSONObject("data").getInt("k"))

                val dlRes = lanDispatcher.http.download(
                    server.url("/file.bin").toString(),
                    sandboxDir.canonicalPath,
                    "downloaded.bin",
                    null
                )
                assertEquals(21L, dlRes.getLong("bytes"))
                assertEquals("BINARY_PAYLOAD_123456", File(dlRes.getString("ref")).readText())

                // Redirect to unlisted external host must fail on redirect hop
                var redirectBlocked = false
                try {
                    lanDispatcher.http.request("GET", server.url("/redirect-evil").toString(), null)
                } catch (e: BridgeException) {
                    redirectBlocked = e.code == BridgeErrorCode.ACCESS_DENIED
                }
                assertTrue("Redirect to non-allowlisted host must fail", redirectBlocked)
            }
        } finally {
            server.shutdown()
            sandboxDir.deleteRecursively()
            prefsFile.delete()
        }
    }

    @Test
    fun remoteUrlModeHasZeroBridgeInRealWebView() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("<!doctype html><html><body><h1 id='h'>RemoteOK</h1></body></html>")
        )
        server.start(InetAddress.getByName("127.0.0.1"), 0)

        val remoteHostCfg = RuntimeWebHostConfig(
            policy = BridgePolicy(
                mode = "runtime",
                appLabel = "Remote URL Test",
                packageName = "com.e2e.remote",
                versionName = "1.0.0",
                versionCode = 1,
                bridgeEnabled = false,
                enabledModules = emptySet(),
                allFilesAccess = false,
                safEnabled = false,
                internetEnabled = true,
                allowedHttpsHosts = emptyList(),
                allowCleartextHttp = true,
                allowLanAccess = false,
                sandboxAppDataDir = context.cacheDir,
                preferencesFile = File(context.cacheDir, "unused_remote_prefs.json"),
                forbiddenRoots = emptyList()
            ),
            sourceMode = ProjectSourceMode.REMOTE_URL,
            entrypoint = "index.html",
            remoteUrl = server.url("/").toString(),
            jsEnabled = true,
            domStorageEnabled = true,
            cookiesEnabled = false,
            zoomEnabled = false,
            initialEdgeToEdge = false,
            initialFullscreen = false,
            initialStatusBar = SystemBarConfig(),
            initialNavigationBar = SystemBarConfig(),
            initialOrientation = OrientationMode.AUTO,
            initialKeepScreenOn = false,
            localAssetsSubdir = null,
            localDirectoryRoot = null
        )

        val latch = CountDownLatch(1)
        val probeResult = AtomicReference<String>("")

        try {
            composeRule.activityRule.scenario.onActivity { activity ->
                activity.setContent {
                    HtmlApkStudioTheme {
                        RuntimeWebViewHost(config = remoteHostCfg, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            composeRule.waitForIdle()

            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline && latch.count > 0) {
                composeRule.activityRule.scenario.onActivity { activity ->
                    val wv = findWebView(activity.window.decorView)
                    wv?.evaluateJavascript(
                        "(function(){ var h=document.getElementById('h'); if(!h) return ''; return JSON.stringify({hasBridge: typeof window.AndroidBridge !== 'undefined', hasTransport: typeof window.__androidBridgeTransport !== 'undefined', title: h.textContent}); })()"
                    ) { res ->
                        val clean = runCatching { JSONArray("[$res]").getString(0) }.getOrDefault("")
                        if (clean.startsWith("{")) {
                            probeResult.set(clean)
                            latch.countDown()
                        }
                    }
                }
                if (latch.count > 0) Thread.sleep(250)
            }
            assertTrue("Timed out waiting for Remote WebView JS evaluation", latch.await(1, TimeUnit.SECONDS))
            val json = JSONObject(probeResult.get())
            assertEquals("RemoteOK", json.getString("title"))
            assertFalse("Remote URL WebView must NOT expose AndroidBridge", json.getBoolean("hasBridge"))
            assertFalse("Remote URL WebView must NOT expose __androidBridgeTransport", json.getBoolean("hasTransport"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun runtimeWebViewHostExecutesAndroidBridgeEndToEndInRealChromium() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val wwwDir = File(context.cacheDir, "wv_e2e_www_${UUID.randomUUID()}").apply { mkdirs() }
        val sandboxDir = File(context.cacheDir, "wv_e2e_sandbox_${UUID.randomUUID()}").apply { mkdirs() }
        val prefsFile = File(context.cacheDir, "wv_e2e_prefs_${UUID.randomUUID()}.json")

        File(wwwDir, "index.html").writeText(
            """
            <!doctype html><html><head><meta charset="utf-8"><title>WV Test</title></head>
            <body>
            <div id="out">WAIT</div>
            <script>
            window.__runBridgeSelfTest = async () => {
              try {
                const hs = await AndroidBridge.ready();
                const roots = await AndroidBridge.files.getRoots();
                const d = await AndroidBridge.files.mkdir(roots[0].ref, 'wvdir');
                const f = await AndroidBridge.files.createFile(d.ref, 'note.txt', 'text/plain');
                await AndroidBridge.files.writeText(f.ref, 'BridgeRealWebView');
                const readBack = await AndroidBridge.files.readText(f.ref);
                await AndroidBridge.preferences.set('wv_ok', 123);
                const prefBack = await AndroidBridge.preferences.get('wv_ok');
                const res = JSON.stringify({ api: hs.apiVersion, text: readBack, pref: prefBack });
                document.getElementById('out').textContent = res;
                return res;
              } catch (e) {
                const err = JSON.stringify({ error: e.code || 'ERR', msg: e.message });
                document.getElementById('out').textContent = err;
                return err;
              }
            };
            </script>
            </body></html>
            """.trimIndent()
        )

        val hostCfg = RuntimeWebHostConfig(
            policy = BridgePolicy(
                mode = "runtime",
                appLabel = "WV E2E",
                packageName = "com.e2e.wv",
                versionName = "1.0.0",
                versionCode = 1,
                bridgeEnabled = true,
                enabledModules = setOf(
                    BridgeModule.FILES,
                    BridgeModule.PERMISSIONS,
                    BridgeModule.PREFERENCES,
                    BridgeModule.EVENTS,
                    BridgeModule.SYSTEM_UI
                ),
                allFilesAccess = false,
                safEnabled = false,
                internetEnabled = false,
                allowedHttpsHosts = emptyList(),
                allowCleartextHttp = false,
                allowLanAccess = false,
                sandboxAppDataDir = sandboxDir,
                preferencesFile = prefsFile,
                forbiddenRoots = listOf(File(context.noBackupFilesDir, "keystore_vault"))
            ),
            sourceMode = ProjectSourceMode.LOCAL_HTML,
            entrypoint = "index.html",
            remoteUrl = "",
            jsEnabled = true,
            domStorageEnabled = true,
            cookiesEnabled = false,
            zoomEnabled = false,
            initialEdgeToEdge = false,
            initialFullscreen = false,
            initialStatusBar = SystemBarConfig(),
            initialNavigationBar = SystemBarConfig(),
            initialOrientation = OrientationMode.AUTO,
            initialKeepScreenOn = false,
            localAssetsSubdir = null,
            localDirectoryRoot = wwwDir
        )

        try {
            composeRule.activityRule.scenario.onActivity { activity ->
                activity.setContent {
                    HtmlApkStudioTheme {
                        RuntimeWebViewHost(config = hostCfg, modifier = Modifier.fillMaxSize())
                    }
                }
            }

            // Wait for WebView DOM to initialize and execute __runBridgeSelfTest via console or DOM
            // Re-run via main-thread View hierarchy lookup for the mounted WebView
            val resultLatch = CountDownLatch(1)
            val resultJson = AtomicReference<String>("")

            composeRule.waitForIdle()
            Thread.sleep(1500)

            composeRule.activityRule.scenario.onActivity { activity ->
                val webView = findWebView(activity.window.decorView)
                assertNotNull("Mounted WebView must exist in RuntimeWebViewHost", webView)
                webView!!.evaluateJavascript("window.__runBridgeSelfTest()") { }
            }

            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline && resultLatch.count > 0) {
                composeRule.activityRule.scenario.onActivity { activity ->
                    val webView = findWebView(activity.window.decorView)
                    webView?.evaluateJavascript("document.getElementById('out') ? document.getElementById('out').textContent : ''") { raw ->
                        val clean = runCatching { JSONArray("[$raw]").getString(0) }.getOrDefault("")
                        if (clean.startsWith("{")) {
                            resultJson.set(clean)
                            resultLatch.countDown()
                        }
                    }
                }
                if (resultLatch.count > 0) Thread.sleep(250)
            }

            assertTrue("Timed out waiting for WebView AndroidBridge async RPC result", resultLatch.await(1, TimeUnit.SECONDS))
            val parsed = JSONObject(resultJson.get())
            assertFalse("Bridge self-test returned error: $parsed", parsed.has("error"))
            assertEquals("1.0.0", parsed.getString("api"))
            assertEquals("BridgeRealWebView", parsed.getString("text"))
            assertEquals(123, parsed.getInt("pref"))
        } finally {
            wwwDir.deleteRecursively()
            sandboxDir.deleteRecursively()
            prefsFile.delete()
        }
    }

    private fun findWebView(root: android.view.View): WebView? {
        if (root is WebView) return root
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                findWebView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}
