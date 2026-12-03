package com.fieldscan.offline

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.widget.*
import androidx.appcompat.app.AlertDialog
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
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
 private lateinit var preview: PreviewView
 private lateinit var status: TextView
 private lateinit var locationInfo: TextView
 private lateinit var countInfo: TextView
 private lateinit var action: Button
 private var location: String? = null
 private var stage = 0
 private var qrStart = 0L
 private var garmentStart = 0L
 @Volatile private var working = false
 private var lastCandidate = ""
 private var confirmations = 0
 private var generation = 0
 private val executor = Executors.newSingleThreadExecutor()
 private val qr = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
 private val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
 private var provider: ProcessCameraProvider? = null
 private val prefs by lazy { getSharedPreferences("garment_scanner", MODE_PRIVATE) }
 private val records = mutableListOf<JSONObject>()
 private val ui = android.os.Handler(android.os.Looper.getMainLooper())
 private var csvToSave = ""
 private val csvRequestCode = 203

 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  try { val saved=JSONArray(prefs.getString("records","[]"));for(i in 0 until saved.length())records.add(saved.getJSONObject(i)) }catch(_:Exception){}
  val density=resources.displayMetrics.density
  val pad=(16*density).toInt()
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(pad,pad,pad,pad);setBackgroundColor(Color.rgb(239,243,246))}
  val logos=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setBackgroundColor(Color.WHITE)}
  logos.addView(ImageView(this).apply{setImageResource(R.drawable.johnsons_workwear);scaleType=ImageView.ScaleType.FIT_CENTER},LinearLayout.LayoutParams(0,(70*density).toInt(),1f))
  logos.addView(ImageView(this).apply{setImageResource(R.drawable.bae_systems);scaleType=ImageView.ScaleType.FIT_CENTER},LinearLayout.LayoutParams(0,(70*density).toInt(),1f))
  root.addView(logos)
  root.addView(TextView(this).apply{text="GARMENT SCANNER";textSize=20f;gravity=Gravity.CENTER;setTextColor(Color.rgb(0,59,92));setPadding(0,pad,0,pad/2)})
  status=TextView(this).apply{textSize=18f;text="Ready for Location QR";gravity=Gravity.CENTER;setPadding(0,pad/2,0,pad/2)}
  locationInfo=TextView(this).apply{text="Location: Not scanned";textSize=14f;setPadding(0,pad/2,0,pad/2)}
  action=Button(this).apply{text="START LOCATION QR";isEnabled=true;backgroundTintList=android.content.res.ColorStateList.valueOf(Color.rgb(8,127,189));setOnClickListener{if(stage==0){status.text="Starting camera...";startCamera()}else reset()}}
  preview=PreviewView(this).apply{implementationMode=PreviewView.ImplementationMode.COMPATIBLE}
  countInfo=TextView(this).apply{textSize=14f;gravity=Gravity.CENTER}
  val export=Button(this).apply{text="EXPORT CSV";setOnClickListener{exportCsv()}}
  val clear=Button(this).apply{text="CLEAR RECORDS";setOnClickListener{AlertDialog.Builder(this@MainActivity).setTitle("Clear records?").setMessage("Export first if you need a copy. This deletes all locally saved records.").setNegativeButton("Cancel",null).setPositiveButton("Clear"){_,_->records.clear();persist();status.text="Records cleared"}.show()}}
  root.addView(status);root.addView(locationInfo);root.addView(action,LinearLayout.LayoutParams(-1,(56*density).toInt()))
  root.addView(preview,LinearLayout.LayoutParams(-1,0,1f));root.addView(countInfo)
  val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
  row.addView(export,LinearLayout.LayoutParams(0,(52*density).toInt(),1f));row.addView(clear,LinearLayout.LayoutParams(0,(52*density).toInt(),1f))
  root.addView(row);setContentView(root);updateCount()
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.CAMERA),7)
 }
 private fun updateCount(){countInfo.text="Saved records: ${records.size}"}
 private fun persist(){prefs.edit().putString("records",JSONArray(records).toString()).apply();updateCount()}
 private fun startCamera(){
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){status.text="Camera permission required";return}
  if(stage==0)qrStart=SystemClock.elapsedRealtime() else garmentStart=SystemClock.elapsedRealtime()
  val token=++generation
  val future=ProcessCameraProvider.getInstance(this)
  future.addListener({try{
   if(token!=generation)return@addListener
   provider=future.get()
   val p=Preview.Builder().build().also{it.surfaceProvider=preview.surfaceProvider}
   val analysis=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
   analysis.setAnalyzer(executor){process(it,token)}
   provider?.unbindAll();provider?.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,p,analysis)
   status.text=if(stage==0)"Point at Location QR" else "Point at whole garment label"
  }catch(e:Exception){status.text="Camera error: ${e.message}"}},ContextCompat.getMainExecutor(this))
 }
 @androidx.annotation.OptIn(ExperimentalGetImage::class)
 private fun process(proxy:ImageProxy,token:Int){
  val media=proxy.image
  if(media==null||working||token!=generation||stage==2){proxy.close();return}
  working=true
  val image=InputImage.fromMediaImage(media,proxy.imageInfo.rotationDegrees)
  if(stage==0)qr.process(image).addOnSuccessListener{results->
   val value=results.firstOrNull()?.rawValue
   if(!value.isNullOrBlank()&&token==generation&&stage==0){
    location=value;stage=1;locationInfo.text="Location: $value";action.text="CANCEL / RESET"
    status.text="Location recorded. Opening garment scanner"
    ui.postDelayed({if(stage==1&&token==generation)startCamera()},180)
   }
  }.addOnCompleteListener{working=false;proxy.close()}
  else text.process(image).addOnSuccessListener{result->
   if(token!=generation||stage!=1)return@addOnSuccessListener
   val candidates=result.textBlocks.flatMap{it.lines}.flatMap{line->Regex("(?<!\\d)\\d{8}(?!\\d)").findAll(line.text).map{it.value}.toList()}.distinct()
   if(candidates.size==1){
    val candidate=candidates[0]
    if(candidate==lastCandidate)confirmations++ else{lastCandidate=candidate;confirmations=1}
    if(confirmations>=2){
     val extraction=(SystemClock.elapsedRealtime()-garmentStart)/1000.0
     val qrSeconds=(garmentStart-qrStart)/1000.0
     stage=2;generation++;provider?.unbindAll()
     if(records.any{it.optString("garment")==candidate})status.text="DUPLICATE: $candidate (not saved)"
     else{
      val now=Date()
      val record=JSONObject().put("location",location?:"").put("garment",candidate)
       .put("date",SimpleDateFormat("dd/MM/yyyy",Locale.UK).format(now))
       .put("time",SimpleDateFormat("HH:mm:ss",Locale.UK).format(now))
       .put("qr",qrSeconds).put("extraction",extraction)
      records.add(record);persist();status.text="SAVED $candidate (${String.format(Locale.UK,"%.2f",extraction)} s)"
      try{ToneGenerator(AudioManager.STREAM_MUSIC,85).apply{startTone(ToneGenerator.TONE_PROP_BEEP,170);ui.postDelayed({release()},350)}}catch(_:Exception){}
      try{val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;if(Build.VERSION.SDK_INT>=26)v.vibrate(VibrationEffect.createOneShot(100,VibrationEffect.DEFAULT_AMPLITUDE))else v.vibrate(100)}catch(_:Exception){}
     }
     ui.postDelayed({if(stage==2)reset()},1100)
    }
   }else if(candidates.size>1)status.text="Multiple numbers found. Reposition label."
  }.addOnCompleteListener{working=false;proxy.close()}
 }
 private fun reset(){generation++;provider?.unbindAll();location=null;locationInfo.text="Location: Not scanned";stage=0;lastCandidate="";confirmations=0;status.text="Ready for Location QR";action.text="START LOCATION QR"}
 private fun exportCsv(){
  if(records.isEmpty()){Toast.makeText(this,"No records to export",Toast.LENGTH_SHORT).show();return}
  fun quote(s:String)="\""+s.replace("\"","\"\"")+"\""
  csvToSave=buildString{append("Location,Garment ID,Date,Time,QR Extraction (s),Barcode Extraction (s)\r\n")
   for(r in records){append(listOf(r.optString("location"),r.optString("garment"),r.optString("date"),r.optString("time"),String.format(Locale.UK,"%.2f",r.optDouble("qr")),String.format(Locale.UK,"%.2f",r.optDouble("extraction"))).joinToString(","){quote(it)});append("\r\n")}}
  try{
   val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{
    addCategory(Intent.CATEGORY_OPENABLE)
    type="text/csv"
    putExtra(Intent.EXTRA_TITLE,"garment_scans_${System.currentTimeMillis()}.csv")
   }
   startActivityForResult(intent,csvRequestCode)
  }catch(e:Exception){status.text="Export error: ${e.message}"}
 }
 @Deprecated("Legacy result callback for Android's document picker")
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
  super.onActivityResult(requestCode,resultCode,data)
  if(requestCode!=csvRequestCode||resultCode!=Activity.RESULT_OK)return
  val uri=data?.data?:return
  try{contentResolver.openOutputStream(uri)?.use{it.write(("\uFEFF"+csvToSave).toByteArray(Charsets.UTF_8))}
   ?:throw IllegalStateException("Cannot open selected file")
   Toast.makeText(this,"CSV saved",Toast.LENGTH_LONG).show()
  }catch(e:Exception){status.text="CSV save failed: ${e.message}"}
 }
 override fun onDestroy(){generation++;provider?.unbindAll();qr.close();text.close();executor.shutdown();super.onDestroy()}
}
