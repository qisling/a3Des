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
import androidx.activity.ComponentActivity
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

class MainActivity : ComponentActivity() {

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

    private val takePic = registerForActivityResult(ActivityResultContracts.TakePicture()) { onCaptured(it) }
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
        finalizeCapture(File(capDir, name), "scan", ex)
    }
    private val pickFiles = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        fileCb = null
    }
    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshLocation()
        afterPerms?.invoke(); afterPerms = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebView.setWebContentsDebuggingEnabled(true)
        loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/files/", WebViewAssetLoader.InternalStoragePathHandler(this, capDir))
            .build()

        web = WebView(this)
        setContentView(web)
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            setGeolocationEnabled(true)
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == "appassets.androidplatform.net") return false
                return try { startActivity(Intent(Intent.ACTION_VIEW, request.url)); true } catch (e: Exception) { true }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCb?.onReceiveValue(null)
                fileCb = cb
                val intent = params.createIntent().apply {
                    if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                return try { pickFiles.launch(intent); true } catch (e: Exception) { fileCb = null; false }
            }
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                callback.invoke(origin, true, false)
            }
        }
        web.addJavascriptInterface(Bridge(), "A3")
        web.loadUrl("$host/assets/www/index.html")

        ensurePerms(arrayOf(Manifest.permission.CAMERA, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) {}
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
        ensurePerms(arrayOf(Manifest.permission.CAMERA)) {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val f = File(capDir, "a3des_${stamp}" + if (kind == "video") ".mp4" else ".jpg")
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            pendingFile = f; pendingKind = kind
            refreshLocation()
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
                put("app", "a3Des 0.4")
                for (k in extra.keys()) if (!has(k)) put(k, extra.get(k))
                lastLoc?.let {
                    put("lat", it.latitude); put("lon", it.longitude)
                    if (it.hasAccuracy()) put("acc", it.accuracy.toDouble())
                    if (it.hasAltitude()) put("alt", it.altitude)
                    put("locAgeS", (now.time - it.time) / 1000)
                }
            }
            File(capDir, f.name + ".json").writeText(o.toString())
            runOnUiThread { js("window.a3OnCapture&&a3OnCapture(${o})") }
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = ins.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun js(code: String) = web.post { web.evaluateJavascript(code, null) }

    private fun safe(name: String): File? {
        val f = File(capDir, name)
        return if (f.canonicalPath.startsWith(capDir.canonicalPath + File.separator) && f.exists()) f else null
    }

    inner class Bridge {
        @JavascriptInterface fun capture(kind: String, extra: String) { runOnUiThread { capture(kind, extra) } }

        @JavascriptInterface fun arMeasure(extra: String) {
            runOnUiThread {
                ensurePerms(arrayOf(Manifest.permission.CAMERA)) {
                    pendingExtra = try { JSONObject(extra) } catch (e: Exception) { JSONObject() }
                    arLauncher.launch(Intent(this@MainActivity, ArMeasureActivity::class.java))
                }
            }
        }

        @JavascriptInterface fun scan(extra: String) {
            runOnUiThread {
                ensurePerms(arrayOf(Manifest.permission.CAMERA)) {
                    pendingExtra = try { JSONObject(extra) } catch (e: Exception) { JSONObject() }
                    scanLauncher.launch(Intent(this@MainActivity, ArScanActivity::class.java).putExtra("extra", extra))
                }
            }
        }

        /** Copia un archivo de evidencia a Descargas/a3Des (para llevarlo a la estación). */
        @JavascriptInterface fun exportFile(name: String): String {
            val f = safe(name) ?: return ""
            return try {
                val mime = when { f.name.endsWith(".zip") -> "application/zip"; f.name.endsWith(".mp4") -> "video/mp4"; else -> "image/jpeg" }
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
        @JavascriptInterface fun casesGet(): String = File(a3Data, "cases.json").let { if (it.exists()) it.readText() else "[]" }
        @JavascriptInterface fun casesPut(json: String) {
            val f = File(a3Data, "cases.json"); val tmp = File(a3Data, "cases.json.tmp")
            tmp.writeText(json); tmp.renameTo(f)
        }

        // ---- bitacora: archivo de solo-agregar por caso ----
        private fun logFile(caseId: String): File? {
            if (!caseId.matches(Regex("[A-Za-z0-9_-]{1,64}"))) return null
            return File(a3Data, "log_$caseId.jsonl")
        }
        @JavascriptInterface fun logAppend(caseId: String, line: String): Boolean {
            val f = logFile(caseId) ?: return false
            return try { java.io.FileOutputStream(f, true).use { it.write((line.replace("\n", " ") + "\n").toByteArray()); it.fd.sync() }; true } catch (e: Exception) { false }
        }
        @JavascriptInterface fun logRead(caseId: String): String {
            val f = logFile(caseId) ?: return "[]"
            if (!f.exists()) return "[]"
            val arr = JSONArray()
            f.readLines().filter { it.isNotBlank() }.forEach { try { arr.put(JSONObject(it)) } catch (_: Exception) { arr.put(JSONObject().put("corrupt", it)) } }
            return arr.toString()
        }

        // ---- informe: imprimir / guardar como PDF ----
        @JavascriptInterface fun print(html: String, title: String) {
            runOnUiThread {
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
                put("version", "0.4")
            }.toString()
        }

        @JavascriptInterface fun list(): String {
            val arr = JSONArray()
            capDir.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.name }?.forEach {
                try { arr.put(JSONObject(it.readText())) } catch (_: Exception) { }
            }
            return arr.toString()
        }

        @JavascriptInterface fun verify(name: String): String = safe(name)?.let { sha256(it) } ?: ""

        @JavascriptInterface fun share(name: String) {
            val f = safe(name) ?: return
            runOnUiThread {
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", f)
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = when { f.name.endsWith(".mp4") -> "video/mp4"; f.name.endsWith(".zip") -> "application/zip"; else -> "image/jpeg" }
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(i, "Compartir evidencia"))
            }
        }

        @JavascriptInterface fun shareText(text: String) {
            runOnUiThread {
                val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
                startActivity(Intent.createChooser(i, "Compartir"))
            }
        }

        @JavascriptInterface fun copy(text: String) {
            runOnUiThread {
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("a3Des", text))
            }
        }

        @JavascriptInterface fun saveFile(name: String, mime: String, base64: String): String {
            return try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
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

        @JavascriptInterface fun toast(text: String) {
            runOnUiThread { Toast.makeText(this@MainActivity, text, Toast.LENGTH_SHORT).show() }
        }
    }
}
