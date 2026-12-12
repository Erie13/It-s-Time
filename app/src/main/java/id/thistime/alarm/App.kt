package id.thistime.alarm

import android.app.Application
import android.content.Context
import android.os.Build
import java.io.PrintWriter
import java.io.StringWriter

/** Menyimpan pesan error saat app crash, supaya bisa ditampilkan dan disalin saat app dibuka lagi. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                val text = "It's Time crash\n" +
                    "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}\n" +
                    "Thread: ${t.name}\n\n$sw"
                getSharedPreferences("crash", Context.MODE_PRIVATE).edit().putString("last", text).commit()
            } catch (_: Throwable) {
            }
            old?.uncaughtException(t, e)
        }
    }
}

object CrashReporter {
    fun take(c: Context): String? {
        val sp = c.getSharedPreferences("crash", Context.MODE_PRIVATE)
        val s = sp.getString("last", null)
        if (s != null) sp.edit().remove("last").apply()
        return s
    }
}
