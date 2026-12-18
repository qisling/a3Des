package cl.a3des.app

import android.app.Activity
import android.content.Intent
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.google.ar.core.ArCoreApk
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.min

/**
 * Escaneo guiado: captura fotogramas nítidos con la pose métrica de ARCore,
 * intrínsecos de cámara y puntos 3D, y los empaqueta con huellas SHA-256
 * para reconstruir el sitio en 3D (fotogrametría / Gaussian splatting).
 *
 * Control de calidad (v0.7): cada fotograma candidato se mide sobre el plano Y
 * (nitidez = varianza del Laplaciano; luminancia media; fracción de píxeles
 * saturados y negros). Se descartan los movidos, oscuros o sobreexpuestos, y
 * se guían los movimientos con un anillo de cobertura (direcciones e
 * inclinaciones ya fotografiadas). Hay límites de fotos, tiempo, disco y memoria.
 */
class ArScanActivity : ComponentActivity(), GLSurfaceView.Renderer {

    companion object {
        const val MAX_FRAMES = 500                     // fotos por escaneo
        const val MAX_MS = 25 * 60_000L                // tiempo activo de escaneo
        const val MIN_FREE = 400L * 1024 * 1024        // espacio libre mínimo para seguir
        const val MIN_HEAP = 48L * 1024 * 1024         // memoria libre mínima de la app
        const val MAX_POINTS = 300_000
        const val SHARP_MIN = 8.0                      // nitidez mínima absoluta (var. Laplaciano)
        const val SHARP_OK = 1000.0                    // sobre esto se acepta siempre
    }

    private lateinit var glView: GLSurfaceView
    private lateinit var status: TextView
    private lateinit var counter: TextView
    private lateinit var pauseBtn: Button
    private lateinit var info: TextView
    private lateinit var cov: CoverageView
    private var session: Session? = null
    private var installRequested = false
    private var texSet = false
    private var geomDirty = true
    private var vw = 1
    private var vh = 1
    private val bg = ArMeasureActivity.BackgroundRenderer()
    private val io = Executors.newSingleThreadExecutor()

    private lateinit var dir: File
    private lateinit var framesDir: File
    private val frames = JSONArray()
    private val points = HashMap<Int, FloatArray>()
    private var lastPose: Pose? = null
    private var lastT = 0L
    private var intr: JSONObject? = null
    @Volatile private var paused = false
    @Volatile private var finishing = false
    @Volatile private var busy = false
    private var n = 0
    private val started = Date()

