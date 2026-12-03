package com.fieldscan.offline

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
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
 private lateinit var locationInfo: TextView
 private lateinit var action: Button
 private var location: String? = null
 private var stage = 0
 private var started = 0L
 @Volatile private var working = false
 private var lastCandidate = ""
 private var confirmations = 0
 private val executor = Executors.newSingleThreadExecutor()
 private val qr = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
 private val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
 private var provider: ProcessCameraProvider? = null

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  val density = resources.displayMetrics.density
  val pad = (16*density).toInt()
  val root = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(pad,pad,pad,pad);setBackgroundColor(Color.rgb(239,243,246)) }
  val logos = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setBackgroundColor(Color.WHITE) }
  logos.addView(ImageView(this).apply { setImageResource(R.drawable.johnsons_workwear);scaleType=ImageView.ScaleType.FIT_CENTER },LinearLayout.LayoutParams(0,(70*density).toInt(),1f))
  logos.addView(ImageView(this).apply { setImageResource(R.drawable.bae_systems);scaleType=ImageView.ScaleType.FIT_CENTER },LinearLayout.LayoutParams(0,(70*density).toInt(),1f))
  root.addView(logos)
  root.addView(TextView(this).apply { text="GARMENT SCANNER";textSize=20f;gravity=Gravity.CENTER;setTextColor(Color.rgb(0,59,92));setPadding(0,pad,0,pad/2) })
  status=TextView(this).apply { textSize=18f;text="Ready for Location QR";gravity=Gravity.CENTER;setPadding(0,pad/2,0,pad/2) }
  locationInfo=TextView(this).apply { text="Location: Not scanned";textSize=14f;setPadding(0,pad/2,0,pad/2) }
  action=Button(this).apply { text="START LOCATION QR";isEnabled=true;alpha=1f;backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(8,127,189));setOnClickListener { if(stage==0){status.text="Starting camera...";startCamera()}else reset() } }
  preview=PreviewView(this).apply { implementationMode=PreviewView.ImplementationMode.COMPATIBLE }
  root.addView(status);root.addView(locationInfo);root.addView(action,LinearLayout.LayoutParams(-1,(58*density).toInt()))
  root.addView(preview,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED) ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.CAMERA),7)
 }
 private fun startCamera() {
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){status.text="Camera permission required";return}
  started=SystemClock.elapsedRealtime()
  val future=ProcessCameraProvider.getInstance(this)
  future.addListener({try{
   provider=future.get()
   val p=Preview.Builder().build().also{it.surfaceProvider=preview.surfaceProvider}
   val analysis=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
   analysis.setAnalyzer(executor){process(it)}
   provider?.unbindAll();provider?.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,p,analysis)
   status.text=if(stage==0)"Point at Location QR" else "Point at whole garment label"
  }catch(e:Exception){status.text="Camera error: ${e.message}"}},ContextCompat.getMainExecutor(this))
 }
 @androidx.annotation.OptIn(ExperimentalGetImage::class)
 private fun process(proxy:ImageProxy){
  val media=proxy.image
  if(media==null||working){proxy.close();return}
  working=true
  val image=InputImage.fromMediaImage(media,proxy.imageInfo.rotationDegrees)
  if(stage==0) qr.process(image).addOnSuccessListener{results->
   val value=results.firstOrNull()?.rawValue
   if(!value.isNullOrBlank()&&stage==0){location=value;stage=1;locationInfo.text="Location: $value";action.text="CANCEL / RESET";status.text="Location recorded. Opening garment scanner";android.os.Handler(mainLooper).postDelayed({startCamera()},120)}
  }.addOnCompleteListener{working=false;proxy.close()}
  else text.process(image).addOnSuccessListener{result->
   val candidates=result.textBlocks.flatMap{it.lines}.flatMap{line->Regex("(?<!\\d)\\d{8}(?!\\d)").findAll(line.text).map{it.value}.toList()}.distinct()
   if(candidates.size==1){val candidate=candidates[0];if(candidate==lastCandidate)confirmations++ else{lastCandidate=candidate;confirmations=1}
    if(confirmations>=2){val seconds=(SystemClock.elapsedRealtime()-started)/1000.0;status.text="Candidate $candidate (${String.format("%.2f",seconds)} s). Verify against label.";provider?.unbindAll()}}
   else if(candidates.size>1)status.text="Multiple numbers found. Reposition label."
  }.addOnCompleteListener{working=false;proxy.close()}
 }
 private fun reset(){provider?.unbindAll();location=null;locationInfo.text="Location: Not scanned";stage=0;lastCandidate="";confirmations=0;status.text="Ready for Location QR";action.text="START LOCATION QR"}
 override fun onDestroy(){provider?.unbindAll();qr.close();text.close();executor.shutdown();super.onDestroy()}
}
