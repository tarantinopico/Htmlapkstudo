package com.example.runtime

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.MimeTypeMap
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.bridge.BridgeDispatcher
import com.example.bridge.BridgeHostCallbacks
import com.example.bridge.InsetsSnapshot
import com.example.model.OrientationMode
import com.example.model.ProjectSourceMode
import com.example.model.SystemBarConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.InputStream
import kotlin.math.min

data class RuntimeWebHostConfig(
    val policy: com.example.bridge.BridgePolicy,
    val sourceMode: ProjectSourceMode,
    val entrypoint: String,
    val remoteUrl: String,
    val jsEnabled: Boolean,
    val domStorageEnabled: Boolean,
    val cookiesEnabled: Boolean,
    val zoomEnabled: Boolean,
    val initialEdgeToEdge: Boolean,
    val initialFullscreen: Boolean,
    val initialStatusBar: SystemBarConfig,
    val initialNavigationBar: SystemBarConfig,
    val initialOrientation: OrientationMode,
    val initialKeepScreenOn: Boolean,
    val localAssetsSubdir: String?, // e.g. "www" in Runtime APK
    val localDirectoryRoot: File? // e.g. project www dir in Preview
)

data class ConsoleLogEntry(
    val level: String,
    val message: String,
    val source: String
)

private sealed class ActiveDialogRequest {
    data class Alert(val title: String?, val message: String, val button: String, val deferred: CompletableDeferred<Boolean>) : ActiveDialogRequest()
    data class Confirm(val title: String?, val message: String, val positive: String, val negative: String, val deferred: CompletableDeferred<Boolean>) : ActiveDialogRequest()
    data class Prompt(val title: String?, val message: String, val defaultValue: String, val positive: String, val negative: String, val deferred: CompletableDeferred<String?>) : ActiveDialogRequest()
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RuntimeWebViewHost(
    config: RuntimeWebHostConfig,
    modifier: Modifier = Modifier,
    onConsoleLog: ((ConsoleLogEntry) -> Unit)? = null,
    onExitRequested: (() -> Unit)? = null,
    reloadTrigger: Int = 0
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current

    var edgeToEdge by remember(config) { mutableStateOf(config.initialEdgeToEdge) }
    var fullscreen by remember(config) { mutableStateOf(config.initialFullscreen) }
    var statusBarCfg by remember(config) { mutableStateOf(config.initialStatusBar) }
    var navBarCfg by remember(config) { mutableStateOf(config.initialNavigationBar) }
    var backHandlerEnabled by remember(config) { mutableStateOf(false) }
    var activeDialog by remember { mutableStateOf<ActiveDialogRequest?>(null) }
    var webViewError by remember { mutableStateOf<String?>(null) }

    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val replyProxyRef = remember { mutableStateOf<JavaScriptReplyProxy?>(null) }
    val handshakeDoneRef = remember { mutableStateOf(false) }

    // Activity Result Launchers for SAF & All-Files
    var pendingFilePick by remember { mutableStateOf<CompletableDeferred<List<Uri>>?>(null) }
    var pendingFilePersist by remember { mutableStateOf(true) }
    var pendingDirPick by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    var pendingDirPersist by remember { mutableStateOf(true) }
    var pendingAllFiles by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }

