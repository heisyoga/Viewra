package com.yvgroup.viewra.core.data

import android.content.Context
import android.os.Build
import com.yvgroup.viewra.BuildConfig
import java.io.File
import java.time.Instant

/**
 * Local-only diagnostics, off by default. Stores exception types and code locations, never messages, because
 * messages can contain URLs or titles. Nothing is ever sent; the user can share or delete the file.
 */
class CrashLog(context: Context, private val enabled: () -> Boolean) {
    val file = File(context.filesDir, "diagnostics/crash.txt")

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // A failure while logging must not hide the original crash.
            runCatching { if (enabled()) write(error) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun write(error: Throwable) {
        file.parentFile?.mkdirs()
        val entry = describe(error, "${Instant.now()} ${BuildConfig.VERSION_NAME} API ${Build.VERSION.SDK_INT} ${Build.MODEL}")
        val old = if (file.exists() && file.lastModified() > System.currentTimeMillis() - RETENTION_MS) file.readText() else ""
        file.writeText((entry + "\n" + old).take(MAX_CHARS))
    }

    fun read(): String? = file.takeIf { it.exists() }?.readText()?.ifBlank { null }
    fun clear() { file.delete() }

    companion object {
        private const val MAX_CHARS = 64 * 1024
        private const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000

        fun describe(error: Throwable, header: String) = buildString {
            appendLine(header)
            generateSequence(error) { it.cause }.take(4).forEach { e ->
                appendLine(e.javaClass.name)
                e.stackTrace.take(25).forEach { appendLine("  at $it") }
            }
        }
    }
}
