package com.fieldscan.offline

import android.Manifest
import android.app.Activity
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
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
 private lateinit var preview: PreviewView
 private lateinit var status: TextView
 private lateinit var locationInfo: TextView
 private lateinit var countInfo: TextView
 private lateinit var action: Button
 private lateinit var list: LinearLayout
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
 private val ui = Handler(Looper.getMainLooper())
 private var csvToSave = ""
 private val csvRequestCode = 203
 private val navy=Color.rgb(0,59,92)
 private val turquoise=Color.rgb(0,142,168)
 private val bg=Color.rgb(238,243,246)
 private fun dp(x:Int)=(x*resources.displayMetrics.density).toInt()
 private fun rounded(color:Int,radius:Int=16)=GradientDrawable().apply{setColor(color);cornerRadius=dp(radius).toFloat()}
 private fun label(text:String,size:Float,color:Int=navy)=TextView(this).apply{this.text=text;textSize=size;setTextColor(color)}
 private fun space(parent:LinearLayout,height:Int){parent.addView(View(this),LinearLayout.LayoutParams(1,dp(height)))}

 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  try{val stored=JSONArray(prefs.getString("records","[]"));for(i in 0 until stored.length())records.add(stored.getJSONObject(i))}catch(_:Exception){}
  val scroll=ScrollView(this).apply{isFillViewport=true;setBackgroundColor(bg)}
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(14),dp(16),dp(24))}
  scroll.addView(root)
  val brands=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  brands.addView(ImageView(this).apply{setImageResource(R.drawable.johnsons_workwear);scaleType=ImageView.ScaleType.FIT_CENTER},LinearLayout.LayoutParams(0,dp(56),1f))
  brands.addView(ImageView(this).apply{setImageResource(R.drawable.bae_systems);scaleType=ImageView.ScaleType.FIT_CENTER},LinearLayout.LayoutParams(0,dp(56),1f))
  root.addView(brands)
  space(root,12)
  root.addView(label("GARMENT SCANNER",22f).apply{typeface=Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER})
  root.addView(label("Offline recognition  •  Ready for site use",12f,Color.DKGRAY).apply{gravity=Gravity.CENTER})
  space(root,16)
  status=label("Ready for Location QR",17f).apply{gravity=Gravity.CENTER;setPadding(dp(12),dp(15),dp(12),dp(15));background=rounded(Color.WHITE)}
  root.addView(status)
  space(root,10)
  locationInfo=label("LOCATION  •  Not scanned",14f).apply{typeface=Typeface.DEFAULT_BOLD}
  root.addView(locationInfo)
  space(root,10)
  action=Button(this).apply{text="START LOCATION QR";isEnabled=true;alpha=1f;backgroundTintList=ColorStateList.valueOf(turquoise);setTextColor(Color.WHITE);setOnClickListener{if(stage==0){status.text="Starting camera...";startCamera()}else reset()}}
  root.addView(action,LinearLayout.LayoutParams(-1,dp(56)))
  space(root,12)
  val cameraFrame=FrameLayout(this).apply{background=rounded(Color.rgb(19,34,46),18);clipToOutline=true}
  preview=PreviewView(this).apply{implementationMode=PreviewView.ImplementationMode.COMPATIBLE}
  cameraFrame.addView(preview,FrameLayout.LayoutParams(-1,-1))
  // Preview-only resize: OCR receives unchanged CameraX frames.
  root.addView(cameraFrame,LinearLayout.LayoutParams(-1,dp(255)))
  space(root,18)
  val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  row.addView(label("SAVED GARMENTS",17f).apply{typeface=Typeface.DEFAULT_BOLD},LinearLayout.LayoutParams(0,-2,1f))
  countInfo=label("0 saved",13f,turquoise).apply{gravity=Gravity.END}
  row.addView(countInfo)
  root.addView(row)
  space(root,8)
  list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
  root.addView(list)
  space(root,14)
  val share=Button(this).apply{text="SHARE TO ADMIN  /  CSV";textSize=16f;backgroundTintList=ColorStateList.valueOf(Color.rgb(21,133,75));setTextColor(Color.WHITE);setOnClickListener{shareCsv()}}
  root.addView(share,LinearLayout.LayoutParams(-1,dp(58)))
  space(root,8)
  val clear=Button(this).apply{text="CLEAR SAVED RECORDS";textSize=16f;backgroundTintList=ColorStateList.valueOf(Color.rgb(177,49,54));setTextColor(Color.WHITE);setOnClickListener{
   AlertDialog.Builder(this@MainActivity).setTitle("Clear ${records.size} saved records?")
    .setMessage("Export your records first. This cannot be undone.")
    .setNegativeButton("Cancel",null).setPositiveButton("Clear records"){_,_->records.clear();persist();status.text="Records cleared"}.show()
  }}
  root.addView(clear,LinearLayout.LayoutParams(-1,dp(58)))
  setContentView(scroll)
  renderRecords()
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.CAMERA),7)
 }
 private fun renderRecords(){
  countInfo.text="${records.size} saved";list.removeAllViews()
  if(records.isEmpty()){list.addView(label("No garments scanned yet",14f,Color.GRAY).apply{setPadding(dp(12),dp(16),dp(12),dp(16));background=rounded(Color.WHITE)});return}
  for(r in records.asReversed().take(80)){
   val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(10),dp(14),dp(10));background=rounded(Color.WHITE,12)}
   val head=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
   head.addView(label(r.optString("garment"),19f).apply{typeface=Typeface.DEFAULT_BOLD},LinearLayout.LayoutParams(0,-2,1f))
   head.addView(label(r.optString("time"),12f,Color.DKGRAY))
   card.addView(head)
   card.addView(label(r.optString("location"),12f,Color.DKGRAY).apply{maxLines=2})
   list.addView(card);space(list,7)
  }
  if(records.size>80)list.addView(label("Showing latest 80. CSV includes all ${records.size} records.",12f,Color.DKGRAY))
 }
 private fun persist(){prefs.edit().putString("records",JSONArray(records).toString()).apply();renderRecords()}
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
     if(records.any{it.optString("garment")==candidate}){
      status.text="DUPLICATE  •  $candidate (not saved)";status.setTextColor(Color.rgb(146,88,0));status.background=rounded(Color.rgb(255,242,215))
     }else{
      val now=Date()
      val record=JSONObject().put("location",location?:"").put("garment",candidate)
       .put("date",SimpleDateFormat("dd/MM/yyyy",Locale.UK).format(now))
       .put("time",SimpleDateFormat("HH:mm:ss",Locale.UK).format(now))
       .put("qr",qrSeconds).put("extraction",extraction)
      records.add(record);persist()
      status.text="✓  GARMENT SAVED  •  $candidate";status.setTextColor(Color.rgb(14,112,54));status.background=rounded(Color.rgb(216,246,226))
      try{ToneGenerator(AudioManager.STREAM_MUSIC,90).apply{startTone(ToneGenerator.TONE_PROP_BEEP,180);ui.postDelayed({release()},350)}}catch(_:Exception){}
      try{val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;if(Build.VERSION.SDK_INT>=26)v.vibrate(VibrationEffect.createOneShot(100,VibrationEffect.DEFAULT_AMPLITUDE))else v.vibrate(100)}catch(_:Exception){}
     }
     ui.postDelayed({if(stage==2)reset()},1300)
    }
   }else if(candidates.size>1)status.text="Multiple numbers found. Reposition label."
  }.addOnCompleteListener{working=false;proxy.close()}
 }
 private fun reset(){generation++;provider?.unbindAll();location=null;locationInfo.text="LOCATION  •  Not scanned";stage=0;lastCandidate="";confirmations=0;status.text="Ready for Location QR";status.setTextColor(navy);status.background=rounded(Color.WHITE);action.text="START LOCATION QR"}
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
  }else{
   csvToSave=content
   val intent=Intent(Intent.ACTION_CREATE_DOCUMENT).apply{addCategory(Intent.CATEGORY_OPENABLE);type="text/csv";putExtra(Intent.EXTRA_TITLE,"garment_scans_${System.currentTimeMillis()}.csv")}
   startActivityForResult(intent,csvRequestCode)
  }
 }
 @Deprecated("Legacy result callback for Android's document picker")
 override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?){
  super.onActivityResult(requestCode,resultCode,data)
  if(requestCode!=csvRequestCode||resultCode!=Activity.RESULT_OK)return
  val uri=data?.data?:return
  try{contentResolver.openOutputStream(uri)?.use{it.write(csvToSave.toByteArray(Charsets.UTF_8))}?:throw IllegalStateException("Cannot write CSV");Toast.makeText(this,"CSV saved",Toast.LENGTH_LONG).show()}
  catch(e:Exception){status.text="CSV save failed: ${e.message}"}
 }
 override fun onDestroy(){generation++;provider?.unbindAll();qr.close();text.close();executor.shutdown();super.onDestroy()}
}