    val singleFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && pendingFilePersist) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        pendingFilePick?.complete(if (uri != null) listOf(uri) else emptyList())
        pendingFilePick = null
    }

    val multiFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (pendingFilePersist) {
            uris.forEach { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
            }
        }
        pendingFilePick?.complete(uris)
        pendingFilePick = null
    }

    val dirLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && pendingDirPersist) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
        }
        pendingDirPick?.complete(uri)
        pendingDirPick = null
    }

    val allFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        pendingAllFiles?.complete(Environment.isExternalStorageManager())
        pendingAllFiles = null
    }

    // Apply SystemUI / Fullscreen / Orientation / KeepAwake
    LaunchedEffect(statusBarCfg, navBarCfg, fullscreen, edgeToEdge) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            if (statusBarCfg.visible) controller.show(WindowInsetsCompat.Type.statusBars())
            else controller.hide(WindowInsetsCompat.Type.statusBars())
            if (navBarCfg.visible) controller.show(WindowInsetsCompat.Type.navigationBars())
            else controller.hide(WindowInsetsCompat.Type.navigationBars())
        }

        controller.isAppearanceLightStatusBars = statusBarCfg.darkIcons
        controller.isAppearanceLightNavigationBars = navBarCfg.darkIcons
        @Suppress("DEPRECATION")
        runCatching {
            window.statusBarColor = Color.parseColor(statusBarCfg.color)
            window.navigationBarColor = Color.parseColor(navBarCfg.color)
        }
    }

    DisposableEffect(config) {
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        activity?.requestedOrientation = when (config.initialOrientation) {
            OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (config.initialKeepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            if (config.policy.mode == "preview") {
                activity?.requestedOrientation = prevOrientation
                activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    // Compute live WindowInsets in CSS px for systemUI.getInsets() & insetsChanged event
    val sysBars = WindowInsets.statusBars.union(WindowInsets.navigationBars).union(WindowInsets.displayCutout)
    val imeInsets = WindowInsets.ime
    val insetsPadding = sysBars.asPaddingValues()
    val imePadding = imeInsets.asPaddingValues()

    val currentInsetsSnapshot = InsetsSnapshot(
        top = with(density) { (insetsPadding.calculateTopPadding().toPx() / density.density).toInt() },
        right = with(density) { (insetsPadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr).toPx() / density.density).toInt() },
        bottom = with(density) { (insetsPadding.calculateBottomPadding().toPx() / density.density).toInt() },
        left = with(density) { (insetsPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr).toPx() / density.density).toInt() },
        imeBottom = with(density) { (imePadding.calculateBottomPadding().toPx() / density.density).toInt() },
        edgeToEdge = edgeToEdge
    )

    fun sendEventToJs(eventName: String, data: JSONObject) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        val proxy = replyProxyRef.value ?: return
        val envelope = JSONObject().apply {
            put("event", eventName)
            put("data", data)
        }
        scope.launch(Dispatchers.Main) {
            runCatching { proxy.postMessage(envelope.toString()) }
        }
    }

    LaunchedEffect(currentInsetsSnapshot, handshakeDoneRef.value) {
        if (handshakeDoneRef.value) {
            sendEventToJs("insetsChanged", currentInsetsSnapshot.toJson())
        }
    }

    val hostCallbacks = remember(config) {
        object : BridgeHostCallbacks {
            override suspend fun launchFilePicker(mimeTypes: List<String>, multiple: Boolean, persist: Boolean): List<Uri> {
                val def = CompletableDeferred<List<Uri>>()
                pendingFilePick = def
                pendingFilePersist = persist
                val arr = mimeTypes.toTypedArray()
                if (multiple) multiFileLauncher.launch(arr) else singleFileLauncher.launch(arr)
                return def.await()
            }

            override suspend fun launchDirectoryPicker(persist: Boolean): Uri? {
                val def = CompletableDeferred<Uri?>()
                pendingDirPick = def
                pendingDirPersist = persist
                dirLauncher.launch(null)
                return def.await()
            }

            override suspend fun requestAllFilesPermission(): Boolean {
                if (Environment.isExternalStorageManager()) return true
                val def = CompletableDeferred<Boolean>()
                pendingAllFiles = def
                val intent = runCatching {
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                }.getOrElse {
                    Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                }
                allFilesLauncher.launch(intent)
                val granted = def.await()
                return granted
            }

            override fun openAppSettings(): Boolean {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return true
            }

            override fun openExternalFile(uri: Uri, mimeType: String?): Boolean {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mimeType ?: "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                return try {
                    context.startActivity(Intent.createChooser(intent, "Otevřít pomocí"))
                    true
                } catch (_: ActivityNotFoundException) {
                    false
                }
            }

            override fun shareFiles(uris: List<Uri>): Boolean {
                val intent = if (uris.size == 1) {
                    Intent(Intent.ACTION_SEND).apply {
                        type = "*/*"
                        putExtra(Intent.EXTRA_STREAM, uris.first())
                    }
                } else {
                    Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "*/*"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                    }
                }
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(intent, "Sdílet soubory"))
                return true
            }

            override fun shareText(text: String, title: String?): Boolean {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                    if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, title)
                }
                context.startActivity(Intent.createChooser(intent, title ?: "Sdílet text"))
                return true
            }

            override suspend fun showAlert(title: String?, message: String, button: String): Boolean {
                val def = CompletableDeferred<Boolean>()
                activeDialog = ActiveDialogRequest.Alert(title, message, button, def)
                return def.await()
            }

            override suspend fun showConfirm(title: String?, message: String, positive: String, negative: String): Boolean {
                val def = CompletableDeferred<Boolean>()
                activeDialog = ActiveDialogRequest.Confirm(title, message, positive, negative, def)
                return def.await()
            }

            override suspend fun showPrompt(title: String?, message: String, defaultValue: String, positive: String, negative: String): String? {
                val def = CompletableDeferred<String?>()
                activeDialog = ActiveDialogRequest.Prompt(title, message, defaultValue, positive, negative, def)
                return def.await()
            }

            override suspend fun confirmDelete(targetName: String, recursive: Boolean): Boolean {
                val msg = if (recursive) {
                    "Opravdu trvale smazat '$targetName' včetně veškerého obsahu? Tuto akci nelze vrátit."
                } else {
                    "Opravdu trvale smazat '$targetName'?"
                }
                return showConfirm("Potvrdit smazání", msg, "Smazat", "Zrušit")
            }

            override suspend fun confirmOverwrite(targetName: String): Boolean {
                return showConfirm(
                    "Přepsat existující položku?",
                    "Cíl '$targetName' již existuje. Přejete si jej přepsat?",
                    "Přepsat",
                    "Zrušit"
                )
            }

            override suspend fun confirmUpload(host: String, fileName: String, sizeBytes: Long): Boolean {
                val sizeLabel = if (sizeBytes >= 0) " ($sizeBytes B)" else ""
                return showConfirm(
                    "Potvrdit nahrání souboru",
                    "Odeslat soubor '$fileName'$sizeLabel na server $host?",
                    "Nahrát",
                    "Zrušit"
                )
            }

            override fun updateStatusBar(visible: Boolean?, colorHex: String?, darkIcons: Boolean?) {
                statusBarCfg = statusBarCfg.copy(
                    visible = visible ?: statusBarCfg.visible,
                    color = colorHex ?: statusBarCfg.color,
                    darkIcons = darkIcons ?: statusBarCfg.darkIcons
                )
            }

            override fun updateNavigationBar(visible: Boolean?, colorHex: String?, darkIcons: Boolean?) {
                navBarCfg = navBarCfg.copy(
                    visible = visible ?: navBarCfg.visible,
                    color = colorHex ?: navBarCfg.color,
                    darkIcons = darkIcons ?: navBarCfg.darkIcons
                )
            }

            override fun setFullscreen(enabled: Boolean) {
                fullscreen = enabled
            }

            override fun setEdgeToEdge(enabled: Boolean) {
                edgeToEdge = enabled
            }

            override fun getInsets(): InsetsSnapshot = currentInsetsSnapshot

            override fun setOrientation(mode: OrientationMode) {
                scope.launch(Dispatchers.Main) {
                    activity?.requestedOrientation = when (mode) {
                        OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
            }

            override fun setBrightness(value: Float?) {
                scope.launch(Dispatchers.Main) {
                    val window = activity?.window ?: return@launch
                    val lp = window.attributes
                    lp.screenBrightness = value ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    window.attributes = lp
                }
            }

            override fun keepAwake(enabled: Boolean) {
                scope.launch(Dispatchers.Main) {
                    val window = activity?.window ?: return@launch
                    if (enabled) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            override fun setBackHandlerEnabled(enabled: Boolean) {
                backHandlerEnabled = enabled
            }

            override fun performDefaultBack() {
                scope.launch(Dispatchers.Main) {
                    val wv = webViewRef.value
                    if (wv != null && wv.canGoBack()) {
                        wv.goBack()
                    } else {
                        onExitRequested?.invoke() ?: activity?.finish()
                    }
                }
            }

            override fun exitApp() {
                scope.launch(Dispatchers.Main) {
                    onExitRequested?.invoke() ?: activity?.finish()
                }
            }

            override fun registerContentMedia(token: String, ref: String, mimeType: String, sizeBytes: Long?) {
                // Tracked authoritatively in FilesBridgeModule.contentMediaRegistry
            }

            override fun revokeContentMedia(token: String): Boolean = true
        }
    }

    val dispatcher = remember(config) {
        BridgeDispatcher(
            context = context,
            policy = config.policy,
            host = hostCallbacks,
            isForegroundFocused = { activity?.hasWindowFocus() ?: true },
            emitEvent = { name, data -> sendEventToJs(name, data) }
        )
    }

    // Lifecycle & Network events
    DisposableEffect(lifecycleOwner, dispatcher) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    sendEventToJs("resume", JSONObject().put("at", System.currentTimeMillis()))
                    sendEventToJs("permissionsChanged", JSONObject().put("permissions", dispatcher.permissions.getAll()))
                }
                Lifecycle.Event.ON_PAUSE -> {
                    sendEventToJs("pause", JSONObject().put("at", System.currentTimeMillis()))
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val netCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runCatching { dispatcher.device.getNetwork() }.getOrNull()?.let { sendEventToJs("networkChanged", it) }
            }
            override fun onLost(network: Network) {
                runCatching { dispatcher.device.getNetwork() }.getOrNull()?.let { sendEventToJs("networkChanged", it) }
            }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                runCatching { dispatcher.device.getNetwork() }.getOrNull()?.let { sendEventToJs("networkChanged", it) }
            }
        }
        runCatching { cm?.registerDefaultNetworkCallback(netCallback) }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { cm?.unregisterNetworkCallback(netCallback) }
        }
    }

    BackHandler(enabled = true) {
        if (backHandlerEnabled && config.policy.bridgeEnabled) {
            sendEventToJs("back", JSONObject().put("at", System.currentTimeMillis()))
        } else {
            val wv = webViewRef.value
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
            } else {
                onExitRequested?.invoke() ?: activity?.finish()
            }
        }
    }

    val outerModifier = modifier.fillMaxSize()
    val containerModifier = if (edgeToEdge || fullscreen) {
        Modifier.fillMaxSize()
    } else {
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars).union(WindowInsets.displayCutout).union(WindowInsets.ime))
    }

    Box(modifier = outerModifier) {
        // Explicit system bar backdrop strips for Android 15/16 (API 35+) where window.statusBarColor is deprecated
        if (!edgeToEdge && !fullscreen && statusBarCfg.visible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .align(Alignment.TopCenter)
                    .background(parseComposeColorSafe(statusBarCfg.color))
            )
        }
        if (!edgeToEdge && !fullscreen && navBarCfg.visible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsBottomHeight(WindowInsets.navigationBars)
                    .align(Alignment.BottomCenter)
                    .background(parseComposeColorSafe(navBarCfg.color))
            )
        }

        Box(modifier = containerModifier) {
            if (webViewError != null) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Chyba WebView / Bridge", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            webViewError!!,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                        Button(
                            onClick = { onExitRequested?.invoke() ?: activity?.finish() },
                            modifier = Modifier.padding(top = 20.dp)
                        ) {
                            Text("Zavřít")
                        }
                    }
                }
            } else {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            configureWebViewSecurity(this, config)
                            if (config.sourceMode == ProjectSourceMode.LOCAL_HTML) {
                                attachLocalBridgeAndAssetLoader(
                                    webView = this,
                                    context = ctx,
                                    config = config,
                                    dispatcher = dispatcher,
                                    replyProxyRef = replyProxyRef,
                                    handshakeDoneRef = handshakeDoneRef,
                                    scope = scope,
                                    onConsoleLog = onConsoleLog,
                                    onFatalWebViewError = { webViewError = it }
                                )
                                loadUrl("https://appassets.androidplatform.net/assets/www/${config.entrypoint}")
                            } else {
                                // Unprivileged Remote URL mode: ZERO Bridge, ZERO local access, strict scheme & TLS
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                        val url = request?.url ?: return true
                                        val scheme = url.scheme?.lowercase() ?: return true
                                        if (scheme == "https") return false
                                        if (scheme == "http" && config.policy.allowCleartextHttp) return false
                                        onConsoleLog?.invoke(ConsoleLogEntry("WARN", "Zablokováno schéma v URL režimu: $scheme", "WebView"))
                                        return true
                                    }

                                    override fun onReceivedSslError(v: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                        handler?.cancel()
                                        onConsoleLog?.invoke(ConsoleLogEntry("ERROR", "TLS chyba: ${error?.primaryError}", "WebView"))
                                    }
                                }
                                webChromeClient = buildWebChrome(onConsoleLog)
                                loadUrl(config.remoteUrl)
                            }
                            webViewRef.value = this
                        }
                    },
                    update = { wv ->
                        if (reloadTrigger > 0 && wv.tag != reloadTrigger) {
                            wv.tag = reloadTrigger
                            if (config.sourceMode == ProjectSourceMode.LOCAL_HTML) {
                                wv.loadUrl("https://appassets.androidplatform.net/assets/www/${config.entrypoint}")
                            } else {
                                wv.loadUrl(config.remoteUrl)
                            }
                        }
                    },
                    onRelease = { wv ->
                        if (webViewRef.value === wv) webViewRef.value = null
                        replyProxyRef.value = null
                        wv.stopLoading()
                        wv.webChromeClient = null
                        wv.removeAllViews()
                        wv.destroy()
                    }
                )
            }
        }
    }

    // Native Material 3 Dialogs for dialog.* and security confirmations
    when (val req = activeDialog) {
        is ActiveDialogRequest.Alert -> {
            AlertDialog(
                onDismissRequest = {
                    activeDialog = null
                    req.deferred.complete(true)
                },
                title = req.title?.let { { Text(it) } },
                text = { Text(req.message) },
                confirmButton = {
                    Button(onClick = {
                        activeDialog = null
                        req.deferred.complete(true)
                    }) { Text(req.button) }
                }
            )
        }
        is ActiveDialogRequest.Confirm -> {
            AlertDialog(
                onDismissRequest = {
                    activeDialog = null
                    req.deferred.complete(false)
                },
                title = req.title?.let { { Text(it) } },
                text = { Text(req.message) },
                confirmButton = {
                    Button(onClick = {
                        activeDialog = null
                        req.deferred.complete(true)
                    }) { Text(req.positive) }
                },
                dismissButton = {
                    OutlinedButton(onClick = {
                        activeDialog = null
                        req.deferred.complete(false)
                    }) { Text(req.negative) }
                }
            )
        }
        is ActiveDialogRequest.Prompt -> {
            var input by remember(req) { mutableStateOf(req.defaultValue) }
            AlertDialog(
                onDismissRequest = {
                    activeDialog = null
                    req.deferred.complete(null)
                },
                title = req.title?.let { { Text(it) } },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(req.message)
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        activeDialog = null
                        req.deferred.complete(input)
                    }) { Text(req.positive) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        activeDialog = null
                        req.deferred.complete(null)
                    }) { Text(req.negative) }
                }
            )
        }
        null -> {}
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun configureWebViewSecurity(webView: WebView, config: RuntimeWebHostConfig) {
    webView.settings.apply {
        javaScriptEnabled = config.jsEnabled
        domStorageEnabled = config.domStorageEnabled
        databaseEnabled = config.domStorageEnabled
        allowFileAccess = false
        allowContentAccess = false
        @Suppress("DEPRECATION")
        allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        allowUniversalAccessFromFileURLs = false
        setSupportMultipleWindows(false)
        javaScriptCanOpenWindowsAutomatically = false
        setSupportZoom(config.zoomEnabled)
        builtInZoomControls = config.zoomEnabled
        displayZoomControls = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            safeBrowsingEnabled = true
        }
    }
    android.webkit.CookieManager.getInstance().setAcceptCookie(config.cookiesEnabled)
}

