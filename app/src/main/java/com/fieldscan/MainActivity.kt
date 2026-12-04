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
import android.util.AtomicFile
import java.io.File
import androidx.activity.result.contract.ActivityResultContracts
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
 private lateinit var stages: TextView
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
 private val backupFile by lazy { AtomicFile(File(filesDir,"garment_records_backup.json")) }
 private val createBackup=registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")){uri->
  if(uri!=null)try{
   val data=JSONObject().put("format","fieldscan-backup-v1").put("records",JSONArray(records)).put("scan_history",history()).toString()
   contentResolver.openOutputStream(uri)?.use{it.write(data.toByteArray(Charsets.UTF_8))}?:error("Cannot write file")
   Toast.makeText(this,"Backup saved successfully",Toast.LENGTH_LONG).show()
  }catch(e:Exception){Toast.makeText(this,"Backup failed: ${e.message}",Toast.LENGTH_LONG).show()}
 }
 private val openBackup=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri->
  if(uri!=null)try{
   val content=contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use{it.readText()}?:error("Cannot read file")
   val backup=JSONObject(content)
   require(backup.optString("format")=="fieldscan-backup-v1"){"Not a compatible garment backup"}
   val imported=backup.getJSONArray("records")
   val incoming=mutableListOf<JSONObject>()
   for(i in 0 until imported.length()){
    val r=imported.getJSONObject(i)
    require(r.optString("garment").matches(Regex("[0-9]{8}")) && r.optString("location").isNotBlank()){"Invalid garment record"}
    incoming.add(r)
   }
   val existing=records.map{it.optString("garment")}.toMutableSet()
   val additions=incoming.filter{existing.add(it.optString("garment"))}
   AlertDialog.Builder(this).setTitle("Restore backup?")
    .setMessage("${incoming.size} records in backup. ${additions.size} new records will be added; existing records will be kept. Continue?")
    .setNegativeButton("Cancel",null).setPositiveButton("RESTORE"){_,_->
     records.addAll(additions)
     // Merge historical counters by timestamp and garment ID, without duplicating events.
     val merged=history();val seen=mutableSetOf<String>()
     for(i in 0 until merged.length()){val h=merged.optJSONObject(i);if(h!=null)seen.add("${h.optString("id")}:${h.optLong("timestamp")}")}
     val old=backup.optJSONArray("scan_history")?:JSONArray()
     for(i in 0 until old.length()){val h=old.optJSONObject(i)?:continue;val key="${h.optString("id")}:${h.optLong("timestamp")}";if(h.optLong("timestamp")>0&&seen.add(key))merged.put(h)}
     prefs.edit().putString("scan_history",merged.toString()).commit()
     persist()
     Toast.makeText(this,"Restored ${additions.size} new records",Toast.LENGTH_LONG).show()
    }.show()
  }catch(e:Exception){Toast.makeText(this,"Restore failed: ${e.message}",Toast.LENGTH_LONG).show()}
 }
 private val ui=Handler(Looper.getMainLooper())
 private val navy=Color.rgb(0,59,92)
 private val teal=Color.rgb(0,142,168)
 private val backgroundColor=Color.rgb(238,243,246)
 private fun dp(n:Int)=(n*resources.displayMetrics.density).toInt()
 private fun round(c:Int,r:Int=16)=GradientDrawable().apply{setColor(c);cornerRadius=dp(r).toFloat()}
 private fun label(s:String,size:Float,color:Int=navy)=TextView(this).apply{text=s;textSize=size;setTextColor(color)}
 private fun gap(root:LinearLayout,n:Int){root.addView(View(this),LinearLayout.LayoutParams(1,dp(n)))}
 private fun todayKey(d:Date)=SimpleDateFormat("yyyy-MM-dd",Locale.UK).format(d)
 private fun weekKey(d:Date):String {val c=Calendar.getInstance(Locale.UK);c.time=d;c.firstDayOfWeek=Calendar.MONDAY;c.set(Calendar.DAY_OF_WEEK,Calendar.MONDAY);return todayKey(c.time)}
 private fun history():JSONArray=try{JSONArray(prefs.getString("scan_history","[]"))}catch(_:Exception){JSONArray()}
 private fun addHistory(id:String){val h=history();h.put(JSONObject().put("id",id).put("timestamp",System.currentTimeMillis()));prefs.edit().putString("scan_history",h.toString()).apply()}
 private fun removeLastHistory(id:String){val h=history();for(i in h.length()-1 downTo 0){if(h.optJSONObject(i)?.optString("id")==id){h.remove(i);break}};prefs.edit().putString("scan_history",h.toString()).apply()}
 private fun showStage(n:Int){val parts=listOf("LOCATION","GARMENT","✓ SAVED");val sb=android.text.SpannableStringBuilder(parts.joinToString("    →    "));var pos=0;for((i,p) in parts.withIndex()){if(i==n){sb.setSpan(android.text.style.StyleSpan(Typeface.BOLD),pos,pos+p.length,android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);sb.setSpan(android.text.style.ForegroundColorSpan(if(n==2)Color.rgb(14,112,54) else teal),pos,pos+p.length,android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)};pos+=p.length+if(i<2)9 else 0};stages.text=sb}

 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
  restoreRecords()
  val scroll=ScrollView(this).apply{isFillViewport=true;setBackgroundColor(backgroundColor);clipToPadding=false}
  val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(14),dp(16),dp(110))}
  scroll.addView(root)
  val brands=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  brands.addView(ImageView(this).apply{setImageResource(R.drawable.johnsons_workwear);scaleType=ImageView.ScaleType.FIT_CENTER},LinearLayout.LayoutParams(0,dp(55),1f))
  brands.addView(ImageView(this).apply{setImageResource(R.drawable.bae_systems);scaleType=ImageView.ScaleType.FIT_CENTER},LinearLayout.LayoutParams(0,dp(55),1f))
  root.addView(brands);gap(root,8)
  root.addView(label("Garment Scanner",23f).apply{typeface=Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER})
  root.addView(label("OFFLINE  •  v2.4 backup & restore",11f,Color.DKGRAY).apply{gravity=Gravity.CENTER})
  gap(root,12)
  counters=label("Session 0   •   Today 0   •   Week 0",14f).apply{gravity=Gravity.CENTER;setPadding(dp(8),dp(12),dp(8),dp(12));background=round(Color.WHITE)}
  root.addView(counters);gap(root,12)
  status=label("Ready for Location QR",17f).apply{gravity=Gravity.CENTER;setPadding(dp(12),dp(13),dp(12),dp(13));background=round(Color.WHITE)}
  root.addView(status);gap(root,10)
  locationInfo=label("LOCATION  •  Not scanned",14f).apply{typeface=Typeface.DEFAULT_BOLD}
  root.addView(locationInfo);gap(root,10)
  stages=label("",12f,Color.DKGRAY).apply{gravity=Gravity.CENTER}
  root.addView(stages);showStage(-1);gap(root,8)
  action=Button(this).apply{text="START LOCATION QR";backgroundTintList=ColorStateList.valueOf(teal);setTextColor(Color.WHITE);isEnabled=true;setOnClickListener{if(stage==0){status.text="Starting camera...";showStage(0);startCamera()}else reset()}}
  root.addView(action,LinearLayout.LayoutParams(-1,dp(56)));gap(root,10)
  val cameraFrame=FrameLayout(this).apply{background=round(Color.rgb(19,34,46),18);clipToOutline=true}
  preview=PreviewView(this).apply{implementationMode=PreviewView.ImplementationMode.COMPATIBLE}
  cameraFrame.addView(preview,FrameLayout.LayoutParams(-1,-1))
  root.addView(cameraFrame,LinearLayout.LayoutParams(-1,dp(255)))
  gap(root,16)
  val heading=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  heading.addView(label("Saved garments",18f).apply{typeface=Typeface.DEFAULT_BOLD},LinearLayout.LayoutParams(0,-2,1f))
  heading.addView(Button(this).apply{text="UNDO LAST";textSize=12f;setOnClickListener{undoLast()}})
  root.addView(heading);gap(root,8)
  list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};root.addView(list);gap(root,14)
  root.addView(Button(this).apply{text="SHARE TO ADMIN  /  CSV";textSize=16f;backgroundTintList=ColorStateList.valueOf(Color.rgb(21,133,75));setTextColor(Color.WHITE);setOnClickListener{shareCsv()}},LinearLayout.LayoutParams(-1,dp(58)))
  gap(root,10)
  root.addView(label("Backup & Restore",18f).apply{typeface=Typeface.DEFAULT_BOLD});gap(root,8)
  root.addView(Button(this).apply{text="BACKUP NOW";setOnClickListener{createBackup.launch("garment_backup_${SimpleDateFormat("yyyyMMdd_HHmmss",Locale.UK).format(Date())}.json")}},LinearLayout.LayoutParams(-1,dp(54)))
  gap(root,8)
  root.addView(Button(this).apply{text="RESTORE BACKUP";setOnClickListener{openBackup.launch(arrayOf("application/json","text/plain","application/octet-stream"))}},LinearLayout.LayoutParams(-1,dp(54)))
  gap(root,10)
  root.addView(Button(this).apply{text="CLEAR EXPORTED RECORDS";textSize=16f;backgroundTintList=ColorStateList.valueOf(Color.rgb(177,49,54));setTextColor(Color.WHITE);setOnClickListener{clearRecords()}},LinearLayout.LayoutParams(-1,dp(58)))
  setContentView(scroll);renderRecords()
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.CAMERA),7)
 }
 private fun renderRecords(){
  val h=history();val today=todayKey(Date());val week=weekKey(Date());var dayCount=0;var weekCount=0
  for(i in 0 until h.length()){val stamp=h.optJSONObject(i)?.optLong("timestamp")?:0L;if(stamp>0){val d=Date(stamp);if(todayKey(d)==today)dayCount++;if(weekKey(d)==week)weekCount++}}
  counters.text="SESSION  $sessionCount     TODAY  $dayCount     WEEK  $weekCount"
  list.removeAllViews()
  if(records.isEmpty()){list.addView(label("No saved garments awaiting export",14f,Color.GRAY).apply{setPadding(dp(12),dp(14),dp(12),dp(14));background=round(Color.WHITE)});return}
  for((index,r) in records.asReversed().take(80).withIndex()){
   val card=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(13),dp(9),dp(13),dp(9));background=round(if(index==0)Color.rgb(222,244,247) else Color.WHITE,13)}
   val head=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
   head.addView(label(r.optString("garment"),19f).apply{typeface=Typeface.DEFAULT_BOLD},LinearLayout.LayoutParams(0,-2,1f));head.addView(label(r.optString("time"),12f,Color.DKGRAY))
   card.addView(head);card.addView(label(r.optString("location"),12f,Color.DKGRAY).apply{maxLines=2});list.addView(card);gap(list,6)
  }
  if(records.size>80)list.addView(label("Latest 80 shown; CSV includes all records.",12f,Color.DKGRAY))
 }
 private fun restoreRecords(){
  val stored=prefs.getString("records",null)
  val valid=try{if(stored==null)null else JSONArray(stored)}catch(_:Exception){null}
  val arr=valid?:try{JSONArray(String(backupFile.openRead().use{it.readBytes()},Charsets.UTF_8))}catch(_:Exception){JSONArray()}
  for(i in 0 until arr.length())arr.optJSONObject(i)?.let{records.add(it)}
  if(valid==null&&records.isNotEmpty())prefs.edit().putString("records",JSONArray(records).toString()).commit()
 }
 private fun persist(){
  val data=JSONArray(records).toString()
  var stream:java.io.FileOutputStream?=null
  try{stream=backupFile.startWrite();stream.write(data.toByteArray(Charsets.UTF_8));backupFile.finishWrite(stream)}
  catch(e:Exception){if(stream!=null)backupFile.failWrite(stream);Toast.makeText(this,"Automatic backup failed: ${e.message}",Toast.LENGTH_LONG).show()}
  if(!prefs.edit().putString("records",data).commit())Toast.makeText(this,"Could not save records",Toast.LENGTH_LONG).show()
  renderRecords()
 }
 private fun undoLast(){val r=records.lastOrNull()?:run{Toast.makeText(this,"No scan to undo",Toast.LENGTH_SHORT).show();return};AlertDialog.Builder(this).setTitle("Undo last scan?").setMessage("Remove garment ${r.optString("garment")}?").setNegativeButton("Cancel",null).setPositiveButton("Undo"){_,_->records.removeAt(records.lastIndex);removeLastHistory(r.optString("garment"));if(sessionCount>0)sessionCount--;persist()}.show()}
 private fun clearRecords(){if(records.isEmpty())return;AlertDialog.Builder(this).setTitle("Clear ${records.size} exported records?").setMessage("Only continue after confirming your CSV has been sent to Admin. Daily and weekly totals will remain.").setNegativeButton("Cancel",null).setPositiveButton("Continue"){_,_->AlertDialog.Builder(this).setTitle("Final confirmation").setMessage("Permanently remove these records from the export list?").setNegativeButton("Keep records",null).setPositiveButton("DELETE RECORDS"){_,_->records.clear();sessionCount=0;persist();status.text="Export list cleared. Session reset."}.show()}.show()}
 private fun startCamera(){
  if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){status.text="Camera permission required";return}
  if(stage==0)qrStart=SystemClock.elapsedRealtime() else garmentStart=SystemClock.elapsedRealtime()
  val token=++generation;val future=ProcessCameraProvider.getInstance(this)
  future.addListener({try{if(token!=generation)return@addListener;provider=future.get();val p=Preview.Builder().build().also{it.surfaceProvider=preview.surfaceProvider};val analysis=ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build();analysis.setAnalyzer(executor){process(it,token)};provider?.unbindAll();provider?.bindToLifecycle(this,CameraSelector.DEFAULT_BACK_CAMERA,p,analysis);status.text=if(stage==0)"Point at Location QR" else "Point at whole garment label"}catch(e:Exception){status.text="Camera error: ${e.message}"}},ContextCompat.getMainExecutor(this))
 }
 @androidx.annotation.OptIn(ExperimentalGetImage::class)
 private fun process(proxy:ImageProxy,token:Int){
  val media=proxy.image;if(media==null||working||token!=generation||stage==2){proxy.close();return};working=true
  val image=InputImage.fromMediaImage(media,proxy.imageInfo.rotationDegrees)
  if(stage==0)qr.process(image).addOnSuccessListener{results->val value=results.firstOrNull()?.rawValue;if(!value.isNullOrBlank()&&token==generation&&stage==0){location=value;stage=1;locationInfo.text="LOCATION  •  $value";action.text="CANCEL / RESET";showStage(0);status.text="Location recorded. Opening garment scanner";ui.postDelayed({if(stage==1&&token==generation){showStage(1);startCamera()}},180)}}.addOnCompleteListener{working=false;proxy.close()}
  else text.process(image).addOnSuccessListener{result->
   if(token!=generation||stage!=1)return@addOnSuccessListener
   val candidates=result.textBlocks.flatMap{it.lines}.flatMap{line->Regex("(?<!\\d)\\d{8}(?!\\d)").findAll(line.text).map{it.value}.toList()}.distinct()
   if(candidates.size==1){val candidate=candidates[0];if(candidate==lastCandidate)confirmations++ else{lastCandidate=candidate;confirmations=1}
    if(confirmations>=2){val extraction=(SystemClock.elapsedRealtime()-garmentStart)/1000.0;val qrSeconds=(garmentStart-qrStart)/1000.0;stage=2;generation++;provider?.unbindAll()
     val previous=records.lastOrNull{it.optString("garment")==candidate}
     if(previous!=null){status.text="DUPLICATE  •  $candidate\nPreviously scanned ${previous.optString("date")} ${previous.optString("time")}";status.setTextColor(Color.rgb(146,88,0));status.background=round(Color.rgb(255,242,215))}
     else{val now=Date();val record=JSONObject().put("location",location?:"").put("garment",candidate).put("date",SimpleDateFormat("dd/MM/yyyy",Locale.UK).format(now)).put("time",SimpleDateFormat("HH:mm:ss",Locale.UK).format(now)).put("qr",qrSeconds).put("extraction",extraction);records.add(record);sessionCount++;addHistory(candidate);persist();showStage(2);status.text="✓  GARMENT SAVED  •  $candidate";status.setTextColor(Color.rgb(14,112,54));status.background=round(Color.rgb(216,246,226));try{ToneGenerator(AudioManager.STREAM_MUSIC,90).apply{startTone(ToneGenerator.TONE_PROP_BEEP,180);ui.postDelayed({release()},350)}}catch(_:Exception){};try{val v=getSystemService(VIBRATOR_SERVICE) as Vibrator;if(Build.VERSION.SDK_INT>=26)v.vibrate(VibrationEffect.createOneShot(100,VibrationEffect.DEFAULT_AMPLITUDE))else v.vibrate(100)}catch(_:Exception){}}
     ui.postDelayed({if(stage==2)reset()},1300)
    }
   }else if(candidates.size>1)status.text="Multiple numbers found. Reposition label."
  }.addOnCompleteListener{working=false;proxy.close()}
 }
 private fun reset(){generation++;provider?.unbindAll();location=null;locationInfo.text="LOCATION  •  Not scanned";stage=0;lastCandidate="";confirmations=0;showStage(-1);status.text="Ready for Location QR";status.setTextColor(navy);status.background=round(Color.WHITE);action.text="START LOCATION QR"}
 private fun makeCsv(): String {
  fun quote(value: String): String = "\"" + value.replace("\"", "\"\"") + "\""
  return buildString {
   append("Location,Garment ID,Date,Time,QR Extraction (s),Barcode Extraction (s)\r\n")
   for (r in records) {
    val fields = listOf(
     r.optString("location"), r.optString("garment"),
     r.optString("date"), r.optString("time"),
     String.format(Locale.UK, "%.2f", r.optDouble("qr")),
     String.format(Locale.UK, "%.2f", r.optDouble("extraction"))
    )
    append(fields.joinToString(",") { quote(it) })
    append("\r\n")
   }
  }
 }
 private fun shareCsv(){if(records.isEmpty()){Toast.makeText(this,"No records to share",Toast.LENGTH_SHORT).show();return};val content="\uFEFF"+makeCsv();if(Build.VERSION.SDK_INT>=29){try{val values=ContentValues().apply{put(MediaStore.MediaColumns.DISPLAY_NAME,"garment_scans_${System.currentTimeMillis()}.csv");put(MediaStore.MediaColumns.MIME_TYPE,"text/csv");put(MediaStore.MediaColumns.RELATIVE_PATH,"Download/GarmentScanner")};val uri=contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,values)?:throw IllegalStateException("Cannot create CSV");contentResolver.openOutputStream(uri)?.use{it.write(content.toByteArray(Charsets.UTF_8))}?:throw IllegalStateException("Cannot write CSV");val intent=Intent(Intent.ACTION_SEND).apply{type="text/csv";putExtra(Intent.EXTRA_STREAM,uri);addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)};startActivity(Intent.createChooser(intent,"Share garment CSV"))}catch(e:Exception){status.text="Share failed: ${e.message}"}}else Toast.makeText(this,"CSV sharing requires Android 10 or later",Toast.LENGTH_LONG).show()}
 override fun onDestroy(){generation++;provider?.unbindAll();qr.close();text.close();executor.shutdown();super.onDestroy()}
}
