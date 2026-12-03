package com.fieldscan.offline

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var action: Button
    private var location: String? = null
    private var stage = 0
    private var started = 0L
    @Volatile private var working = false
    private var lastCandidate = ""
    private var confirmations = 0
    private val executor = Executors.newSingleThreadExecutor()
    private val qr = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    )
    private val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var provider: ProcessCameraProvider? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (18 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        status = TextView(this).apply {
            textSize = 19f
            text = "Offline ML Kit trial: scan Location QR"
        }
        action = Button(this).apply {
            text = "Start Location QR"
            isEnabled = true
            isClickable = true
            alpha = 1f
            setOnClickListener {
                status.text = if (stage == 0) "Starting camera..." else "Resetting scanner..."
                if (stage == 0) startCamera() else reset()
            }
        }
        preview = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
        // The action button is ABOVE the camera, away from Android navigation controls.
        root.addView(status, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(action, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 7)
        }
    }

    private fun startCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status.text = "Camera permission required"
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 7)
            return
        }
        started = SystemClock.elapsedRealtime()
        status.text = "Starting camera..."
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                provider = future.get()
                val cameraPreview = Preview.Builder().build().also {
                    it.surfaceProvider = preview.surfaceProvider
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { image -> process(image) }
                provider?.unbindAll()
                provider?.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, cameraPreview, analysis)
                status.text = if (stage == 0) "Point at Location QR" else "Point at whole garment label"
            } catch (e: Exception) {
                Log.e("OfflineScanner", "Camera startup failed", e)
                status.text = "Camera error: ${e.message ?: e.javaClass.simpleName}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @androidx.annotation.OptIn(ExperimentalGetImage::class)
    private fun process(proxy: ImageProxy) {
        val media = proxy.image
        if (media == null || working) {
            proxy.close()
            return
        }
        working = true
        val image = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
        if (stage == 0) {
            qr.process(image).addOnSuccessListener { results ->
                val value = results.firstOrNull()?.rawValue
                if (!value.isNullOrBlank() && stage == 0) {
                    location = value
                    stage = 1
                    status.text = "Location recorded. Opening garment scanner"
                    action.text = "Cancel / Reset"
                    // Defer camera rebinding until this image proxy is released.
                    android.os.Handler(mainLooper).postDelayed({ startCamera() }, 120)
                }
            }.addOnFailureListener { e ->
                Log.e("OfflineScanner", "QR scan error", e)
            }.addOnCompleteListener {
                working = false
                proxy.close()
            }
        } else {
            text.process(image).addOnSuccessListener { result ->
                val candidates = result.textBlocks.flatMap { it.lines }.flatMap { line ->
                    Regex("(?<!\\d)\\d{8}(?!\\d)").findAll(line.text).map { it.value }.toList()
                }.distinct()
                if (candidates.size == 1) {
                    val candidate = candidates[0]
                    if (candidate == lastCandidate) confirmations++ else {
                        lastCandidate = candidate
                        confirmations = 1
                    }
                    if (confirmations >= 2) {
                        val seconds = (SystemClock.elapsedRealtime() - started) / 1000.0
                        status.text = "Candidate $candidate (${String.format("%.2f", seconds)} s). Verify against label."
                        provider?.unbindAll()
                    }
                } else if (candidates.size > 1) {
                    status.text = "Multiple numbers found. Reposition label."
                }
            }.addOnFailureListener { e ->
                Log.e("OfflineScanner", "OCR error", e)
                status.text = "OCR error: ${e.message ?: e.javaClass.simpleName}"
            }.addOnCompleteListener {
                working = false
                proxy.close()
            }
        }
    }

    private fun reset() {
        provider?.unbindAll()
        location = null
        stage = 0
        lastCandidate = ""
        confirmations = 0
        status.text = "Ready for Location QR"
        action.text = "Start Location QR"
        action.isEnabled = true
    }

    override fun onDestroy() {
        provider?.unbindAll()
        qr.close()
        text.close()
        executor.shutdown()
        super.onDestroy()
    }
}
