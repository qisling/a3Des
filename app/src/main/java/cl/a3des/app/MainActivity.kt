package cl.a3des.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import android.print.PrintAttributes
import android.print.PrintManager
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import android.app.KeyguardManager
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import androidx.webkit.WebViewAssetLoader
import com.google.ar.core.ArCoreApk
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : FragmentActivity() {

    private lateinit var web: WebView
    private val host = "https://appassets.androidplatform.net"
    private val capDir by lazy { File(filesDir, "captures").apply { mkdirs() } }

    private var pendingFile: File? = null
    private var pendingKind = ""
    private var pendingExtra = JSONObject()
    private lateinit var loader: WebViewAssetLoader
    private var printWeb: WebView? = null
    private val a3Data by lazy { File(filesDir, "data").apply { mkdirs() } }
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private var afterPerms: (() -> Unit)? = null
    private var lastLoc: Location? = null

    // ---- bloqueo de la app ----
    private lateinit var lockView: View
    private lateinit var lockMsg: TextView
    private var locked = false
    private var unlockedOnce = false
    private var bgAt = 0L
    private var internalNav = false      // se abrió cámara, AR, selector, compartir o imprimir desde la app
    private var authBusy = false
    private var migrated = 0
    private val io = Any()
    private val sideCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Pair<Long, Long>, String>>()               // serializa escrituras de casos y bitácoras
    private var onAuthOk: (() -> Unit)? = null
    private var onAuthFail: ((String) -> Unit)? = null
    private val credLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        authBusy = false
        if (r.resultCode == RESULT_OK) authDone(true, "") else authDone(false, "Verificación cancelada")
    }

    private val takePic = registerForActivityResult(ActivityResultContracts.TakePicture()) { onCaptured(it) }
    /** Cámara integrada (CameraX): no sale de la app, puede devolver varias fotos o videos. */
    private val camLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val files = r.data?.getStringArrayListExtra("files") ?: arrayListOf()
        val err = r.data?.getStringExtra("error")
        if (files.isEmpty()) {
            if (err != null) systemCapture(pendingKind)  // respaldo: cámara del sistema
            else js("window.a3OnCapture&&a3OnCapture(null)")
            return@registerForActivityResult
        }
        val base = pendingExtra.toString()
        for (n in files) {
            val f = File(capDir, n)
            if (f.exists() && f.length() > 0) finalizeCapture(f, if (n.endsWith(".mp4")) "video" else "photo", JSONObject(base))
        }
    }
    private val takeVid = registerForActivityResult(ActivityResultContracts.CaptureVideo()) { onCaptured(it) }
    private val arLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val name = r.data?.getStringExtra("file")
        if (r.resultCode != RESULT_OK || name == null) { js("window.a3OnCapture&&a3OnCapture(null)"); return@registerForActivityResult }
        val ex = pendingExtra
        try { ex.put("medidas", JSONArray(r.data?.getStringExtra("medidas") ?: "[]")) } catch (_: Exception) {}
        ex.put("ar", true).put("depth", r.data?.getBooleanExtra("depth", false) == true)
        finalizeCapture(File(capDir, name), "photo", ex)
    }
    private val scanLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val name = r.data?.getStringExtra("file")
        if (r.resultCode != RESULT_OK || name == null) { js("window.a3OnCapture&&a3OnCapture(null,'Escaneo cancelado')"); return@registerForActivityResult }
        val ex = pendingExtra
        ex.put("frames", r.data?.getIntExtra("frames", 0) ?: 0).put("puntos", r.data?.getIntExtra("points", 0) ?: 0)
        r.data?.getStringExtra("preview")?.takeIf { it.isNotEmpty() }?.let { ex.put("preview", "$host/files/$it") }
        r.data?.getStringExtra("fotos")?.takeIf { it.isNotEmpty() }?.let { ex.put("fotos", "$host/files/$it") }
        r.data?.getStringExtra("res")?.takeIf { it.isNotEmpty() }?.let { ex.put("res", it) }
        try { r.data?.getStringExtra("calidad")?.let { ex.put("calidad", JSONObject(it)) } } catch (_: Exception) {}
        finalizeCapture(File(capDir, name), "scan", ex)
    }
    private val pickFiles = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        fileCb = null
    }
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        refreshLocation()
        val then = afterPerms; afterPerms = null
        if (res[Manifest.permission.CAMERA] == false) {
            js("window.a3OnCapture&&a3OnCapture(null,'Sin permiso de cámara. Actívalo en Ajustes › Apps › a3Des › Permisos')")
        } else then?.invoke()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private lateinit var rootView: FrameLayout

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWeb(): WebView {
        val w = WebView(this)
        with(w.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            setGeolocationEnabled(true)
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                // EMUI y otros sistemas pueden matar el proceso de la interfaz por memoria (p. ej. con la cámara abierta).
                // Sin esto Android cierra toda la app; así solo se recarga la interfaz. Los datos nativos no se pierden.
                CrashLog.note(this@MainActivity, "Proceso de la interfaz terminado (crash=${detail.didCrash()}); se recargó.")
                runOnUiThread { rebuildWeb(view) }
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == "appassets.androidplatform.net") return false
                return try { startActivity(Intent(Intent.ACTION_VIEW, request.url)); true } catch (e: Exception) { true }
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                val intent = params.createIntent().apply {
                    if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try { internalNav = true; pickFiles.launch(intent); true } catch (e: Exception) { fileCb = null; false }
            }
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, true, false)
            }
        }
        w.addJavascriptInterface(Bridge(), "A3")
        return w
    }

    private fun rebuildWeb(dead: WebView) {
        if (dead !== web) return
        try { rootView.removeView(dead); dead.destroy() } catch (_: Exception) { }
        web = newWeb()
        rootView.addView(web, 0, FrameLayout.LayoutParams(-1, -1))
        web.loadUrl("$host/assets/www/index.html")
        Toast.makeText(this, "La interfaz se recargó por falta de memoria. Tus capturas están guardadas.", Toast.LENGTH_LONG).show()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("pendingExtra", pendingExtra.toString()); out.putString("pendingKind", pendingKind)
        pendingFile?.let { out.putString("pendingFile", it.name) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(applicationContext)
        savedInstanceState?.let { b ->
            try { pendingExtra = JSONObject(b.getString("pendingExtra") ?: "{}") } catch (_: Exception) { }
            pendingKind = b.getString("pendingKind") ?: ""
            b.getString("pendingFile")?.let { pendingFile = File(File(filesDir, "captures"), it) }
        }
        WebView.setWebContentsDebuggingEnabled(Sec.debug(this))
        Sec.applyWindow(this)
        loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/files/", WebViewAssetLoader.InternalStoragePathHandler(this, capDir))
            .build()

        web = newWeb()
        lockView = buildLockView()
        rootView = FrameLayout(this).apply {
            addView(web, FrameLayout.LayoutParams(-1, -1))
            addView(lockView, FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(rootView)
        lockView.visibility = View.GONE
        // Migra los metadatos antiguos (texto plano) a cifrado antes de cargar la interfaz.
        thread {
            migrated = try { synchronized(io) { Vault.migrate(capDir, a3Data) } } catch (_: Exception) { 0 }
            runOnUiThread { web.loadUrl("$host/assets/www/index.html") }
        }

        ensurePerms(arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) {}
        CrashLog.pending(this)?.let { txt -> showCrash(txt) }
    }

    private fun showCrash(txt: String) {
        val tv = android.widget.TextView(this).apply { text = txt; textSize = 11f; setTextIsSelectable(true); setPadding(40, 20, 40, 20) }
        android.app.AlertDialog.Builder(this)
            .setTitle("a3Des se cerró inesperadamente")
            .setMessage("Copia este detalle y envíalo para corregir el error:")
            .setView(android.widget.ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Copiar") { _, _ ->
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("a3Des falla", txt))
                Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show(); CrashLog.clear(this)
            }
            .setNegativeButton("Cerrar") { _, _ -> CrashLog.clear(this) }
            .show()
    }

    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun ensurePerms(list: Array<String>, then: () -> Unit) {
        val missing = list.filter { !has(it) }
        if (missing.isEmpty()) { refreshLocation(); then() } else { afterPerms = then; perms.launch(missing.toTypedArray()) }
    }

    @SuppressLint("MissingPermission")
    private fun refreshLocation() {
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION) && !has(Manifest.permission.ACCESS_COARSE_LOCATION)) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                lm.getLastKnownLocation(p)?.let { if (lastLoc == null || it.time > lastLoc!!.time) lastLoc = it }
                if (lm.isProviderEnabled(p)) {
                    LocationManagerCompat.getCurrentLocation(lm, p, null as CancellationSignal?, ContextCompat.getMainExecutor(this)) { loc ->
                        if (loc != null && (lastLoc == null || loc.time >= lastLoc!!.time)) lastLoc = loc
                    }
                }
            } catch (_: Exception) { }
        }
    }

    private fun capture(kind: String, extra: String) {
        pendingExtra = try { JSONObject(extra) } catch (e: Exception) { JSONObject() }
        pendingKind = kind
        ensurePerms(arrayOf(Manifest.permission.CAMERA)) {
            internalNav = true
            try { camLauncher.launch(Intent(this, CameraActivity::class.java).putExtra("kind", kind)) }
            catch (e: Exception) { systemCapture(kind) }
        }
    }

    /** Respaldo: cámara del sistema (puede cerrar a3Des en equipos con poca memoria). */
    private fun systemCapture(kind: String) {
        ensurePerms(arrayOf(Manifest.permission.CAMERA)) {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val f = File(capDir, "a3des_${stamp}" + if (kind == "video") ".mp4" else ".jpg")
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            pendingFile = f; pendingKind = kind
            refreshLocation()
            internalNav = true
            try {
                if (kind == "video") takeVid.launch(uri) else takePic.launch(uri)
            } catch (e: Exception) {
                pendingFile = null
                js("window.a3OnCapture&&a3OnCapture(null,'No se encontró una app de cámara')")
            }
        }
    }

    private fun onCaptured(ok: Boolean) {
        val f = pendingFile ?: return
        pendingFile = null
        if (!ok || !f.exists() || f.length() == 0L) {
            f.delete(); js("window.a3OnCapture&&a3OnCapture(null)"); return
        }
        finalizeCapture(f, pendingKind, pendingExtra)
    }

    private fun finalizeCapture(f: File, kind: String, extra: JSONObject) {
        refreshLocation()
        thread {
            val now = Date()
            val o = JSONObject().apply {
                put("id", f.nameWithoutExtension)
                put("name", f.name)
                put("kind", kind)
                put("origen", "a3Des")
                put("url", "$host/files/${f.name}")
                put("sha256", sha256(f))
                put("size", f.length())
                put("time", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(now))
                put("epoch", now.time)
                put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
                put("app", "a3Des $APP_VERSION")
                for (k in extra.keys()) if (!has(k)) put(k, extra.get(k))
                lastLoc?.let {
                    put("lat", it.latitude); put("lon", it.longitude)
                    if (it.hasAccuracy()) put("acc", it.accuracy.toDouble())
                    if (it.hasAltitude()) put("alt", it.altitude)
                    put("locAgeS", (now.time - it.time) / 1000)
                }
            }
            // Firma digital ECDSA del equipo sobre el texto exacto de la ficha (ver Signer.kt).
            Signer.signCapture(o.toString(), o.optString("time"))?.let { o.put("firma", it) }
            Vault.writeText(File(capDir, f.name + ".json"), o.toString())
            runOnUiThread { js("window.a3OnCapture&&a3OnCapture(${o})") }
        }
    }

    private fun sha256(f: File): String = Integrity.sha256(f)

    private fun js(code: String) = web.post { try { web.evaluateJavascript(code, null) } catch (_: Exception) { } }

    private fun safe(name: String): File? {
        val f = File(capDir, name)
        return if (f.canonicalPath.startsWith(capDir.canonicalPath + File.separator) && f.exists()) f else null
    }

    // ================= BLOQUEO CON HUELLA / PIN =================
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildLockView(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setBackgroundColor(Color.parseColor("#16171b"))
        isClickable = true
        setPadding(dp(32), dp(32), dp(32), dp(32))
        addView(TextView(context).apply {
            text = "a3Des"; textSize = 40f; setTextColor(Color.parseColor("#f4eee2"))
            typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        })
        lockMsg = TextView(context).apply {
            text = "Aplicación bloqueada.\nContiene evidencia y datos reservados de casos."
            textSize = 15f; setTextColor(Color.parseColor("#b9b2a5")); gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(28))
        }
        addView(lockMsg)
        addView(Button(context).apply {
            text = "Desbloquear"; textSize = 17f; setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#E8892E"))
            setPadding(dp(28), dp(12), dp(28), dp(12))
            setOnClickListener { if (locked) promptUnlock() }
        })
    }

    private fun deviceSecure(): Boolean =
        (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure

    private fun authDone(ok: Boolean, msg: String) {
        val a = onAuthOk; val b = onAuthFail
        onAuthOk = null; onAuthFail = null
        if (ok) a?.invoke() else b?.invoke(msg)
    }

    /** Pide huella, rostro o el PIN/patrón del teléfono. */
    private fun authenticate(reason: String, ok: () -> Unit, fail: (String) -> Unit) {
        if (authBusy) return
        onAuthOk = ok; onAuthFail = fail
        if (Build.VERSION.SDK_INT < 28) {
            @Suppress("DEPRECATION")
            val i = (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager)
                .createConfirmDeviceCredentialIntent("a3Des", reason)
            if (i == null) { authDone(false, "El teléfono no tiene bloqueo de pantalla"); return }
            authBusy = true; internalNav = true
            try { credLauncher.launch(i) } catch (e: Exception) { authBusy = false; authDone(false, "No se pudo abrir la verificación") }
            return
        }
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("a3Des")
            .setSubtitle(reason)
            .setAllowedAuthenticators(auth)
            .build()
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { authBusy = false; authDone(true, "") }
            override fun onAuthenticationError(code: Int, err: CharSequence) { authBusy = false; authDone(false, err.toString()) }
        })
        authBusy = true
        try { prompt.authenticate(info) } catch (e: Exception) { authBusy = false; authDone(false, e.message ?: "Error de verificación") }
    }

    private fun showLock() {
        locked = true
        web.visibility = View.INVISIBLE
        lockView.visibility = View.VISIBLE
        promptUnlock()
    }

    private fun promptUnlock() {
        if (!deviceSecure()) {
            // Sin PIN/huella configurados no hay con qué verificar: se entra, pero se advierte.
            unlock()
            Toast.makeText(this, "Bloqueo activado, pero el teléfono no tiene PIN ni huella configurados", Toast.LENGTH_LONG).show()
            return
        }
        authenticate("Verifica tu identidad para abrir los casos", { unlock() }, { m -> lockMsg.text = "Aplicación bloqueada.\n$m" })
    }

    private fun unlock() {
        locked = false; unlockedOnce = true
        lockView.visibility = View.GONE
        web.visibility = View.VISIBLE
    }

    override fun onStart() {
        super.onStart()
        Sec.applyWindow(this)
        if (Sec.lock(this) && !locked && !authBusy) {
            val away = System.currentTimeMillis() - bgAt
            val must = !unlockedOnce || (if (internalNav) away > 10 * 60_000L else away >= Sec.timeoutS(this) * 1000L)
            if (must) showLock()
        }
        internalNav = false
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !authBusy) bgAt = System.currentTimeMillis()
    }

    inner class Bridge {
        @JavascriptInterface fun capture(kind: String, extra: String) { runOnUiThread { this@MainActivity.capture(kind, extra) } }

        @JavascriptInterface fun arMeasure(extra: String) {
            runOnUiThread {
                ensurePerms(arrayOf(Manifest.permission.CAMERA)) {
                    pendingExtra = try { JSONObject(extra) } catch (e: Exception) { JSONObject() }
                    internalNav = true
                    arLauncher.launch(Intent(this@MainActivity, ArMeasureActivity::class.java))
                }
            }
        }

        @JavascriptInterface fun scan(extra: String) {
            runOnUiThread {
                ensurePerms(arrayOf(Manifest.permission.CAMERA)) {
                    pendingExtra = try { JSONObject(extra) } catch (e: Exception) { JSONObject() }
                    internalNav = true
                    scanLauncher.launch(Intent(this@MainActivity, ArScanActivity::class.java).putExtra("extra", extra))
                }
            }
        }

        /** Copia un archivo de evidencia a Descargas/a3Des (para llevarlo a la estación). */
        @JavascriptInterface fun exportFile(name: String): String {
            val f = safe(name) ?: return ""
            return try {
                val mime = when { f.name.endsWith(".zip") -> "application/zip"; f.name.endsWith(".mp4") -> "video/mp4"; f.name.endsWith(".png") -> "image/png"; else -> "image/jpeg" }
                if (Build.VERSION.SDK_INT >= 29) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, f.name); put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/a3Des")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return ""
                    contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
                    "Descargas/a3Des/${f.name}"
                } else {
                    val d = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "a3Des").apply { mkdirs() }
                    f.copyTo(File(d, f.name), true); d.absolutePath + "/" + f.name
                }
            } catch (e: Exception) { "" }
        }

        // ---- casos ----
        @JavascriptInterface fun casesGet(): String = synchronized(io) {
            File(a3Data, "cases.json").let { if (it.exists()) try { Vault.readText(it) } catch (e: Exception) { "[]" } else "[]" }
        }
        @JavascriptInterface fun casesPut(json: String) { synchronized(io) { Vault.writeText(File(a3Data, "cases.json"), json) } }

        // ---- bitacora: archivo de solo-agregar por caso ----
        private fun logFile(caseId: String): File? {
            if (!caseId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) return null
            return File(a3Data, "log_$caseId.jsonl")
        }
        @JavascriptInterface fun logAppend(caseId: String, line: String): Boolean {
            val f = logFile(caseId) ?: return false
            return try {
                // Firma el registro: cubre su huella encadenada (y con ella todo lo anterior).
                val signed = try {
                    val o = JSONObject(line)
                    val h = o.optString("hash")
                    if (h.length == 64 && o.has("i")) Signer.sign(Signer.logMsg(caseId, o.optInt("i"), h))?.let {
                        o.put("firma", JSONObject().put("clave", Signer.keyId).put("sig", it)).toString()
                    } ?: line else line
                } catch (_: Exception) { line }
                val enc = Vault.encLine(signed.replace("\n", " "))
                synchronized(io) { java.io.FileOutputStream(f, true).use { it.write((enc + "\n").toByteArray()); it.fd.sync() } }
                true
            } catch (e: Exception) { false }
        }
        @JavascriptInterface fun logRead(caseId: String): String {
            val f = logFile(caseId) ?: return "[]"
            if (!f.exists()) return "[]"
            val arr = JSONArray()
            val lines = synchronized(io) { f.readLines() }
            lines.filter { it.isNotBlank() }.forEach {
                try { arr.put(JSONObject(Vault.decLine(it))) }
                catch (_: Exception) { arr.put(JSONObject().put("corrupt", it.take(200)).put("cifrado", it.startsWith("A3E1:"))) }
            }
            return arr.toString()
        }

        // ---- informe: imprimir / guardar como PDF ----
        @JavascriptInterface fun print(html: String, title: String) {
            runOnUiThread {
                internalNav = true
                val w = WebView(this@MainActivity)
                w.settings.javaScriptEnabled = false
                w.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        loader.shouldInterceptRequest(request.url)
                    override fun onPageFinished(view: WebView, url: String) {
                        val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
                        val attrs = PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.NA_LETTER).build()
                        pm.print(title, view.createPrintDocumentAdapter(title), attrs)
                    }
                }
                printWeb = w
                w.loadDataWithBaseURL("$host/assets/www/", html, "text/html", "utf-8", null)
            }
        }

        @JavascriptInterface fun info(): String {
            val ar = try { ArCoreApk.getInstance().checkAvailability(this@MainActivity).name } catch (e: Exception) { "ERROR" }
            return JSONObject().apply {
                put("native", true)
                put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                put("android", Build.VERSION.RELEASE)
                put("sdk", Build.VERSION.SDK_INT)
                put("arcore", ar)
                put("version", APP_VERSION)
            }.toString()
        }

        @JavascriptInterface fun list(): String {
            val arr = JSONArray()
            capDir.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.name }?.forEach {
                try {
                    // caché en memoria: descifrar cada ficha en cada render sería lento con cientos de capturas
                    val stamp = it.lastModified() to it.length()
                    val hit = sideCache[it.name]
                    val txt = if (hit != null && hit.first == stamp) hit.second else Vault.readText(it).also { t -> sideCache[it.name] = stamp to t }
                    arr.put(JSONObject(txt))
                } catch (_: Exception) { }
            }
            return arr.toString()
        }

        @JavascriptInterface fun verify(name: String): String = safe(name)?.let { sha256(it) } ?: ""

        @JavascriptInterface fun share(name: String) {
            val f = safe(name) ?: return
            runOnUiThread {
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", f)
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = when { f.name.endsWith(".mp4") -> "video/mp4"; f.name.endsWith(".zip") -> "application/zip"; f.name.endsWith(".png") -> "image/png"; else -> "image/jpeg" }
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                internalNav = true
                startActivity(Intent.createChooser(i, "Compartir evidencia"))
            }
        }

        @JavascriptInterface fun shareText(text: String) {
            runOnUiThread {
                val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                internalNav = true
                startActivity(Intent.createChooser(i, "Compartir"))
            }
        }

        @JavascriptInterface fun copy(text: String) {
            runOnUiThread {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("a3Des", text))
            }
        }

        /**
         * Guarda una imagen generada en la app (captura del visor 3D) como evidencia sellada:
         * archivo original en capturas, huella SHA-256, ficha cifrada y firma ECDSA, igual que una foto.
         * Devuelve el nombre del archivo o "" si falla. El resultado llega también por a3OnCapture.
         */
        @JavascriptInterface fun saveCapture(kind: String, base64: String, extra: String): String {
            return try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                val png = bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()
                val jpg = bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
                if (!png && !jpg) return ""
                val k = if (kind.matches(Regex("[a-z]{2,12}"))) kind else "visor"
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
                val f = File(capDir, "a3des_${k}_${stamp}" + if (png) ".png" else ".jpg")
                java.io.FileOutputStream(f).use { it.write(bytes); it.fd.sync() }
                val ex = try { JSONObject(extra) } catch (_: Exception) { JSONObject() }
                runOnUiThread { finalizeCapture(f, k, ex) }
                f.name
            } catch (e: Exception) { "" }
        }

        @JavascriptInterface fun saveFile(name: String, mime: String, base64: String): String =
            try { saveBytes(name, mime, Base64.decode(base64, Base64.DEFAULT)) } catch (e: Exception) { "" }

        // ---- firma digital ----
        private fun readSide(name: String): JSONObject? = try {
            safe(name)?.let { JSONObject(Vault.readText(File(capDir, it.name + ".json"))) }
        } catch (_: Exception) { null }

        /** Verifica huella y firma de una captura. */
        @JavascriptInterface fun sigCheck(name: String): String {
            val side = readSide(name) ?: return JSONObject().put("estado", "error").put("texto", "No se pudo leer la ficha de la captura.").toString()
            val h = safe(name)?.let { sha256(it) }
            return Signer.checkCapture(side, h).put("sha256", h ?: "").toString()
        }

        /** Verifica las firmas de toda la bitácora de un caso. */
        @JavascriptInterface fun logSigCheck(caseId: String): String {
            val f = logFile(caseId) ?: return "{}"
            Signer.available
            var n = 0; var ok = 0; var none = 0; var other = 0; val bad = JSONArray()
            if (f.exists()) synchronized(io) { f.readLines() }.filter { it.isNotBlank() }.forEach { l ->
                n++
                try {
                    val o = JSONObject(Vault.decLine(l))
                    val fi = o.optJSONObject("firma")
                    when {
                        fi == null -> none++
                        fi.optString("clave") != Signer.keyId -> other++
                        Signer.verify(Signer.logMsg(caseId, o.optInt("i"), o.optString("hash")), fi.optString("sig")) -> ok++
                        else -> bad.put(o.optInt("i"))
                    }
                } catch (_: Exception) { bad.put(n - 1) }
            }
            return JSONObject().put("n", n).put("validas", ok).put("sinFirma", none).put("otraClave", other)
                .put("invalidas", bad).put("clave", Signer.keyId).toString()
        }

        @JavascriptInterface fun sigInfo(): String =
            Signer.publicInfo("${Build.MANUFACTURER} ${Build.MODEL}").also { it.remove("atestacion") }
                .put("disponible", Signer.available).put("atestada", Signer.attested).toString()

        /** Guarda en Descargas/a3Des la clave pública (PEM) y su ficha con la cadena de atestación. */
        @JavascriptInterface fun exportKey(): String {
            if (!Signer.available) return ""
            val id = Signer.keyId.take(12)
            val pem = saveBytes("a3des_clave_publica_$id.pem", "application/x-pem-file", Signer.pubPem().toByteArray())
            val js = saveBytes("a3des_clave_publica_$id.json", "application/json",
                Signer.publicInfo("${Build.MANUFACTURER} ${Build.MODEL}").toString(2).toByteArray())
            return if (pem.isNotEmpty() && js.isNotEmpty()) "$pem (y su ficha .json)" else ""
        }

        /** Guarda junto al original un archivo .firma.json para verificarlo fuera de la app. */
        @JavascriptInterface fun exportSig(name: String): String {
            val side = readSide(name) ?: return ""
            val fi = side.optJSONObject("firma") ?: return ""
            val o = JSONObject().put("archivo", name).put("sha256", side.optString("sha256")).put("firma", fi)
                .put("verificar", "python verificar_firma.py $name $name.firma.json [--clave clave.pem]")
            return saveBytes("$name.firma.json", "application/json", o.toString(2).toByteArray())
        }

        private fun saveBytes(name: String, mime: String, bytes: ByteArray): String {
            return try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name)
                        put(MediaStore.Downloads.MIME_TYPE, mime)
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/a3Des")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return ""
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    "Descargas/a3Des/$name"
                } else {
                    val dir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "a3Des").apply { mkdirs() }
                    File(dir, name).writeBytes(bytes)
                    dir.absolutePath + "/" + name
                }
            } catch (e: Exception) { "" }
        }

        @JavascriptInterface fun immersive(on: Boolean) {
            runOnUiThread {
                val c = WindowCompat.getInsetsController(window, web)
                if (on) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    c.hide(WindowInsetsCompat.Type.systemBars())
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    c.show(WindowInsetsCompat.Type.systemBars())
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        // ---- seguridad ----
        @JavascriptInterface fun secGet(): String {
            val bm = BiometricManager.from(this@MainActivity)
            val bio = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
            return JSONObject().apply {
                put("lock", Sec.lock(this@MainActivity))
                put("secure", Sec.secure(this@MainActivity))
                put("timeout", Sec.timeoutS(this@MainActivity))
                put("debug", Sec.debug(this@MainActivity))
                put("deviceSecure", deviceSecure())
                put("biometric", bio)
                put("vault", Vault.available)
                put("vaultHw", Vault.hardware)
                Vault.error?.let { put("vaultError", it) }
                put("migrated", migrated)
                put("firma", Signer.available)
                put("firmaHw", Signer.hardware)
                put("firmaClave", Signer.keyId)
                put("firmaAtestada", Signer.attested)
                Signer.error?.let { put("firmaError", it) }
            }.toString()
        }

        /** Cambia la configuración; activar o desactivar el bloqueo exige verificar identidad. */
        @JavascriptInterface fun secSet(json: String) {
            val o = try { JSONObject(json) } catch (e: Exception) { return }
            runOnUiThread {
                fun reply(ok: Boolean, msg: String) = js("window.a3OnSec&&a3OnSec(${JSONObject().put("ok", ok).put("msg", msg)})")
                fun applyRest() {
                    Sec.set(this@MainActivity,
                        secure = if (o.has("secure")) o.optBoolean("secure") else null,
                        timeoutS = if (o.has("timeout")) o.optInt("timeout", 60) else null,
                        debug = if (o.has("debug")) o.optBoolean("debug") else null)
                    Sec.applyWindow(this@MainActivity)
                    if (o.has("debug")) WebView.setWebContentsDebuggingEnabled(o.optBoolean("debug"))
                }
                val wantLock = if (o.has("lock")) o.optBoolean("lock") else null
                if (wantLock == null || wantLock == Sec.lock(this@MainActivity)) { applyRest(); reply(true, "Configuración guardada"); return@runOnUiThread }
                if (!deviceSecure()) { reply(false, "Primero configura un PIN, patrón o huella en los ajustes del teléfono"); return@runOnUiThread }
                authenticate(if (wantLock) "Confirma para activar el bloqueo" else "Confirma para desactivar el bloqueo", {
                    Sec.set(this@MainActivity, lock = wantLock); unlockedOnce = true; applyRest()
                    reply(true, if (wantLock) "Bloqueo activado" else "Bloqueo desactivado")
                }, { m -> reply(false, "No se cambió el bloqueo: $m") })
            }
        }

        @JavascriptInterface fun lockNow() { runOnUiThread { if (Sec.lock(this@MainActivity)) showLock() } }

        @JavascriptInterface fun toast(text: String) {
            runOnUiThread { Toast.makeText(this@MainActivity, text, Toast.LENGTH_SHORT).show() }
        }
    }
}
