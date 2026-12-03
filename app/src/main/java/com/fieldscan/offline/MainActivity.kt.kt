package com.fieldscan.offline

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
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
 private var working = false
 private var lastCandidate = ""
 private var confirmations = 0
 private val executor = Executors.newSingleThreadExecutor()
 private val qr = BarcodeScanning.getClient(com.google.mlkit.vision.barcode.BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
 private val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
 private var provider: ProcessCameraProvider? = null
 override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState)
   val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(18,18,18,18)}
   status=TextView(this).apply{textSize=19f;text="Offline ML Kit trial: scan Location QR"}
   preview=PreviewView(this)
   action=Button(this).apply{text="Start Location QR";setOnClickListener { if(stage==0) startCamera() else reset() }}
   root.addView(status);root.addView(preview,LinearLayout.LayoutParams(-1,0,1f));root.addView(action);setContentView(root)
   if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.CAMERA),7)
 }
 private fun startCamera(){started=SystemClock.elapsedRealtime(); val f=ProcessCameraProvider.getInstance(this)
   f.addListener({provider=f.get();val p=Preview.Builder().build().also{it.surfaceProvider=preview.surfaceProvider};val analysis=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();analysis.setAnalyzer(executor){proxy->process(proxy)}
    provider?.unbindAll();provider?.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,p,analysis)
    runOnUiThread{status.text=if(stage==0)"Point at Location QR" else "Point at whole garment label"}
   },ContextCompat.getMainExecutor(this))
 }
 @androidx.annotation.OptIn(androidx.camera.core.ExperimentalGetImage::class)
 private fun process(proxy:ImageProxy){val media=proxy.image;if(media==null||working){proxy.close();return};working=true
  val image=InputImage.fromMediaImage(media,proxy.imageInfo.rotationDegrees)
  if(stage==0)qr.process(image).addOnSuccessListener{list->val value=list.firstOrNull()?.rawValue;if(!value.isNullOrBlank()){location=value;stage=1;runOnUiThread{status.text="Location: $value. Opening garment recognition";action.text="Cancel / Reset"};provider?.unbindAll();runOnUiThread{startCamera()}}}.addOnCompleteListener{working=false;proxy.close()}
  else text.process(image).addOnSuccessListener{result->
    val candidates=result.textBlocks.flatMap{it.lines}.flatMap{line->Regex("(?<!\\d)\\d{8}(?!\\d)").findAll(line.text).map{it.value}.toList()}.distinct()
    if(candidates.size==1){val candidate=candidates[0];if(candidate==lastCandidate)confirmations++ else{lastCandidate=candidate;confirmations=1};if(confirmations>=2){val seconds=(SystemClock.elapsedRealtime()-started)/1000.0;runOnUiThread{status.text="Candidate $candidate (${String.format("%.2f",seconds)} s). Verify against printed label before saving."};provider?.unbindAll()}}
    else if(candidates.size>1)runOnUiThread{status.text="Multiple numbers found: ${candidates.joinToString()}. Reposition label."}
   }.addOnCompleteListener{working=false;proxy.close()}
 }
 private fun reset(){provider?.unbindAll();location=null;stage=0;lastCandidate="";confirmations=0;status.text="Ready for Location QR";action.text="Start Location QR"}
 override fun onDestroy(){provider?.unbindAll();qr.close();text.close();executor.shutdown();super.onDestroy()}
}