private fun attachLocalBridgeAndAssetLoader(
    webView: WebView,
    context: Context,
    config: RuntimeWebHostConfig,
    dispatcher: BridgeDispatcher,
    replyProxyRef: androidx.compose.runtime.MutableState<JavaScriptReplyProxy?>,
    handshakeDoneRef: androidx.compose.runtime.MutableState<Boolean>,
    scope: kotlinx.coroutines.CoroutineScope,
    onConsoleLog: ((ConsoleLogEntry) -> Unit)?,
    onFatalWebViewError: (String) -> Unit
) {
    if (config.policy.bridgeEnabled) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            onFatalWebViewError(
                "Systémová komponenta Android System WebView nepodporuje zabezpečený kanál WebMessageListener. " +
                    "Aktualizujte Android System WebView; nezabezpečený fallback je zablokován."
            )
            return
        }
        WebViewCompat.addWebMessageListener(
            webView,
            "__androidBridgeTransport",
            setOf("https://appassets.androidplatform.net")
        ) { _, message, sourceOrigin, isMainFrame, replyProxy ->
            if (!isMainFrame || sourceOrigin.toString() != "https://appassets.androidplatform.net") {
                return@addWebMessageListener
            }
            replyProxyRef.value = replyProxy
            val payload = message.data ?: return@addWebMessageListener
            scope.launch(Dispatchers.Default) {
                val resp = dispatcher.dispatchRaw(payload)
                scope.launch(Dispatchers.Main) {
                    if (resp.optBoolean("ok", false) && !handshakeDoneRef.value) {
                        handshakeDoneRef.value = true
                    }
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                        runCatching { replyProxy.postMessage(resp.toString()) }
                    }
                }
            }
        }
    }

    val localRootDir = config.localDirectoryRoot?.canonicalFile

    webView.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val url = request?.url ?: return false
            if (url.scheme == "https" && url.host == "appassets.androidplatform.net" &&
                (url.path?.startsWith("/assets/www/") == true)
            ) {
                return false
            }
            // Open external links strictly outside privileged WebView on user gesture
            if ((url.scheme == "https" || url.scheme == "http") && request.hasGesture()) {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            return true
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val url = request?.url ?: return local404()
            if (url.scheme != "https" || url.host != "appassets.androidplatform.net") {
                return local404()
            }
            val path = url.path ?: return local404()

            // Short-lived media content URLs
            if (path.startsWith("/__bridge_media__/")) {
                val token = path.removePrefix("/__bridge_media__/")
                val media = dispatcher.files.openStreamForToken(token) ?: return local404()
                val (stream, mime, totalLen) = media
                val rangeHeader = request.requestHeaders["Range"]
                return serveMediaResponse(stream, mime, totalLen, rangeHeader)
            }

            if (!path.startsWith("/assets/www/")) {
                return local404()
            }

            val relPath = path.removePrefix("/assets/www/").trimStart('/')
            if (relPath.contains("..")) return local404()

            // Always serve canonical android-bridge.js when requested
            if (relPath == "android-bridge.js") {
                if (!config.policy.bridgeEnabled) return local404()
                val jsStream = context.assets.open("bridge/android-bridge.js")
                return WebResourceResponse("application/javascript", "utf-8", 200, "OK", commonHeaders(config), jsStream)
            }

            val resolvedStream: Pair<InputStream, String>? = if (localRootDir != null) {
                val target = File(localRootDir, relPath).canonicalFile
                if (!target.toPath().startsWith(localRootDir.toPath()) || !target.isFile) null
                else FileInputStream(target) to guessMime(target.name)
            } else {
                val assetPath = "www/$relPath"
                runCatching { context.assets.open(assetPath) to guessMime(relPath) }.getOrNull()
            }

            val (rawStream, mime) = resolvedStream ?: return local404()
            if (mime == "text/html" && config.policy.bridgeEnabled) {
                val html = rawStream.use { it.readBytes().toString(Charsets.UTF_8) }
                val injected = injectBridgeBeforeClientScripts(html)
                return WebResourceResponse(
                    "text/html",
                    "utf-8",
                    200,
                    "OK",
                    commonHeaders(config),
                    ByteArrayInputStream(injected.toByteArray(Charsets.UTF_8))
                )
            }
            return WebResourceResponse(mime, if (mime.startsWith("text/")) "utf-8" else null, 200, "OK", commonHeaders(config), rawStream)
        }

        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
            handler?.cancel()
        }
    }

    webView.webChromeClient = buildWebChrome(onConsoleLog)
}