    // --- calidad ---
    private val sharpHist = ArrayDeque<Double>()        // nitidez de los últimos candidatos
    private var rejBlur = 0; private var rejDark = 0; private var rejBright = 0; private var rejFast = 0
    private var lastReject = ""; private var lastRejectT = 0L
    private var prevPose: Pose? = null; private var prevPoseT = 0L
    private var speedLin = 0f; private var speedAng = 0f  // m/s y °/s suavizados
    private var activeMs = 0L; private var lastTick = 0L
    private var limit: String? = null
    private var az0: Double? = null
    private val azBins = IntArray(12)                    // dirección de la vista (30° c/u), relativa a la primera foto
    private val pitchBins = IntArray(3)                  // 0 cenital/picado, 1 oblicua, 2 horizontal o hacia arriba

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Sec.applyWindow(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(started)
        dir = File(cacheDir, "scan_$stamp").apply { mkdirs() }
        framesDir = File(dir, "frames").apply { mkdirs() }

        val root = FrameLayout(this)
        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true; setEGLContextClientVersion(2); setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(this@ArScanActivity); renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; setPadding(32, 24, 32, 24); setBackgroundColor(Color.argb(170, 16, 17, 22))
            text = "Mueve el teléfono lentamente para iniciar el seguimiento."
        }
        counter = TextView(this).apply {
            setTextColor(Color.rgb(244, 238, 226)); textSize = 34f; paint.isFakeBoldText = true; setPadding(32, 8, 32, 8)
            setShadowLayer(8f, 0f, 2f, Color.BLACK); text = "0"
        }
        info = TextView(this).apply {
            setTextColor(Color.rgb(244, 238, 226)); textSize = 12f; setPadding(24, 8, 24, 8)
            setShadowLayer(6f, 0f, 1f, Color.BLACK); gravity = Gravity.END
        }
        cov = CoverageView(this, azBins, pitchBins)
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END
            val d = resources.displayMetrics.density
            addView(counter, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END })
            addView(cov, LinearLayout.LayoutParams((112 * d).toInt(), (132 * d).toInt()).apply { gravity = Gravity.END; setMargins(0, 0, (12 * d).toInt(), 0) })
            addView(info, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END })
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(16, 16, 16, 40); setBackgroundColor(Color.argb(150, 16, 17, 22))
        }
        fun btn(t: String, main: Boolean, f: (Button) -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; textSize = 14f
            setTextColor(if (main) Color.WHITE else Color.rgb(22, 23, 27))
            setBackgroundColor(if (main) Color.rgb(232, 137, 46) else Color.rgb(244, 238, 226))
            setOnClickListener { f(this) }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(8, 0, 8, 0) }
        }
        pauseBtn = btn("Pausar", false) { paused = !paused; if (!paused) limit = null; it.text = if (paused) "Seguir" else "Pausar" }
        bar.addView(pauseBtn)
        bar.addView(btn("Terminar y sellar", true) { finishScan() })
        bar.addView(btn("Cancelar", false) { dir.deleteRecursively(); setResult(Activity.RESULT_CANCELED); finish() })
        root.addView(glView)
        root.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        root.addView(side, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.END))
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun toast(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_LONG).show() }
    private fun setStatus(t: String) = runOnUiThread { if (status.text != t) status.text = t }

    override fun onResume() {
        super.onResume()
        if (session == null) {
            try {
                if (ArCoreApk.getInstance().requestInstall(this, !installRequested) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) { installRequested = true; return }
                val s = Session(this)
                // Imagen de CPU con la mayor resolución disponible
                s.getSupportedCameraConfigs(CameraConfigFilter(s)).maxByOrNull { it.imageSize.width * it.imageSize.height }?.let { s.cameraConfig = it }
                val c = Config(s)
                c.focusMode = Config.FocusMode.AUTO
                c.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                c.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                if (s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) c.depthMode = Config.DepthMode.AUTOMATIC
                s.configure(c)
                session = s
            } catch (e: Exception) {
                toast("Este equipo no puede usar realidad aumentada: ${e.javaClass.simpleName}")
                setResult(Activity.RESULT_CANCELED); finish(); return
            }
        }
        try { session?.resume() } catch (e: Exception) { toast("No se pudo abrir la cámara."); finish(); return }
        glView.onResume(); geomDirty = true
    }

    override fun onPause() { super.onPause(); glView.onPause(); session?.pause() }
    override fun onDestroy() { super.onDestroy(); session?.close(); session = null; io.shutdown() }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) { GLES20.glClearColor(0f, 0f, 0f, 1f); bg.create(); texSet = false }
    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { vw = width; vh = height; GLES20.glViewport(0, 0, width, height); geomDirty = true }

    @Suppress("DEPRECATION")
    private fun rotation(): Int = if (Build.VERSION.SDK_INT >= 30) display?.rotation ?: Surface.ROTATION_0 else windowManager.defaultDisplay.rotation

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val s = session ?: return
        if (!texSet) { s.setCameraTextureName(bg.tex); texSet = true }
        if (geomDirty) { s.setDisplayGeometry(rotation(), vw, vh); geomDirty = false }
        val frame: Frame = try { s.update() } catch (e: Exception) { return }
        bg.draw(frame)
        val cam = frame.camera
        val now = System.currentTimeMillis()
        if (cam.trackingState != TrackingState.TRACKING) {
            lastTick = 0L; prevPose = null
            setStatus(when (cam.trackingFailureReason) {
                TrackingFailureReason.INSUFFICIENT_LIGHT -> "Seguimiento perdido: poca luz. Enciende luces o usa una linterna y vuelve a una zona ya vista."
                TrackingFailureReason.EXCESSIVE_MOTION -> "Seguimiento perdido: movimiento muy rápido. Detente y vuelve lentamente a una zona ya vista."
                TrackingFailureReason.INSUFFICIENT_FEATURES -> "Seguimiento perdido: superficie sin detalle. Apunta a zonas con textura (bordes, muebles, objetos)."
                TrackingFailureReason.CAMERA_UNAVAILABLE -> "La cámara no está disponible. Cierra otras apps que la usen."
                else -> "Seguimiento perdido: vuelve lentamente a una zona ya vista, con buena luz y textura."
            }); return
        }
        // velocidad del equipo (suavizada) para advertir antes de que las fotos salgan movidas
        val pose = cam.pose
        prevPose?.let { pp ->
            val dt = (now - prevPoseT) / 1000f
            if (dt in 0.01f..0.5f) {
                speedLin = 0.8f * speedLin + 0.2f * dist(pp, pose) / dt
                speedAng = 0.8f * speedAng + 0.2f * angle(pp, pose) / dt
            }
        }
        prevPose = pose; prevPoseT = now
        if (finishing || paused) { lastTick = 0L; if (paused) setStatus(limit?.let { "Límite alcanzado: $it. Toca Terminar y sellar." } ?: "En pausa."); return }
        if (lastTick > 0) activeMs += now - lastTick
        lastTick = now
        checkLimits()?.let { limit = it; paused = true; runOnUiThread { pauseBtn.text = "Seguir" }; toast("Límite alcanzado: $it"); return }

        // Puntos 3D de ARCore (semilla para la reconstrucción)
        try {
            frame.acquirePointCloud().use { pc ->
                val ids = pc.ids; val p = pc.points
                var i = 0
                while (i < ids.limit() && points.size < MAX_POINTS) {
                    if (p.get(i * 4 + 3) > 0.3f) points[ids.get(i)] = floatArrayOf(p.get(i * 4), p.get(i * 4 + 1), p.get(i * 4 + 2))
                    i++
                }
            }
        } catch (_: Exception) { }

        val tooFast = speedLin > 0.7f || speedAng > 70f
        val lp = lastPose
        val moved = lp == null || dist(lp, pose) > 0.12f || angle(lp, pose) > 10f
        if (moved && !busy && now - lastT > 350) {
            if (tooFast) { rejFast++; reject("Muy rápido: muévete más lento", now); lastT = now }
            else {
                val img: Image = try { frame.acquireCameraImage() } catch (e: Exception) { null } ?: return
                val q = measure(img)
                val verdict = judge(q)
                if (verdict != null) { img.close(); reject(verdict, now); lastT = now - 150 }
                else {
                    busy = true; lastPose = pose; lastT = now; n++
                    val idx = n
                    if (intr == null) {
                        val ci = cam.imageIntrinsics
                        intr = JSONObject().put("fx", ci.focalLength[0].toDouble()).put("fy", ci.focalLength[1].toDouble())
                            .put("cx", ci.principalPoint[0].toDouble()).put("cy", ci.principalPoint[1].toDouble())
                            .put("width", ci.imageDimensions[0]).put("height", ci.imageDimensions[1])
                    }
                    // Copia en bloque de los planos (rápida) y cierre inmediato de la imagen; la conversión
                    // píxel a píxel y la compresión JPEG se hacen fuera del hilo de render para no congelar el seguimiento.
                    val raw = copyPlanes(img); val w = img.width; val h = img.height; img.close()
                    val name = String.format(Locale.US, "f_%04d.jpg", idx)
                    val rq = pose.rotationQuaternion; val t = pose.translation
                    frames.put(JSONObject().put("file", "frames/$name").put("t", frame.timestamp)
                        .put("tx", t[0].toDouble()).put("ty", t[1].toDouble()).put("tz", t[2].toDouble())
                        .put("qx", rq[0].toDouble()).put("qy", rq[1].toDouble()).put("qz", rq[2].toDouble()).put("qw", rq[3].toDouble())
                        .put("q", JSONObject().put("sharp", r1(q[0])).put("luma", r1(q[1])).put("clip_hi", r3(q[2])).put("clip_lo", r3(q[3]))))
                    addCoverage(pose)
                    io.execute {
                        try { val nv21 = toNv21(raw, w, h); FileOutputStream(File(framesDir, name)).use { YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 93, it) } }
                        finally { busy = false }
                    }
                    runOnUiThread { counter.text = idx.toString(); cov.invalidate() }
                }
            }
        }
        updateInfo()
        setStatus(guide(now, tooFast))
    }

    private fun r1(v: Double) = Math.round(v * 10) / 10.0
    private fun r3(v: Double) = Math.round(v * 1000) / 1000.0

    private fun reject(why: String, now: Long) { lastReject = why; lastRejectT = now }

    /**
     * Mide la calidad sobre el plano Y (luminancia) en una grilla de muestras:
     * [0] varianza del Laplaciano (4-vecinos, a resolución completa), [1] luminancia media 0–255,
     * [2] fracción de píxeles saturados (≥ 250), [3] fracción de píxeles negros (≤ 12).
     */
    private fun measure(img: Image): DoubleArray {
        val pl = img.planes[0]; val b = pl.buffer; val rs = pl.rowStride; val ps = pl.pixelStride
        val w = img.width; val h = img.height
        val step = maxOf(2, w / 320)
        val x0 = w / 10; val x1 = w - w / 10; val y0 = h / 10; val y1 = h - h / 10
        var sum = 0.0; var sum2 = 0.0; var lum = 0.0; var hi = 0; var lo = 0; var cnt = 0
        var y = maxOf(1, y0)
        while (y < minOf(h - 1, y1)) {
            var x = maxOf(1, x0)
            val row = y * rs
            while (x < minOf(w - 1, x1)) {
                val c = b.get(row + x * ps).toInt() and 0xff
                val l = 4 * c - (b.get(row - rs + x * ps).toInt() and 0xff) - (b.get(row + rs + x * ps).toInt() and 0xff) -
                    (b.get(row + (x - 1) * ps).toInt() and 0xff) - (b.get(row + (x + 1) * ps).toInt() and 0xff)
                sum += l; sum2 += l.toDouble() * l; lum += c
                if (c >= 250) hi++ else if (c <= 12) lo++
                cnt++; x += step
            }
            y += step
        }
        if (cnt == 0) return doubleArrayOf(0.0, 0.0, 0.0, 0.0)
        val m = sum / cnt
        return doubleArrayOf(sum2 / cnt - m * m, lum / cnt, hi.toDouble() / cnt, lo.toDouble() / cnt)
    }

    /** Devuelve el motivo de rechazo, o null si el fotograma sirve. El umbral de nitidez se adapta a la escena. */
    private fun judge(q: DoubleArray): String? {
        val sharp = q[0]; val luma = q[1]; val hi = q[2]; val lo = q[3]
        sharpHist.addLast(sharp); while (sharpHist.size > 20) sharpHist.removeFirst()
        if (luma < 40 || lo > 0.45) { rejDark++; return "Muy oscuro: agrega luz (linterna o luces del lugar)" }
        if (luma > 225 || hi > 0.30) { rejBright++; return "Sobreexpuesto: evita reflejos y la luz directa" }
        val med = sharpHist.sorted()[sharpHist.size / 2]
        val thr = maxOf(SHARP_MIN, if (sharpHist.size >= 5) 0.45 * med else 0.0)
        if (sharp < thr && sharp < SHARP_OK) { rejBlur++; return "Foto movida o desenfocada: detente un instante" }
        return null
    }

    private fun addCoverage(pose: Pose) {
        val q = pose.rotationQuaternion
        val qx = q[0].toDouble(); val qy = q[1].toDouble(); val qz = q[2].toDouble(); val qw = q[3].toDouble()
        // dirección de la vista = -Z de la cámara en el mundo
        val fx = -(2 * (qx * qz + qy * qw)); val fy = -(2 * (qy * qz - qx * qw)); val fz = -(1 - 2 * (qx * qx + qy * qy))
        val az = Math.toDegrees(atan2(fx, -fz))
        val a0 = az0 ?: az.also { az0 = it }
        val rel = ((az - a0) % 360 + 360 + 15) % 360
        azBins[(rel / 30).toInt().coerceIn(0, 11)]++
        val pitch = Math.toDegrees(asin(fy.coerceIn(-1.0, 1.0)))
        pitchBins[if (pitch < -50) 0 else if (pitch < -15) 1 else 2]++
    }

    private fun coverage(): Int = azBins.count { it >= 2 } * 100 / 12

    private fun checkLimits(): String? {
        if (n >= MAX_FRAMES) return "$MAX_FRAMES fotos"
        if (activeMs >= MAX_MS) return "${MAX_MS / 60000} minutos de escaneo"
        if (cacheDir.usableSpace < MIN_FREE) return "poco espacio libre en el teléfono"
        val rt = Runtime.getRuntime()
        if (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()) < MIN_HEAP) return "memoria del teléfono"
        return null
    }

    private fun updateInfo() {
        val s = activeMs / 1000
        val rej = rejBlur + rejDark + rejBright + rejFast
        val t = String.format(Locale.US, "%d:%02d · cobertura %d%%%s", s / 60, s % 60, coverage(), if (rej > 0) "\ndescartadas $rej" else "")
        runOnUiThread { if (info.text != t) info.text = t }
    }

    private fun guide(now: Long, tooFast: Boolean): String {
        if (now - lastRejectT < 1500 && lastReject.isNotEmpty()) return "Descartada · $lastReject."
        if (tooFast) return "Más lento: el movimiento rápido produce fotos movidas."
        if (n >= MAX_FRAMES - 25) return "Quedan ${MAX_FRAMES - n} fotos. Completa lo que falte y toca Terminar y sellar."
        if (activeMs >= MAX_MS - 120000) return "Quedan menos de 2 minutos de escaneo. Completa y toca Terminar y sellar."
        if (n < 15) return "Recorre el sitio lentamente alrededor de las evidencias. La app toma las fotos sola."
        if (n >= 20 && pitchBins[0] < maxOf(3, n / 10)) return "Faltan vistas cenitales: fotografía también mirando hacia abajo, desde más alto."
        if (n >= 20 && coverage() < 50) return "Rodea la escena: faltan direcciones (sectores grises del anillo)."
        if (n >= 30 && pitchBins[2] < 3) return "Agrega algunas vistas horizontales de muros y muebles cercanos."
        if (n < 60) return "Bien. Captura también desde más alto y más bajo, y acércate a cada evidencia."
        return "Cobertura buena ($n fotos, ${coverage()}%). Revisa rincones y luego toca Terminar y sellar."
    }

    private fun dist(a: Pose, b: Pose): Float { val dx = a.tx() - b.tx(); val dy = a.ty() - b.ty(); val dz = a.tz() - b.tz(); return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz) }
    private fun angle(a: Pose, b: Pose): Float {
        val qa = a.rotationQuaternion; val qb = b.rotationQuaternion
        val dot = abs(qa[0] * qb[0] + qa[1] * qb[1] + qa[2] * qb[2] + qa[3] * qb[3])
        return Math.toDegrees(2.0 * acos(min(1f, dot).toDouble())).toFloat()
    }

    private class Plane(val data: ByteArray, val rs: Int, val ps: Int)

    /** Copia los tres planos YUV con una lectura en bloque por plano (milisegundos). */
    private fun copyPlanes(img: Image): Array<Plane> = Array(3) { i ->
        val pl = img.planes[i]; val b = pl.buffer.duplicate(); b.rewind()
        val a = ByteArray(b.remaining()); b.get(a)
        Plane(a, pl.rowStride, pl.pixelStride)
    }

    private fun toNv21(p: Array<Plane>, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h * 3 / 2)
        var pos = 0
        val y = p[0]
        if (y.ps == 1) for (r in 0 until h) { System.arraycopy(y.data, r * y.rs, out, pos, w); pos += w }
        else for (r in 0 until h) for (c in 0 until w) out[pos++] = y.data[r * y.rs + c * y.ps]
        val u = p[1]; val v = p[2]
        for (r in 0 until h / 2) for (c in 0 until w / 2) {
            out[pos++] = v.data[r * v.rs + c * v.ps]
            out[pos++] = u.data[r * u.rs + c * u.ps]
        }
        return out
    }

    private fun sha256(f: File): String = Integrity.sha256(f)

    /**
     * Vista previa: colorea cada punto 3D con un promedio ponderado de las fotos en que aparece
     * (pesan más las vistas frontales, cercanas y nítidas) y le da un tamaño acorde a la distancia
     * desde la que se vio. Se usan hasta 80 fotos, eligiendo la más nítida de cada tramo del recorrido.
     */
    private fun previewSplat(out: File): Int {
        val k = intr ?: return 0
        val pts = points.values.toList()
        if (pts.isEmpty() || frames.length() == 0) return 0
        val fx = k.getDouble("fx"); val fy = k.getDouble("fy"); val cx = k.getDouble("cx"); val cy = k.getDouble("cy")
        val W = k.getInt("width"); val H = k.getInt("height")
        val col = FloatArray(pts.size * 3); val wsum = FloatArray(pts.size); val zbest = FloatArray(pts.size) { Float.MAX_VALUE }
        fun sharpOf(i: Int) = frames.getJSONObject(i).optJSONObject("q")?.optDouble("sharp", 1.0) ?: 1.0
        val all = (0 until frames.length()).map { sharpOf(it) }
        val med = all.sorted()[all.size / 2].coerceAtLeast(1e-6)
        val step = maxOf(1, (frames.length() + 79) / 80)
        val chosen = (0 until frames.length() step step).map { s0 -> (s0 until minOf(frames.length(), s0 + step)).maxByOrNull { all[it] }!! }
        val ds = 4
        for (i in chosen) {
            val fr = frames.getJSONObject(i)
            val f = File(dir, fr.getString("file")); if (!f.exists()) continue
            val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = ds }) ?: continue
            val sw = (0.4 + 0.6 * minOf(1.0, all[i] / med)).toFloat()
            val qx = fr.getDouble("qx"); val qy = fr.getDouble("qy"); val qz = fr.getDouble("qz"); val qw = fr.getDouble("qw")
            // R (cámara→mundo) de la pose ARCore
            val r00 = 1 - 2 * (qy * qy + qz * qz); val r01 = 2 * (qx * qy - qz * qw); val r02 = 2 * (qx * qz + qy * qw)
            val r10 = 2 * (qx * qy + qz * qw); val r11 = 1 - 2 * (qx * qx + qz * qz); val r12 = 2 * (qy * qz - qx * qw)
            val r20 = 2 * (qx * qz - qy * qw); val r21 = 2 * (qy * qz + qx * qw); val r22 = 1 - 2 * (qx * qx + qy * qy)
            val tx = fr.getDouble("tx"); val ty = fr.getDouble("ty"); val tz = fr.getDouble("tz")
            for ((j, p) in pts.withIndex()) {
                val dx = p[0] - tx; val dy = p[1] - ty; val dz = p[2] - tz
                // mundo→cámara (OpenGL) = Rᵀ·d ; luego OpenGL→OpenCV invierte Y y Z
                val xg = r00 * dx + r10 * dy + r20 * dz; val yg = r01 * dx + r11 * dy + r21 * dz; val zg = r02 * dx + r12 * dy + r22 * dz
                val z = -zg; if (z < 0.15) continue
                val u = fx * xg / z + cx; val v = fy * (-yg) / z + cy
                if (u < 0 || v < 0 || u >= W || v >= H) continue
                val off = (abs(u - cx) / W + abs(v - cy) / H + z * 0.15).toFloat()
                val wgt = sw / (off * off + 0.01f)
                val c = bmp.getPixel(minOf(bmp.width - 1, (u / ds).toInt()), minOf(bmp.height - 1, (v / ds).toInt()))
                col[j * 3] += wgt * Color.red(c) / 255f; col[j * 3 + 1] += wgt * Color.green(c) / 255f; col[j * 3 + 2] += wgt * Color.blue(c) / 255f
                wsum[j] += wgt
                if (z < zbest[j]) zbest[j] = z.toFloat()
            }
            bmp.recycle()
        }
        val keep = pts.indices.filter { wsum[it] > 0f }
        if (keep.isEmpty()) return 0
        val props = listOf("x", "y", "z", "nx", "ny", "nz", "f_dc_0", "f_dc_1", "f_dc_2", "opacity", "scale_0", "scale_1", "scale_2", "rot_0", "rot_1", "rot_2", "rot_3")
        val head = "ply\nformat binary_little_endian 1.0\nelement vertex ${keep.size}\n" + props.joinToString("") { "property float $it\n" } + "end_header\n"
        val bb = java.nio.ByteBuffer.allocate(keep.size * 17 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val c0 = 0.28209479f
        val pix = (6.0 / fx).toFloat()                 // ≈ 6 px de la imagen original a la distancia más cercana
        for (j in keep) {
            val p = pts[j]
            val sc = kotlin.math.ln((zbest[j] * pix).coerceIn(0.006f, 0.035f))
            bb.putFloat(p[0]); bb.putFloat(p[1]); bb.putFloat(p[2]); bb.putFloat(0f); bb.putFloat(0f); bb.putFloat(0f)
            for (c in 0..2) bb.putFloat((col[j * 3 + c] / wsum[j] - 0.5f) / c0)
            bb.putFloat(2.2f); bb.putFloat(sc); bb.putFloat(sc); bb.putFloat(sc)
            bb.putFloat(1f); bb.putFloat(0f); bb.putFloat(0f); bb.putFloat(0f)
        }
        FileOutputStream(out).use { it.write(head.toByteArray()); it.write(bb.array()) }
        return keep.size
    }

    private fun qualitySummary(): JSONObject = JSONObject()
        .put("criteria", JSONObject().put("sharpness", "varianza del Laplaciano sobre luminancia; umbral = máx($SHARP_MIN; 0,45 × mediana de los últimos 20 candidatos), se acepta siempre sobre $SHARP_OK")
            .put("exposure", "luminancia media 40–225; saturados ≤ 30 %; negros ≤ 45 %").put("speed", "≤ 0,7 m/s y ≤ 70 °/s"))
        .put("accepted", n)
        .put("rejected", JSONObject().put("blur", rejBlur).put("dark", rejDark).put("bright", rejBright).put("fast", rejFast))
        .put("coverage", JSONObject().put("percent", coverage()).put("azimuth_30deg", JSONArray(azBins.toList())).put("pitch_down_oblique_level", JSONArray(pitchBins.toList())))
        .put("active_s", activeMs / 1000)
        .put("limit", limit ?: JSONObject.NULL)

    /**
     * Copias livianas de los fotogramas (máx. 1024 px) con su pose ARCore e intrínsecos escalados,
     * para recorrer el sitio foto por foto en el visor del teléfono. Los originales siguen en el ZIP sellado.
     */
    private fun photoTour(out: File): Int {
        val k = intr ?: return 0
        out.mkdirs()
        val W = k.getInt("width"); val H = k.getInt("height")
        val step = maxOf(1, frames.length() / 150)
        val arr = JSONArray(); var sc = 1.0; var ow = W; var oh = H
        var i = 0
        while (i < frames.length()) {
            val fr = frames.getJSONObject(i); i += step
            val src = File(dir, fr.getString("file")); if (!src.exists()) continue
            val opt = BitmapFactory.Options().apply { inSampleSize = if (maxOf(W, H) > 2048) 4 else if (maxOf(W, H) > 1024) 2 else 1 }
            val bmp = BitmapFactory.decodeFile(src.path, opt) ?: continue
            sc = bmp.width.toDouble() / W; ow = bmp.width; oh = bmp.height
            val name = src.name
            FileOutputStream(File(out, name)).use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
            bmp.recycle()
            arr.put(JSONObject().put("file", name).put("tx", fr.getDouble("tx")).put("ty", fr.getDouble("ty")).put("tz", fr.getDouble("tz"))
                .put("qx", fr.getDouble("qx")).put("qy", fr.getDouble("qy")).put("qz", fr.getDouble("qz")).put("qw", fr.getDouble("qw")))
        }
        if (arr.length() == 0) return 0
        val ki = JSONObject().put("fx", k.getDouble("fx") * sc).put("fy", k.getDouble("fy") * sc).put("cx", k.getDouble("cx") * sc).put("cy", k.getDouble("cy") * sc)
            .put("width", ow).put("height", oh)
        File(out, "fotos.json").writeText(JSONObject().put("intr", ki).put("frames", arr).toString())
        return arr.length()
    }

    private fun finishScan() {
        if (finishing) return
        if (n < 8) { toast("Faltan fotos: recorre el sitio hasta tener al menos 8."); return }
        finishing = true
        setStatus("Sellando el paquete con huellas SHA-256…")
        io.execute {
            try {
                val created = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(started)
                val scan = JSONObject().put("format", "a3des-scan").put("version", 1).put("created", created)
                    .put("device", "${Build.MANUFACTURER} ${Build.MODEL}").put("intrinsics", intr)
                    .put("convention", "ARCore: mundo en metros, Y hacia arriba; pose de cámara física (OpenGL: X derecha, Y arriba, -Z mira). Imágenes en orientación del sensor.")
                    .put("extra", JSONObject(intent.getStringExtra("extra") ?: "{}"))
                    .put("frames", frames)
                    .put("quality", qualitySummary())
                File(dir, "scan.json").writeText(scan.toString(1))
                // nube de puntos ARCore en PLY ASCII
                File(dir, "points_arcore.ply").bufferedWriter().use { wr ->
                    wr.write("ply\nformat ascii 1.0\nelement vertex ${points.size}\nproperty float x\nproperty float y\nproperty float z\nend_header\n")
                    for (p in points.values) wr.write(String.format(Locale.US, "%.4f %.4f %.4f\n", p[0], p[1], p[2]))
                }
                // vista previa 3D inmediata: puntos de ARCore coloreados con las fotos
                setStatus("Generando la vista previa 3D…")
                val prev = File(dir, "preview_a3des.ply")
                val nPrev = previewSplat(prev)
                // manifiesto de huellas
                val man = JSONObject()
                dir.walkTopDown().filter { it.isFile && it.name != "manifest.json" }.sortedBy { it.path }.forEach { man.put(it.relativeTo(dir).path, sha256(it)) }
                File(dir, "manifest.json").writeText(man.toString(1))
                // ZIP sellado
                val zipName = "a3des_SCAN_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(started) + ".zip"
                val capDir = File(filesDir, "captures").apply { mkdirs() }
                val zf = File(capDir, zipName)
                ZipOutputStream(FileOutputStream(zf)).use { zos ->
                    dir.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach { f ->
                        zos.putNextEntry(ZipEntry(f.relativeTo(dir).path)); FileInputStream(f).use { it.copyTo(zos) }; zos.closeEntry()
                    }
                }
                if (nPrev > 0) prev.copyTo(File(capDir, zipName.removeSuffix(".zip") + "_preview_a3des.ply"), true)
                setStatus("Preparando las fotos para el recorrido 3D…")
                val fotosDir = zipName.removeSuffix(".zip") + "_fotos"
                val nFotos = try { photoTour(File(capDir, fotosDir)) } catch (_: Exception) { 0 }
                dir.deleteRecursively()
                val res = Intent().putExtra("calidad", qualitySummary().toString()).putExtra("file", zipName).putExtra("preview", if (nPrev > 0) zipName.removeSuffix(".zip") + "_preview_a3des.ply" else "").putExtra("frames", n).putExtra("points", points.size).putExtra("fotos", if (nFotos > 0) "$fotosDir/fotos.json" else "").putExtra("res", intr?.let { "${it.optInt("width")}×${it.optInt("height")}" } ?: "")
                runOnUiThread { setResult(Activity.RESULT_OK, res); finish() }
            } catch (e: Exception) {
                finishing = false; toast("Error al sellar: ${e.message}")
            }
        }
    }
}

