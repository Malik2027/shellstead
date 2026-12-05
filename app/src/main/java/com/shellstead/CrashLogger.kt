package com.shellstead

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes uncaught exceptions to app files so crashes can be diagnosed
 * without adb. Keeps the most recent [MAX_FILES] crash reports.
 */
object CrashLogger {

    private const val TAG = "CrashLogger"
    private const val DIR_NAME = "crash_logs"
    private const val MAX_FILES = 5

    fun install(context: Context) {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeCrashFile(context, thread, throwable)
            } catch (t: Throwable) {
                // Never let logging itself crash the app
                Log.e(TAG, "Failed to write crash log", t)
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
    }

    fun latestCrashSummary(context: Context): String? {
        val dir = File(context.filesDir, DIR_NAME)
        val newest = dir.listFiles()?.maxByOrNull { it.name } ?: return null
        return try {
            newest.readText().take(4000)
        } catch (_: Exception) {
            null
        }
    }

    fun clearLogs(context: Context) {
        File(context.filesDir, DIR_NAME).deleteRecursively()
    }

    private fun writeCrashFile(context: Context, thread: Thread, throwable: Throwable) {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        val timestamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val file = File(dir, "crash_$timestamp.txt")

        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))

        file.writeText(
            buildString {
                appendLine("Time: $timestamp")
                appendLine("Thread: ${thread.name}")
                appendLine("App version: 1.0.0")
                appendLine("Android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
                appendLine("Device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                appendLine()
                appendLine(sw.toString())
            }
        )

        // Keep only the newest MAX_FILES reports
        dir.listFiles()
            ?.sortedByDescending { it.name }
            ?.drop(MAX_FILES)
            ?.forEach { it.delete() }
    }
}
