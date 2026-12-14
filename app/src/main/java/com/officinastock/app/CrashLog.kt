package com.officinastock.app

import android.content.Context
import java.io.File

/**
 * 4.27.1: when the app closes because of a bug, the error is kept on the phone (never sent anywhere)
 * and shown at the next start with a «Copia» button, so it can be pasted into a report.
 * Only the error and where it happened in the code: no data of the archive.
 */
object CrashLog {
    private fun file(context: Context) = File(context.filesDir, "last_crash.txt")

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
            error.stackTraceToString().take(12_000)
        file(context).writeText(text)
    }

    /** The error of the last closing, once: it is deleted as soon as it is read. */
    fun take(context: Context): String? {
        val f = file(context)
        if (!f.exists()) return null
        return runCatching { f.readText() }.getOrNull().also { f.delete() }
    }
}