private fun injectBridgeBeforeClientScripts(html: String): String {
    val scriptTag = """<script src="https://appassets.androidplatform.net/assets/www/android-bridge.js"></script>"""
    if (html.contains("android-bridge.js")) return html
    val headMatch = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
    if (headMatch != null) {
        val idx = headMatch.range.last + 1
        return html.substring(0, idx) + scriptTag + html.substring(idx)
    }
    return scriptTag + html
}

private fun commonHeaders(config: RuntimeWebHostConfig): Map<String, String> {
    val connectSrc = if (config.policy.internetEnabled) {
        "'self' https://appassets.androidplatform.net https: http:"
    } else {
        "'self' https://appassets.androidplatform.net"
    }
    val csp = "default-src 'self' https://appassets.androidplatform.net blob: data:; " +
        "script-src 'self' 'unsafe-inline' https://appassets.androidplatform.net; " +
        "style-src 'self' 'unsafe-inline' https://appassets.androidplatform.net; " +
        "img-src 'self' https://appassets.androidplatform.net data: blob:; " +
        "media-src 'self' https://appassets.androidplatform.net data: blob:; " +
        "font-src 'self' https://appassets.androidplatform.net data:; " +
        "connect-src $connectSrc; object-src 'none'; frame-src 'none'; base-uri 'self';"
    return mapOf(
        "Content-Security-Policy" to csp,
        "X-Content-Type-Options" to "nosniff"
    )
}