/** Anillo de cobertura: 12 direcciones de vista (30° c/u, relativas a la primera foto) y 3 barras de inclinación. */
class CoverageView(ctx: Context, private val az: IntArray, private val pitch: IntArray) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(244, 238, 226); textAlign = Paint.Align.CENTER }
    private fun shade(c: Int) = when {
        c >= 4 -> Color.rgb(232, 137, 46)
        c >= 2 -> Color.argb(230, 214, 160, 90)
        c == 1 -> Color.argb(200, 120, 100, 80)
        else -> Color.argb(150, 90, 90, 96)
    }
    init { contentDescription = "Cobertura del escaneo" }
    override fun onDraw(cv: Canvas) {
        val w = width.toFloat(); val d = resources.displayMetrics.density
        val ringH = w
        val stroke = 14 * d
        val r = RectF(stroke / 2 + 2 * d, stroke / 2 + 2 * d, w - stroke / 2 - 2 * d, ringH - stroke / 2 - 2 * d)
        p.style = Paint.Style.STROKE; p.strokeWidth = stroke
        for (i in 0 until 12) {
            p.color = shade(az[i])
            // sector 0 arriba (dirección inicial), sentido horario
            cv.drawArc(r, -90f - 15f + i * 30f + 1.5f, 27f, false, p)
        }
        txt.textSize = 11 * d
        cv.drawText("${az.count { it >= 2 } * 100 / 12}%", w / 2, ringH / 2 + 4 * d, txt)
        // inclinación: cenital · oblicua · horizontal
        p.style = Paint.Style.FILL
        val tot = maxOf(1, pitch.sum())
        val labels = arrayOf("cen", "obl", "hor")
        val bw = (w - 8 * d) / 3
        val top = ringH + 4 * d; val bh = height - top - 12 * d
        txt.textSize = 9 * d
        for (i in 0..2) {
            val x = 4 * d + i * bw
            p.color = Color.argb(150, 90, 90, 96)
            cv.drawRect(x + 2 * d, top, x + bw - 2 * d, top + bh, p)
            val f = minOf(1f, pitch[i].toFloat() / tot * 2.5f)
            p.color = shade(if (pitch[i] >= 3) 4 else pitch[i])
            cv.drawRect(x + 2 * d, top + bh * (1 - f), x + bw - 2 * d, top + bh, p)
            cv.drawText(labels[i], x + bw / 2, height - 2 * d, txt)
        }
    }
}
