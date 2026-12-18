package cl.a3des.app

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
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
import kotlin.math.min

/**
 * Escaneo guiado: captura fotogramas nítidos con la pose métrica de ARCore,
 * intrínsecos de cámara y puntos 3D, y los empaqueta con huellas SHA-256
 * para reconstruir el sitio en 3D (fotogrametría / Gaussian splatting).
 */
class ArScanActivity : ComponentActivity(), GLSurfaceView.Renderer {

    private lateinit var glView: GLSurfaceView
    private lateinit var status: TextView
    private lateinit var counter: TextView
    private lateinit var pauseBtn: Button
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
        pauseBtn = btn("Pausar", false) { paused = !paused; it.text = if (paused) "Seguir" else "Pausar" }
        bar.addView(pauseBtn)
        bar.addView(btn("Terminar y sellar", true) { finishScan() })
        bar.addView(btn("Cancelar", false) { dir.deleteRecursively(); setResult(Activity.RESULT_CANCELED); finish() })
        root.addView(glView)
        root.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        root.addView(counter, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.END))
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
        if (cam.trackingState != TrackingState.TRACKING) {
            setStatus("Seguimiento perdido: vuelve lentamente a una zona ya vista, con buena luz y textura."); return
        }
        if (finishing || paused) { if (paused) setStatus("En pausa."); return }

        // Puntos 3D de ARCore (semilla para la reconstrucción)
        try {
            frame.acquirePointCloud().use { pc ->
                val ids = pc.ids; val p = pc.points
                var i = 0
                while (i < ids.limit() && points.size < 300000) {
                    if (p.get(i * 4 + 3) > 0.3f) points[ids.get(i)] = floatArrayOf(p.get(i * 4), p.get(i * 4 + 1), p.get(i * 4 + 2))
                    i++
                }
            }
        } catch (_: Exception) { }

        val pose = cam.pose
        val now = System.currentTimeMillis()
        val lp = lastPose
        val moved = lp == null || dist(lp, pose) > 0.12f || angle(lp, pose) > 10f
        if (moved && !busy && now - lastT > 350) {
            val img: Image = try { frame.acquireCameraImage() } catch (e: Exception) { null } ?: return
            busy = true; lastPose = pose; lastT = now; n++
            val idx = n
            if (intr == null) {
                val ci = cam.imageIntrinsics
                intr = JSONObject().put("fx", ci.focalLength[0].toDouble()).put("fy", ci.focalLength[1].toDouble())
                    .put("cx", ci.principalPoint[0].toDouble()).put("cy", ci.principalPoint[1].toDouble())
                    .put("width", ci.imageDimensions[0]).put("height", ci.imageDimensions[1])
            }
            val nv21 = toNv21(img); val w = img.width; val h = img.height; img.close()
            val name = String.format(Locale.US, "f_%04d.jpg", idx)
            val q = pose.rotationQuaternion; val t = pose.translation
            frames.put(JSONObject().put("file", "frames/$name").put("t", frame.timestamp)
                .put("tx", t[0].toDouble()).put("ty", t[1].toDouble()).put("tz", t[2].toDouble())
                .put("qx", q[0].toDouble()).put("qy", q[1].toDouble()).put("qz", q[2].toDouble()).put("qw", q[3].toDouble()))
            io.execute {
                FileOutputStream(File(framesDir, name)).use { YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 93, it) }
                busy = false
            }
            runOnUiThread { counter.text = idx.toString() }
        }
        setStatus(when {
            n < 15 -> "Recorre el sitio lentamente alrededor de las evidencias. La app toma las fotos sola."
            n < 60 -> "Bien. Captura también desde más alto y más bajo, y acércate a cada evidencia."
            else -> "Cobertura buena (${n} fotos). Revisa rincones y luego toca Terminar y sellar."
        })
    }

    private fun dist(a: Pose, b: Pose): Float { val dx = a.tx() - b.tx(); val dy = a.ty() - b.ty(); val dz = a.tz() - b.tz(); return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz) }
    private fun angle(a: Pose, b: Pose): Float {
        val qa = a.rotationQuaternion; val qb = b.rotationQuaternion
        val dot = abs(qa[0] * qb[0] + qa[1] * qb[1] + qa[2] * qb[2] + qa[3] * qb[3])
        return Math.toDegrees(2.0 * acos(min(1f, dot).toDouble())).toFloat()
    }

    private fun toNv21(img: Image): ByteArray {
        val w = img.width; val h = img.height
        val out = ByteArray(w * h * 3 / 2)
        val y = img.planes[0]; val u = img.planes[1]; val v = img.planes[2]
        var pos = 0
        val yb = y.buffer; val yrs = y.rowStride; val yps = y.pixelStride
        for (r in 0 until h) for (c in 0 until w) out[pos++] = yb.get(r * yrs + c * yps)
        val ub = u.buffer; val vb = v.buffer; val urs = u.rowStride; val ups = u.pixelStride; val vrs = v.rowStride; val vps = v.pixelStride
        for (r in 0 until h / 2) for (c in 0 until w / 2) {
            out[pos++] = vb.get(r * vrs + c * vps)
            out[pos++] = ub.get(r * urs + c * ups)
        }
        return out
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { ins -> val b = ByteArray(1 shl 16); while (true) { val k = ins.read(b); if (k <= 0) break; md.update(b, 0, k) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Colorea cada punto 3D con la foto más frontal en que aparece y lo escribe como Gaussian splat. */
    private fun previewSplat(out: File): Int {
        val k = intr ?: return 0
        val pts = points.values.toList()
        if (pts.isEmpty()) return 0
        val fx = k.getDouble("fx"); val fy = k.getDouble("fy"); val cx = k.getDouble("cx"); val cy = k.getDouble("cy")
        val W = k.getInt("width"); val H = k.getInt("height")
        val col = FloatArray(pts.size * 3); val best = FloatArray(pts.size) { Float.MAX_VALUE }
        val step = maxOf(1, frames.length() / 60)
        val ds = 4
        var i = 0
        while (i < frames.length()) {
            val fr = frames.getJSONObject(i); i += step
            val f = File(dir, fr.getString("file")); if (!f.exists()) continue
            val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = ds }) ?: continue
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
                val off = (kotlin.math.abs(u - cx) / W + kotlin.math.abs(v - cy) / H + z * 0.15).toFloat()
                if (off < best[j]) {
                    best[j] = off
                    val c = bmp.getPixel(minOf(bmp.width - 1, (u / ds).toInt()), minOf(bmp.height - 1, (v / ds).toInt()))
                    col[j * 3] = Color.red(c) / 255f; col[j * 3 + 1] = Color.green(c) / 255f; col[j * 3 + 2] = Color.blue(c) / 255f
                }
            }
            bmp.recycle()
        }
        val keep = pts.indices.filter { best[it] < Float.MAX_VALUE }
        if (keep.isEmpty()) return 0
        val props = listOf("x", "y", "z", "nx", "ny", "nz", "f_dc_0", "f_dc_1", "f_dc_2", "opacity", "scale_0", "scale_1", "scale_2", "rot_0", "rot_1", "rot_2", "rot_3")
        val head = "ply\nformat binary_little_endian 1.0\nelement vertex ${keep.size}\n" + props.joinToString("") { "property float $it\n" } + "end_header\n"
        val bb = java.nio.ByteBuffer.allocate(keep.size * 17 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val c0 = 0.28209479f; val sc = kotlin.math.ln(0.02f)
        for (j in keep) {
            val p = pts[j]
            bb.putFloat(p[0]); bb.putFloat(p[1]); bb.putFloat(p[2]); bb.putFloat(0f); bb.putFloat(0f); bb.putFloat(0f)
            for (c in 0..2) bb.putFloat((col[j * 3 + c] - 0.5f) / c0)
            bb.putFloat(2.2f); bb.putFloat(sc); bb.putFloat(sc); bb.putFloat(sc)
            bb.putFloat(1f); bb.putFloat(0f); bb.putFloat(0f); bb.putFloat(0f)
        }
        FileOutputStream(out).use { it.write(head.toByteArray()); it.write(bb.array()) }
        return keep.size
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
                dir.deleteRecursively()
                val res = Intent().putExtra("file", zipName).putExtra("preview", if (nPrev > 0) zipName.removeSuffix(".zip") + "_preview_a3des.ply" else "").putExtra("frames", n).putExtra("points", points.size)
                runOnUiThread { setResult(Activity.RESULT_OK, res); finish() }
            } catch (e: Exception) {
                finishing = false; toast("Error al sellar: ${e.message}")
            }
        }
    }
}
