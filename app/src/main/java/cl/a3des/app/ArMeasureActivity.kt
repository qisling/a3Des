package cl.a3des.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.DepthPoint
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Point
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sqrt

/** Medición AR en vivo: mira central, puntos anclados, distancias y foto con medidas. */
class ArMeasureActivity : ComponentActivity(), GLSurfaceView.Renderer {

    private lateinit var glView: GLSurfaceView
    private lateinit var overlay: Overlay
    private lateinit var status: TextView
    private var session: Session? = null
    private var installRequested = false
    private var texSet = false
    private var geomDirty = true
    private var vw = 1
    private var vh = 1
    private var depthOn = false
    private val bg = BackgroundRenderer()

    private val anchors = mutableListOf<Anchor>()
    @Volatile private var pendingAdd = false
    @Volatile private var pendingUndo = false
    @Volatile private var pendingShot = false

    // Estado para dibujar (lo escribe el hilo GL, lo lee la vista)
    class Snap(val pts: List<FloatArray?>, val world: List<FloatArray>, val reticleOk: Boolean, val live: Float, val liveEnd: FloatArray?)
    @Volatile var snap = Snap(emptyList(), emptyList(), false, -1f, null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Sec.applyWindow(this)
        val root = FrameLayout(this)
        glView = GLSurfaceView(this).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(this@ArMeasureActivity)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        }
        overlay = Overlay(this)
        status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; setPadding(32, 24, 32, 24)
            setBackgroundColor(Color.argb(170, 16, 17, 22))
            text = "Mueve el teléfono lentamente para reconocer el piso y las superficies."
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(16, 16, 16, 40)
            setBackgroundColor(Color.argb(150, 16, 17, 22))
        }
        fun btn(t: String, main: Boolean = false, f: () -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; textSize = 14f
            setTextColor(if (main) Color.WHITE else Color.rgb(22, 23, 27))
            setBackgroundColor(if (main) Color.rgb(232, 137, 46) else Color.rgb(244, 238, 226))
            setOnClickListener { f() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, if (main) 1.4f else 1f).apply { setMargins(8, 0, 8, 0) }
        }
        bar.addView(btn("Deshacer") { pendingUndo = true })
        bar.addView(btn("+ Punto", true) { pendingAdd = true })
        bar.addView(btn("Guardar") { if (anchors.size >= 2) pendingShot = true else toast("Marca al menos dos puntos.") })
        bar.addView(btn("Cerrar") { finish() })
        root.addView(glView)
        root.addView(overlay)
        root.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
    }

    private fun toast(t: String) = runOnUiThread { Toast.makeText(this, t, Toast.LENGTH_SHORT).show() }
    private fun setStatus(t: String) = runOnUiThread { if (status.text != t) status.text = t }

    override fun onResume() {
        super.onResume()
        if (session == null) {
            try {
                when (ArCoreApk.getInstance().requestInstall(this, !installRequested)) {
                    ArCoreApk.InstallStatus.INSTALL_REQUESTED -> { installRequested = true; return }
                    else -> {}
                }
                val s = Session(this)
                val c = Config(s)
                if (s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) { c.depthMode = Config.DepthMode.AUTOMATIC; depthOn = true }
                c.focusMode = Config.FocusMode.AUTO
                c.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                c.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                s.configure(c)
                session = s
            } catch (e: Exception) {
                toast("Este equipo no puede usar realidad aumentada: ${e.javaClass.simpleName}")
                setResult(Activity.RESULT_CANCELED); finish(); return
            }
        }
        try { session?.resume() } catch (e: Exception) { toast("No se pudo abrir la cámara."); finish(); return }
        glView.onResume()
        geomDirty = true
    }

    override fun onPause() {
        super.onPause()
        glView.onPause()
        session?.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        session?.close(); session = null
    }

    // ---------- Renderer ----------
    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        bg.create(); texSet = false
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        vw = width; vh = height; GLES20.glViewport(0, 0, width, height); geomDirty = true
    }

    @Suppress("DEPRECATION")
    private fun rotation(): Int = if (Build.VERSION.SDK_INT >= 30) display?.rotation ?: Surface.ROTATION_0 else windowManager.defaultDisplay.rotation

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val s = session ?: return
        if (!texSet) { s.setCameraTextureName(bg.tex); texSet = true }
        if (geomDirty) { s.setDisplayGeometry(rotation(), vw, vh); geomDirty = false }
        val frame: Frame = try { s.update() } catch (e: Exception) { return }
        bg.draw(frame)
        val cam = frame.camera
        if (cam.trackingState != TrackingState.TRACKING) {
            setStatus("Mueve el teléfono lentamente para reconocer el piso y las superficies.")
            snap = Snap(emptyList(), emptyList(), false, -1f, null)
            return
        }
        val hit = frame.hitTest(vw / 2f, vh / 2f).firstOrNull {
            val t = it.trackable
            (t is Plane && t.isPoseInPolygon(it.hitPose) && it.distance > 0) || t is DepthPoint ||
                (t is Point && t.orientationMode == Point.OrientationMode.ESTIMATED_SURFACE_NORMAL)
        }
        if (pendingUndo) { pendingUndo = false; anchors.removeLastOrNull()?.detach() }
        if (pendingAdd) {
            pendingAdd = false
            if (hit != null) anchors.add(hit.createAnchor()) else toast("Apunta la mira a una superficie reconocida.")
        }
        val proj = FloatArray(16); val view = FloatArray(16); val vp = FloatArray(16)
        cam.getProjectionMatrix(proj, 0, 0.05f, 100f); cam.getViewMatrix(view, 0)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        fun project(p: FloatArray): FloatArray? {
            val v = floatArrayOf(p[0], p[1], p[2], 1f); val o = FloatArray(4)
            Matrix.multiplyMV(o, 0, vp, 0, v, 0)
            if (o[3] <= 0f) return null
            return floatArrayOf((o[0] / o[3] + 1f) / 2f * vw, (1f - o[1] / o[3]) / 2f * vh)
        }
        val world = anchors.map { a -> a.pose.let { floatArrayOf(it.tx(), it.ty(), it.tz()) } }
        val pts = world.map { project(it) }
        var live = -1f; var liveEnd: FloatArray? = null
        if (hit != null && world.size % 2 == 1) {
            val h = hit.hitPose; live = dist(world.last(), floatArrayOf(h.tx(), h.ty(), h.tz())); liveEnd = floatArrayOf(vw / 2f, vh / 2f)
        }
        snap = Snap(pts, world, hit != null, live, liveEnd)
        overlay.postInvalidate()
        setStatus(when {
            hit == null -> "Apunta la mira a una superficie. " + if (depthOn) "Profundidad activa." else "Sin sensor de profundidad: funciona mejor en superficies planas."
            world.size % 2 == 0 -> "Toca + Punto para marcar el inicio de la medida."
            else -> "Mueve la mira al punto final y toca + Punto."
        })
        if (pendingShot) { pendingShot = false; shoot() }
    }

    private fun dist(a: FloatArray, b: FloatArray): Float {
        val dx = a[0] - b[0]; val dy = a[1] - b[1]; val dz = a[2] - b[2]; return sqrt(dx * dx + dy * dy + dz * dz)
    }

    fun segs(world: List<FloatArray>): List<Float> = (0 until world.size / 2).map { dist(world[2 * it], world[2 * it + 1]) }

    private fun shoot() {
        val buf = ByteBuffer.allocateDirect(vw * vh * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, vw, vh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        val w = vw; val h = vh; val st = snap
        Thread {
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); buf.rewind(); raw.copyPixelsFromBuffer(buf)
            val m = android.graphics.Matrix().apply { preScale(1f, -1f) }
            val bmp = Bitmap.createBitmap(raw, 0, 0, w, h, m, false).copy(Bitmap.Config.ARGB_8888, true)
            val c = Canvas(bmp)
            overlay.drawState(c, st, w, h, false)
            val stampTxt = "a3Des · medición AR · " + SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.US).format(Date()) + if (depthOn) " · profundidad" else ""
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = w / 36f }
            val bgp = Paint().apply { color = Color.argb(170, 16, 17, 22) }
            c.drawRect(0f, h - p.textSize * 2.2f, w.toFloat(), h.toFloat(), bgp)
            c.drawText(stampTxt, p.textSize, h - p.textSize * .8f, p)
            val dir = File(filesDir, "captures").apply { mkdirs() }
            val f = File(dir, "a3des_AR_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg")
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 93, it) }
            val med = JSONArray()
            segs(st.world).forEachIndexed { i, d ->
                med.put(JSONObject().put("n", i + 1).put("m", Math.round(d * 1000) / 1000.0)
                    .put("a", JSONArray(st.world[2 * i].map { it.toDouble() })).put("b", JSONArray(st.world[2 * i + 1].map { it.toDouble() })))
            }
            val res = Intent().putExtra("file", f.name).putExtra("medidas", med.toString()).putExtra("depth", depthOn)
            runOnUiThread { setResult(Activity.RESULT_OK, res); finish() }
        }.start()
    }

    // ---------- Overlay ----------
    inner class Overlay(ctx: Context) : View(ctx) {
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 7f; strokeCap = Paint.Cap.ROUND }
        private val lineSh = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(140, 0, 0, 0); strokeWidth = 12f; strokeCap = Paint.Cap.ROUND }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(232, 137, 46) }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f }
        private val lbg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 22, 23, 27) }
        private val ltx = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(244, 238, 226); textAlign = Paint.Align.CENTER; isFakeBoldText = true }

        override fun onDraw(canvas: Canvas) { drawState(canvas, snap, width, height, true) }

        private fun fmt(d: Float) = if (d < 1f) String.format(Locale.US, "%.1f cm", d * 100) else String.format(Locale.US, "%.2f m", d)

        private fun label(c: Canvas, t: String, x: Float, y: Float) {
            val tw = ltx.measureText(t); val pad = ltx.textSize * .5f
            c.drawRoundRect(RectF(x - tw / 2 - pad, y - ltx.textSize - pad * .6f, x + tw / 2 + pad, y + pad * .8f), 18f, 18f, lbg)
            c.drawText(t, x, y, ltx)
        }

        fun drawState(c: Canvas, s: Snap, w: Int, h: Int, reticle: Boolean) {
            ltx.textSize = w / 22f
            val ds = segs(s.world)
            for (i in ds.indices) {
                val a = s.pts.getOrNull(2 * i); val b = s.pts.getOrNull(2 * i + 1)
                if (a != null && b != null) {
                    c.drawLine(a[0], a[1], b[0], b[1], lineSh); c.drawLine(a[0], a[1], b[0], b[1], line)
                    label(c, "${i + 1})  " + fmt(ds[i]), (a[0] + b[0]) / 2, (a[1] + b[1]) / 2 - 20)
                }
            }
            if (reticle && s.live >= 0 && s.liveEnd != null) {
                s.pts.lastOrNull()?.let { a ->
                    c.drawLine(a[0], a[1], s.liveEnd[0], s.liveEnd[1], lineSh); c.drawLine(a[0], a[1], s.liveEnd[0], s.liveEnd[1], line)
                    label(c, fmt(s.live), (a[0] + s.liveEnd[0]) / 2, (a[1] + s.liveEnd[1]) / 2 - 20)
                }
            }
            for (p in s.pts) if (p != null) { c.drawCircle(p[0], p[1], 16f, lineSh); c.drawCircle(p[0], p[1], 12f, dot) }
            if (reticle) {
                ring.color = if (s.reticleOk) Color.rgb(244, 238, 226) else Color.argb(150, 255, 255, 255)
                c.drawCircle(w / 2f, h / 2f, 34f, ring)
                c.drawCircle(w / 2f, h / 2f, 5f, if (s.reticleOk) dot else ring)
            }
        }
    }

    // ---------- Fondo de cámara ----------
    class BackgroundRenderer {
        var tex = 0
        private var prog = 0
        private var aPos = 0
        private var aTex = 0
        private val quad: FloatBuffer = fb(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        private val uv: FloatBuffer = fb(FloatArray(8))

        private fun fb(a: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

        fun create() {
            val t = IntArray(1); GLES20.glGenTextures(1, t, 0); tex = t[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            val vs = "attribute vec4 p;attribute vec2 t;varying vec2 v;void main(){gl_Position=p;v=t;}"
            val fs = "#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v;uniform samplerExternalOES s;void main(){gl_FragColor=texture2D(s,v);}"
            prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, shader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(prog, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(prog)
            aPos = GLES20.glGetAttribLocation(prog, "p"); aTex = GLES20.glGetAttribLocation(prog, "t")
        }

        private fun shader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s); return s
        }

        fun draw(frame: Frame) {
            if (frame.hasDisplayGeometryChanged()) {
                quad.position(0); uv.position(0)
                frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quad, Coordinates2d.TEXTURE_NORMALIZED, uv)
            }
            if (frame.timestamp == 0L) return
            quad.position(0); uv.position(0)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false)
            GLES20.glUseProgram(prog)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, uv)
            GLES20.glEnableVertexAttribArray(aPos); GLES20.glEnableVertexAttribArray(aTex)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPos); GLES20.glDisableVertexAttribArray(aTex)
            GLES20.glDepthMask(true)
        }
    }
}
