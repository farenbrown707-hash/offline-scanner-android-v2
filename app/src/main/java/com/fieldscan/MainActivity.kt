package com.fieldscan.offline

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.*
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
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
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
 private lateinit var preview: PreviewView
 private lateinit var status: TextView
 private lateinit var locationInfo: TextView
 private lateinit var counters: TextView
 private lateinit var action: Button
 private lateinit var list: LinearLayout
 private var location: String? = null
 private var stage=0
 private var qrStart=0L
 private var garmentStart=0L
 @Volatile private var working=false
 private var lastCandidate=""
 private var confirmations=0
 private var generation=0
 private var sessionCount=0
 private val executor=Executors.newSingleThreadExecutor()
 private val qr=BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
 private val text=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
 private var provider:ProcessCameraProvider?=null
 private val prefs by lazy {getSharedPreferences("garment_scanner",MODE_PRIVATE)}
 private val records=mutableListOf<JSONObject>()
 private val ui=Handler(Looper.getMainLooper())
 private val navy=Color.rgb(0,59,92)
 private val teal=Color.rgb(0,142,168)
 private val background=Color.rgb(238,243,246)
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 private fun round(c:Int,r:Int=16)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat()}
 private fun label(s:String,size:Float,color:Int=navy)=TextView(this).apply{text=s;textSize=size;setTextColor(color)}
 private fun gap(root:LinearLayout,n:Int){root.addView(View(this),LinearLayout.LayoutParams(1,dp(n)))}
 private fun nowDate()=SimpleDateFormat("dd/MM/yyyy",Locale.UK).format(Date())
 private fun todayKey(d:Date)=SimpleDateFormat("yyyy-MM-dd",Locale.UK).format(d)
 private fun weekKey(d:Date):String {val c=Calendar.getInstance(Locale.UK);c.time=d;c.firstDayOfWeek=Calendar.MONDAY;c.set(Calendar.DAY_OF_WEEK,Calendar.MONDAY);return todayKey(c.time)}

 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  try{val arr=JSONArray(prefs.getString("records","[]"));for(i in 0 until arr.length())records.add(arr.getJSONObject(i))}catch(_:Exception){}
  val scroll=ScrollView(this).apply{isFillViewport=true;setBackgroundColor(this@MainActivity.background);clipToPadding=false}
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(14),dp(16),dp(110))}
  scroll.addView(root)
  val brands=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  brands.addView(ImageView(this).apply{setImageResource(R.drawable.johnsons_workwear);scaleType=ImageView.ScaleType.FIT_CENTER},LinearLayout.LayoutParams(0,dp(55),1f))
  brands.addView(ImageView(this).apply{setImageResource(R.drawable.bae_systems);scaleType=ImageView.ScaleType.FIT_CENTER},LinearLayout.LayoutParams(0,dp(55),1f))
  root.addView(brands);gap(root,8)
  root.addView(label("Garment Scanner",23f).apply{typeface=Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER})
  root.addView(label("OFFLINE  •  v2.1 UI trial",11f,Color.DKGRAY).apply{gravity=Gravity.CENTER})
  gap(root,12)
  counters=label("Session 0   •   Today 0   •   Week 0",14f).apply{gravity=Gravity.CENTER;setPadding(dp(8),dp(12),dp(8),dp(12));background=round(Color.WHITE)}
  root.addView(counters);gap(root,12)
  status=label("Ready for Location QR",17f).apply{gravity=Gravity.CENTER;setPadding(dp(12),dp(13),dp(12),dp(13));background=round(Color.WHITE)}
  root.addView(status);gap(root,10)
  locationInfo=label("LOCATION  •  Not scanned",14f).apply{typeface=Typeface.DEFAULT_BOLD}
  root.addView(locationInfo);gap(root,10)
  val stages=label("① LOCATION     →     ② GARMENT     →     ✓ SAVED",12f,teal).apply{gravity=Gravity.CENTER}
  root.addView(stages);gap(root,8)
  action=Button(this).apply{text="START LOCATION QR";backgroundTintList=ColorStateList.valueOf(teal);setTextColor(Color.WHITE);isEnabled=true;setOnClickListener{if(stage==0){status.text="Starting camera...";startCamera()}else reset()}}
  root.addView(action,LinearLayout.LayoutParams(-1,dp(56)));gap(root,10)
  val cameraFrame=FrameLayout(this).apply{background=round(Color.rgb(19,34,46),18);clipToOutline=true}
  preview=PreviewView(this).apply{implementationMode=PreviewView.ImplementationMode.COMPATIBLE}
  cameraFrame.addView(preview,FrameLayout.LayoutParams(-1,-1))
  // Preview-only size: CameraX analysis frames and ML Kit OCR remain unchanged.
  root.addView(cameraFrame,LinearLayout.LayoutParams(-1,dp(255)))
  gap(root,16)
  val heading=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  heading.addView(label("Saved garments",18f).apply{typeface=Typeface.DEFAULT_BOLD},LinearLayout.LayoutParams(0,-2,1f))
  val undo=Button(this).apply{text="UNDO LAST";textSize=12f;setOnClickListener{undoLast()}}
  heading.addView(undo)
  root.addView(heading);gap(root,8)
  list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
  root.addView(list);gap(root,14)
  val share=Button(this).apply{text="SHARE TO ADMIN  /  CSV";textSize=16f;backgroundTintList=ColorStateList.valueOf(Color.rgb(21,133,75));setTextColor(Color.WHITE);setOnClickListener{shareCsv()}}
  root.addView(share,LinearLayout.LayoutParams(-1,dp(58)));gap(root,10)
  val clear=Button(this).apply{text="CLEAR SAVED RECORDS";textSize=16f;backgroundTintList=ColorStateList.valueOf(Color.rgb(177,49,54));setTextColor(Color.WHITE);setOnClickListener{clearRecords()}}
  root.addView(clear,LinearLayout.LayoutParams(-1,dp(58)))
  setContentView(scroll);renderRecords()
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.CAMERA),7)
 }
 private fun renderRecords(){
  val week=weekKey(Date())
  val todayCount=records.count{it.optString("date")==nowDate()}
  val weekCount=records.count{r->try{weekKey(SimpleDateFormat("dd/MM/yyyy",Locale.UK).parse(r.optString("date"))?:Date(0))==week}catch(_:Exception){false}}
  counters.text="SESSION  $sessionCount     TODAY  $todayCount     WEEK  $weekCount"
  list.removeAllViews()
  if(records.isEmpty()){list.addView(label("No saved garments yet",14f,Color.GRAY).apply{setPadding(dp(12),dp(14),dp(12),dp(14));background=round(Color.WHITE)});return}
  for((index,r) in records.asReversed().take(80).withIndex()){
   val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(13),dp(9),dp(13),dp(9));background=round(if(index==0)Color.rgb(222,244,247) else Color.WHITE,13)}
   val head=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
   head.addView(label(r.optString("garment"),19f).apply{typeface=Typeface.DEFAULT_BOLD},LinearLayout.LayoutParams(0,-2,1f))
   head.addView(label(r.optString("time"),12f,Color.DKGRAY))
   card.addView(head);card.addView(label(r.optString("location"),12f,Color.DKGRAY).apply{maxLines=2})
   list.addView(card);gap(list,6)
  }
  if(records.size>80)list.addView(label("Latest 80 shown; CSV includes all records.",12f,Color.DKGRAY))
 }
 private fun persist(){prefs.edit().putString("records",JSONArray(records).toString()).apply();renderRecords()}
 private fun undoLast(){
  val r=records.lastOrNull()?:run{Toast.makeText(this,"No scan to undo",Toast.LENGTH_SHORT).show();return}
  AlertDialog.Builder(this).setTitle("Undo last scan?").setMessage("Remove garment ${r.optString("garment")} from saved records?")
   .setNegativeButton("Cancel",null).setPositiveButton("Undo"){_,_->records.removeAt(records.lastIndex);if(sessionCount>0)sessionCount--;persist()}.show()
 }
 private fun clearRecords(){
  if(records.isEmpty())return
  AlertDialog.Builder(this).setTitle("Clear ${records.size} records?").setMessage("Export first. All locally saved records will be deleted.")
   .setNegativeButton("Cancel",null).setPositiveButton("Continue"){_,_->
    AlertDialog.Builder(this).setTitle("Final confirmation").setMessage("Permanently delete all saved garments?")
     .setNegativeButton("Keep records",null).setPositiveButton("DELETE ALL"){_,_->records.clear();sessionCount=0;persist();status.text="Records cleared"}.show()
   }.show()
 }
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
    location=value;stage=1;locationInfo.text="LOCATION  •  $value";action.text="CANCEL / RESET"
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
     val previous=records.lastOrNull{it.optString("garment")==candidate}
     if(previous!=null){
      status.text="DUPLICATE  •  $candidate\nPreviously scanned ${previous.optString("date")} ${previous.optString("time")}";status.setTextColor(Color.rgb(146,88,0));status.background=round(Color.rgb(255,242,215))
     }else{
      val now=Date()
      val record=JSONObject().put("location",location?:"").put("garment",candidate)
       .put("date",SimpleDateFormat("dd/MM/yyyy",Locale.UK).format(now))
       .put("time",SimpleDateFormat("HH:mm:ss",Locale.UK).format(now))
       .put("qr",qrSeconds).put("extraction",extraction)
      records.add(record);sessionCount++;persist()
      status.text="✓  GARMENT SAVED  •  $candidate";status.setTextColor(Color.rgb(14,112,54));status.background=round(Color.rgb(216,246,226))
      try{ToneGenerator(AudioManager.STREAM_MUSIC,90).apply{startTone(ToneGenerator.TONE_PROP_BEEP,180);ui.postDelayed({release()},350)}}catch(_:Exception){}
      try{val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;if(Build.VERSION.SDK_INT>=26)v.vibrate(VibrationEffect.createOneShot(100,VibrationEffect.DEFAULT_AMPLITUDE))else v.vibrate(100)}catch(_:Exception){}
     }
     ui.postDelayed({if(stage==2)reset()},1300)
    }
   }else if(candidates.size>1)status.text="Multiple numbers found. Reposition label."
  }.addOnCompleteListener{working=false;proxy.close()}
 }
 private fun reset(){generation++;provider?.unbindAll();location=null;locationInfo.text="LOCATION  •  Not scanned";stage=0;lastCandidate="";confirmations=0;status.text="Ready for Location QR";status.setTextColor(navy);status.background=round(Color.WHITE);action.text="START LOCATION QR"}
 private fun makeCsv():String{
  fun quote(s:String)="\""+s.replace("\"","\"\"")+"\""
  return buildString{
   append("Location,Garment ID,Date,Time,QR Extraction (s),Barcode Extraction (s)\r\n")
   for(r in records){append(listOf(r.optString("location"),r.optString("garment"),r.optString("date"),r.optString("time"),String.format(Locale.UK,"%.2f",r.optDouble("qr")),String.format(Locale.UK,"%.2f",r.optDouble("extraction"))).joinToString(","){quote(it)});append("\r\n")}
  }
 }
 private fun shareCsv(){
  if(records.isEmpty()){Toast.makeText(this,"No records to share",Toast.LENGTH_SHORT).show();return}
  val content="\uFEFF"+makeCsv()
  if(Build.VERSION.SDK_INT>=29){
   try{
    val values=ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,"garment_scans_${System.currentTimeMillis()}.csv");put(MediaStore.MediaColumns.MIME_TYPE,"text/csv");put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/GarmentScanner")}
    val uri=contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values)?:throw IllegalStateException("Cannot create CSV")
    contentResolver.openOutputStream(uri)?.use{it.write(content.toByteArray(Charsets.UTF_8))}?:throw IllegalStateException("Cannot write CSV")
    val intent=Intent(Intent.ACTION_SEND).apply{type="text/csv";putExtra(Intent.EXTRA_STREAM,uri);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)}
    startActivity(Intent.createChooser(intent,"Share garment CSV"))
   }catch(e:Exception){status.text="Share failed: ${e.message}"}
  }else{Toast.makeText(this,"CSV sharing requires Android 10 or later",Toast.LENGTH_LONG).show()}
 }
 override fun onDestroy(){generation++;provider?.unbindAll();qr.close();text.close();executor.shutdown();super.onDestroy()}
}
