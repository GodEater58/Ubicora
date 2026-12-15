package com.officinastock.app

import android.content.Context
import java.io.File

/**
 * 4.27.1: when the app closes because of a bug, the error is kept on the phone (never sent anywhere)
 * and shown at the next start with a «Copia» button, so it can be pasted into a report.
 * Only the error class and where it happened in the code: no message, no data of the archive.
 */
object CrashLog {
    // 4.31: new name, so a report written by an older version (with exception messages) is never shown.
    private fun file(context: Context) = File(context.filesDir, "last_crash_v2.txt")
    private fun legacyFile(context: Context) = File(context.filesDir, "last_crash.txt")

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is Handler) return   // already installed (activity recreated)
        Thread.setDefaultUncaughtExceptionHandler(Handler(app, previous))
    }

    private class Handler(val app: Context, val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            runCatching { record(app, error) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun record(context: Context, error: Throwable) {
        val text = "Ubicora ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}\n" +
            trace(error)
        file(context).writeText(text)
    }

    /**
     * 4.31: exception classes and code lines only. Messages are left out: they can hold SQL text,
     * article names or other values of the archive, and the report is shown and copied as text.
     */
    internal fun trace(error: Throwable): String = buildString {
        val seen = HashSet<Throwable>()
        var current: Throwable? = error
        while (current != null && seen.add(current) && length < 12_000) {
            if (seen.size > 1) append("Caused by: ")
            append(current.javaClass.name).append('\n')
            current.stackTrace.take(60).forEach { append("\tat ").append(it).append('\n') }
            current = current.cause
        }
    }.take(12_000)

    /** The error of the last closing, once: it is deleted as soon as it is read. */
    fun take(context: Context): String? {
        legacyFile(context).delete()
        val f = file(context)
        if (!f.exists()) return null
        return runCatching { f.readText() }.getOrNull().also { f.delete() }
    }
}