private fun serveMediaResponse(
    stream: InputStream,
    mime: String,
    totalLen: Long?,
    rangeHeader: String?
): WebResourceResponse {
    if (rangeHeader != null && rangeHeader.startsWith("bytes=") && totalLen != null && totalLen > 0) {
        val spec = rangeHeader.removePrefix("bytes=").split("-")
        val start = spec.getOrNull(0)?.toLongOrNull()?.coerceIn(0L, totalLen - 1) ?: 0L
        val end = spec.getOrNull(1)?.toLongOrNull()?.coerceIn(start, totalLen - 1) ?: (totalLen - 1)
        val len = end - start + 1
        var skipped = 0L
        while (skipped < start) {
            val s = stream.skip(start - skipped)
            if (s <= 0) break
            skipped += s
        }
        val headers = mapOf(
            "Accept-Ranges" to "bytes",
            "Content-Range" to "bytes $start-$end/$totalLen",
            "Content-Length" to len.toString()
        )
        return WebResourceResponse(mime, null, 206, "Partial Content", headers, LimitedInputStream(stream, len))
    }
    val headers = buildMap {
        put("Accept-Ranges", "bytes")
        if (totalLen != null) put("Content-Length", totalLen.toString())
    }
    return WebResourceResponse(mime, null, 200, "OK", headers, stream)
}

