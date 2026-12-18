package cl.a3des.app

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Registro local de fallas: guarda el detalle de un cierre inesperado y lo muestra al volver a abrir la app. */
object CrashLog {
    private fun file(c: Context) = File(c.filesDir, "falla.txt")
    private fun stamp() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
    private fun header() = "a3Des $APP_VERSION · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    fun install(c: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is Handler) return
        Thread.setDefaultUncaughtExceptionHandler(Handler(c.applicationContext, prev))
    }

    private class Handler(val c: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                file(c).writeText("${header()}\n${stamp()} · hilo ${t.name}\n\n${sw.toString().take(6000)}")
            } catch (_: Exception) { }
            prev?.uncaughtException(t, e)
        }
    }

    /** Nota informativa (no es un cierre): se muestra solo si no hay una falla registrada. */
    fun note(c: Context, msg: String) {
        try { val f = File(c.filesDir, "aviso.txt"); f.appendText("${stamp()} · $msg\n") } catch (_: Exception) { }
    }

    fun pending(c: Context): String? = try { file(c).takeIf { it.exists() }?.readText() } catch (_: Exception) { null }
    fun clear(c: Context) { try { file(c).delete() } catch (_: Exception) { } }
}
