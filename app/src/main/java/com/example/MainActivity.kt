package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.bridge.BridgePolicy
import com.example.model.RuntimeConfig
import com.example.model.ThemePreference
import com.example.runtime.BootstrapMode
import com.example.runtime.RuntimeConfigLoader
import com.example.runtime.RuntimeWebHostConfig
import com.example.runtime.RuntimeWebViewHost
import com.example.ui.StudioApp
import com.example.ui.StudioViewModel
import com.example.ui.theme.HtmlApkStudioTheme
import java.io.File

/**
 * Single Activity entry point supporting two strictly isolated modes:
 * 1) Runtime mode (when immutable assets/runtime_config.json is packaged in the APK)
 *    - Fail-closed if runtime_config.json is invalid (never falls back to Studio).
 *    - Displays pure HTML/WebView with real Android system bars/insets and ZERO Studio UI or keys.
 * 2) Studio mode (when assets/runtime_config.json is absent).
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val bootstrapMode = RuntimeConfigLoader.resolveBootstrapMode(applicationContext)

        setContent {
            when (bootstrapMode) {
                is BootstrapMode.FatalError -> {
                    HtmlApkStudioTheme(themePreference = ThemePreference.SYSTEM, dynamicColor = true) {
                        RuntimeFatalScreen(
                            message = bootstrapMode.message,
                            onClose = { finish() }
                        )
                    }
                }

                is BootstrapMode.Runtime -> {
                    HtmlApkStudioTheme(themePreference = ThemePreference.SYSTEM, dynamicColor = true) {
                        StandaloneRuntimeHost(
                            config = bootstrapMode.config,
                            onExit = { finish() }
                        )
                    }
                }

                is BootstrapMode.Studio -> {
                    val vm: StudioViewModel = viewModel()
                    val settings by vm.settings.collectAsStateWithLifecycle()
                    HtmlApkStudioTheme(
                        themePreference = settings.themePreference,
                        dynamicColor = settings.dynamicColors
                    ) {
                        StudioApp(viewModel = vm)
                    }
                }
            }
        }
    }

    @Composable
    private fun StandaloneRuntimeHost(
        config: RuntimeConfig,
        onExit: () -> Unit
    ) {
        val sandboxDir = File(filesDir, "runtime_app_data").apply { mkdirs() }
        val prefsFile = File(filesDir, "runtime_prefs.json")
        val hostConfig = RuntimeWebHostConfig(
            policy = BridgePolicy(
                mode = "runtime",
                appLabel = config.appLabel,
                packageName = config.packageName,
                versionName = config.versionName,
                versionCode = config.versionCode,
                bridgeEnabled = config.bridgeEnabled,
                enabledModules = config.enabledModules,
                allFilesAccess = config.allFilesAccess,
                safEnabled = config.safEnabled,
                internetEnabled = config.internetEnabled,
                allowedHttpsHosts = config.allowedHttpsHosts,
                allowCleartextHttp = config.allowCleartextHttp,
                allowLanAccess = config.allowLanAccess,
                sandboxAppDataDir = sandboxDir,
                preferencesFile = prefsFile,
                forbiddenRoots = listOf(
                    File(noBackupFilesDir, "keystore_vault"),
                    File(filesDir, "studio_store")
                )
            ),
            sourceMode = config.sourceMode,
            entrypoint = config.entrypoint,
            remoteUrl = config.remoteUrl,
            jsEnabled = config.jsEnabled,
            domStorageEnabled = config.domStorageEnabled,
            cookiesEnabled = config.cookiesEnabled,
            zoomEnabled = config.zoomEnabled,
            initialEdgeToEdge = config.edgeToEdge,
            initialFullscreen = config.fullscreen,
            initialStatusBar = config.statusBar,
            initialNavigationBar = config.navigationBar,
            initialOrientation = config.orientation,
            initialKeepScreenOn = config.keepScreenOn,
            localAssetsSubdir = "www",
            localDirectoryRoot = null
        )

        RuntimeWebViewHost(
            config = hostConfig,
            modifier = Modifier.fillMaxSize(),
            onExitRequested = onExit
        )
    }

    @Composable
    private fun RuntimeFatalScreen(message: String, onClose: () -> Unit) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Chyba konfigurace aplikace", style = MaterialTheme.typography.headlineSmall)
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 12.dp, bottom = 20.dp)
                )
                Button(onClick = onClose) {
                    Text("Ukončit")
                }
            }
        }
    }
}
