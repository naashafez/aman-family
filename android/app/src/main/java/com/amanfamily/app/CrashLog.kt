package com.amanfamily.app

import android.content.Context

/**
 * Remembers the app's last crash (time, error and where it happened in our code) so it can be shown to the
 * parent and sent with the device status. Nothing personal is recorded: only the error and code locations.
 */
object CrashLog {
    private const val PREFS = "aman_crash"

    fun install(c: Context) {
        val app = c.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val frames = e.stackTrace.filter { it.className.startsWith("com.amanfamily") }.take(4)
                    .joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                val text = "${BuildConfig.VERSION_NAME} ${java.time.LocalDateTime.now().withNano(0)} [${t.name}] " +
                    "${e.javaClass.simpleName}: ${e.message?.take(160)} @ $frames"
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last", text.take(590)).commit()
            }
            previous?.uncaughtException(t, e)
        }
    }

    /** The last crash, if any. */
    fun last(c: Context): String? {
        val sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return sp.getString("last", null)
    }

    fun clear(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("last").apply()
}
