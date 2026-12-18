package cl.a3des.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Cámara integrada de a3Des (CameraX). Evita abrir la app de cámara del sistema,
 * que en algunos equipos (p. ej. Huawei/EMUI) provoca que el sistema cierre a3Des.
 * Permite tomar varias fotos seguidas; devuelve la lista de archivos guardados.
 */
class CameraActivity : ComponentActivity() {

    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var shutter: Button
    private lateinit var flashBtn: Button
    private lateinit var doneBtn: Button
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var flash = ImageCapture.FLASH_MODE_OFF
    private var video = false
    private val saved = ArrayList<String>()
    private val capDir by lazy { File(filesDir, "captures").apply { mkdirs() } }
    private var orientation: OrientationEventListener? = null
    @Volatile private var busy = false

    private val audioPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { startRecording() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        try { Sec.applyWindow(this) } catch (_: Exception) { }
        video = intent.getStringExtra("kind") == "video"
        savedInstanceState?.getStringArrayList("saved")?.let { saved.addAll(it) }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; setPadding(32, 24, 32, 24); setBackgroundColor(Color.argb(160, 16, 17, 22))
            text = if (video) "Video: toca el botón para grabar y otra vez para detener." else "Toca la imagen para enfocar · pellizca para zoom."
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(16, 20, 16, 48); setBackgroundColor(Color.argb(160, 16, 17, 22))
        }
        fun btn(t: String, main: Boolean, w: Float, f: () -> Unit) = Button(this).apply {
            text = t; isAllCaps = false; textSize = if (main) 17f else 14f
            setTextColor(if (main) Color.WHITE else Color.rgb(22, 23, 27))
            setBackgroundColor(if (main) Color.rgb(232, 137, 46) else Color.rgb(244, 238, 226))
            setOnClickListener { f() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w).apply { setMargins(8, 0, 8, 0) }
        }
        flashBtn = btn("Flash: no", false, 1f) { toggleFlash() }
        shutter = btn(if (video) "● Grabar" else "Tomar foto", true, 1.6f) { if (video) toggleRecording() else takePhoto() }
        doneBtn = btn("Listo", false, 1f) { done() }
        if (video) flashBtn.text = "Luz: no"
        bar.addView(flashBtn); bar.addView(shutter); bar.addView(doneBtn)
        root.addView(preview, FrameLayout.LayoutParams(-1, -1))
        root.addView(status, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        root.addView(bar, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        setContentView(root)
        updateDone()
        setupGestures()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            fail("Falta el permiso de cámara."); return
        }
        startCamera()
        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val r = when (o) { in 45..134 -> Surface.ROTATION_270; in 135..224 -> Surface.ROTATION_180; in 225..314 -> Surface.ROTATION_90; else -> Surface.ROTATION_0 }
                imageCapture?.targetRotation = r; videoCapture?.targetRotation = r
            }
        }
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putStringArrayList("saved", saved) }
    override fun onResume() { super.onResume(); orientation?.enable() }
    override fun onPause() { super.onPause(); orientation?.disable() }

    private fun startCamera() {
        val fut = ProcessCameraProvider.getInstance(this)
        fut.addListener({
            try {
                val provider = fut.get()
                val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                provider.unbindAll()
                camera = if (video) {
                    val rec = Recorder.Builder().setQualitySelector(
                        QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))).build()
                    videoCapture = VideoCapture.withOutput(rec)
                    provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, videoCapture)
                } else {
                    imageCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setFlashMode(flash).build()
                    provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, imageCapture)
                }
            } catch (e: Exception) {
                fail("No se pudo abrir la cámara integrada: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val c = camera ?: return true
                val z = c.cameraInfo.zoomState.value?.zoomRatio ?: 1f
                c.cameraControl.setZoomRatio(z * d.scaleFactor); return true
            }
        })
        preview.setOnTouchListener { _, ev ->
            scale.onTouchEvent(ev)
            if (ev.action == MotionEvent.ACTION_UP && !scale.isInProgress && ev.pointerCount == 1) {
                camera?.let { c ->
                    val p = preview.meteringPointFactory.createPoint(ev.x, ev.y)
                    c.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(p).build())
                }
            }
            true
        }
    }

    private fun toggleFlash() {
        if (video) {
            val c = camera ?: return
            val on = c.cameraInfo.torchState.value != 1
            c.cameraControl.enableTorch(on); flashBtn.text = if (on) "Luz: sí" else "Luz: no"
            return
        }
        flash = when (flash) { ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO; ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON; else -> ImageCapture.FLASH_MODE_OFF }
        imageCapture?.flashMode = flash
        flashBtn.text = when (flash) { ImageCapture.FLASH_MODE_AUTO -> "Flash: auto"; ImageCapture.FLASH_MODE_ON -> "Flash: sí"; else -> "Flash: no" }
    }

    private fun newFile(ext: String): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return File(capDir, "a3des_$stamp$ext")
    }

    private fun takePhoto() {
        val ic = imageCapture ?: return
        if (busy) return
        busy = true; shutter.isEnabled = false; status.text = "Guardando…"
        val f = newFile(".jpg")
        ic.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                    saved.add(f.name); busy = false; shutter.isEnabled = true
                    status.text = "Foto ${saved.size} guardada. Puedes seguir o tocar Listo."
                    updateDone()
                }
                override fun onError(e: ImageCaptureException) {
                    f.delete(); busy = false; shutter.isEnabled = true; status.text = "No se pudo guardar la foto: ${e.message}"
                }
            })
    }

    private fun toggleRecording() {
        if (recording != null) { recording?.stop(); recording = null; shutter.text = "● Grabar"; return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioPerm.launch(Manifest.permission.RECORD_AUDIO)  // si se niega, se graba sin audio
        } else startRecording()
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        val vc = videoCapture ?: return
        val f = newFile(".mp4")
        var pending = vc.output.prepareRecording(this, FileOutputOptions.Builder(f).build())
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) pending = pending.withAudioEnabled()
        recording = pending.start(ContextCompat.getMainExecutor(this)) { ev ->
            when (ev) {
                is VideoRecordEvent.Start -> { shutter.text = "■ Detener"; status.text = "Grabando…" }
                is VideoRecordEvent.Finalize -> {
                    if (!ev.hasError() && f.exists() && f.length() > 0) { saved.add(f.name); status.text = "Video ${saved.size} guardado. Puedes grabar otro o tocar Listo." }
                    else { f.delete(); status.text = "No se pudo guardar el video." }
                    shutter.text = "● Grabar"; updateDone()
                }
            }
        }
    }

    private fun updateDone() { doneBtn.text = if (saved.isEmpty()) "Cerrar" else "Listo (${saved.size})" }

    private fun done() {
        if (recording != null) { Toast.makeText(this, "Detén la grabación primero.", Toast.LENGTH_SHORT).show(); return }
        setResult(if (saved.isEmpty()) Activity.RESULT_CANCELED else Activity.RESULT_OK, Intent().putStringArrayListExtra("files", saved))
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { done() }

    private fun fail(msg: String) {
        setResult(Activity.RESULT_CANCELED, Intent().putExtra("error", msg).putStringArrayListExtra("files", saved))
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }
}