private class LimitedInputStream(
    delegate: InputStream,
    private var remaining: Long
) : FilterInputStream(delegate) {
    override fun read(): Int {
        if (remaining <= 0) return -1
        val b = super.read()
        if (b >= 0) remaining--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (remaining <= 0) return -1
        val toRead = min(len.toLong(), remaining).toInt()
        val r = super.read(b, off, toRead)
        if (r > 0) remaining -= r
        return r
    }
}

private fun parseComposeColorSafe(hex: String): androidx.compose.ui.graphics.Color {
    return runCatching { androidx.compose.ui.graphics.Color(Color.parseColor(hex.trim())) }
        .getOrDefault(androidx.compose.ui.graphics.Color.Transparent)
}

private fun local404(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream("Not Found".toByteArray()))

private fun buildWebChrome(onConsoleLog: ((ConsoleLogEntry) -> Unit)?) = object : WebChromeClient() {
    override fun onConsoleMessage(msg: ConsoleMessage?): Boolean {
        if (msg != null) {
            onConsoleLog?.invoke(
                ConsoleLogEntry(
                    level = msg.messageLevel().name,
                    message = msg.message(),
                    source = "${msg.sourceId()}:${msg.lineNumber()}"
                )
            )
        }
        return super.onConsoleMessage(msg)
    }
}

private fun guessMime(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js", "mjs" -> "application/javascript"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}
