package com.rin.data

import android.content.Context
import java.io.File
import java.io.FileOutputStream

/**
 * App-scoped log file shared with the native engine (`<filesDir>/logs/rin.log`).
 * Kept small and rotation-capped; system logs are intentionally out of scope.
 */
object RinLog {
    private const val MAX_LOG_BYTES = 256 * 1024L
    private const val MAX_READ_CHARS = 24_000

    @Volatile
    private var logDir: File? = null

    fun init(context: Context) {
        val dir = File(context.filesDir, "logs").apply { mkdirs() }
        logDir = dir
        rotateIfNeeded(File(dir, "rin.log"))
    }

    fun i(tag: String, message: String) = write("INFO", tag, message)

    fun w(tag: String, message: String) = write("WARN", tag, message)

    fun e(tag: String, message: String, error: Throwable? = null) {
        write("ERROR", tag, if (error == null) message else "$message: ${error.message}")
    }

    @Synchronized
    private fun write(level: String, tag: String, message: String) {
        val dir = logDir ?: return
        try {
            val file = File(dir, "rin.log")
            rotateIfNeeded(file)
            val line = "[${System.currentTimeMillis()}] ${level.padEnd(5)} $tag: $message\n"
            FileOutputStream(file, true).use { it.write(line.toByteArray()) }
        } catch (_: Throwable) {
        }
    }

    private fun rotateIfNeeded(file: File) {
        if (file.length() > MAX_LOG_BYTES) {
            runCatching { file.renameTo(File(file.parentFile, "rin.log.old")) }
        }
    }

    fun readTail(context: Context): String {
        val file = File(File(context.filesDir, "logs"), "rin.log")
        if (!file.exists()) return ""
        val text = runCatching { file.readText() }.getOrDefault("")
        return if (text.length <= MAX_READ_CHARS) text else text.takeLast(MAX_READ_CHARS)
    }

    fun clear(context: Context) {
        runCatching { File(File(context.filesDir, "logs"), "rin.log").delete() }
    }
}
