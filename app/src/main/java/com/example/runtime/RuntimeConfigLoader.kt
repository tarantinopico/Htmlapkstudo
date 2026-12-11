package com.example.runtime

import android.content.Context
import com.example.model.RuntimeConfig
import java.io.FileNotFoundException

sealed class BootstrapMode {
    data object Studio : BootstrapMode()
    data class Runtime(val config: RuntimeConfig) : BootstrapMode()
    data class FatalError(val message: String) : BootstrapMode()
}

object RuntimeConfigLoader {
    private const val CONFIG_ASSET_PATH = "runtime_config.json"

    fun resolveBootstrapMode(context: Context): BootstrapMode {
        val raw = try {
            context.assets.open(CONFIG_ASSET_PATH).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: FileNotFoundException) {
            return BootstrapMode.Studio
        } catch (t: Throwable) {
            return BootstrapMode.FatalError("Nelze přečíst konfigurační soubor runtime: ${t.message}")
        }

        val parsed = RuntimeConfig.parseStrict(raw)
        return parsed.fold(
            onSuccess = { BootstrapMode.Runtime(it) },
            onFailure = { BootstrapMode.FatalError("Neplatná runtime konfigurace (fail-closed): ${it.message}") }
        )
    }
}
