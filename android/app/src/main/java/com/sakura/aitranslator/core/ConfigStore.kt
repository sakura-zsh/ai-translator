package com.sakura.aitranslator.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class ConfigStore(private val configFile: File) {
    constructor(context: Context) : this(File(context.filesDir, "config.json"))

    private val mutex = Mutex()

    suspend fun load(): AppConfig = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!configFile.exists()) {
                return@withContext AppConfig().sanitized()
            }
            val raw = runCatching { configFile.readText(Charsets.UTF_8) }.getOrNull()
                ?: return@withContext AppConfig().sanitized()
            if (raw.isBlank()) {
                return@withContext AppConfig().sanitized()
            }
            runCatching { parseAppConfigFromJson(raw) }.getOrElse {
                AppConfig().sanitized()
            }
        }
    }

    suspend fun save(config: AppConfig): AppConfig = mutex.withLock {
        withContext(Dispatchers.IO) {
            val clean = config.sanitized()
            configFile.parentFile?.mkdirs()
            val encoded = encodeAppConfigToJson(clean)
            val tmp = File(configFile.parentFile, "${configFile.name}.tmp")
            tmp.writeText(encoded, Charsets.UTF_8)
            if (!tmp.renameTo(configFile)) {
                configFile.writeText(encoded, Charsets.UTF_8)
                tmp.delete()
            }
            clean
        }
    }
}
