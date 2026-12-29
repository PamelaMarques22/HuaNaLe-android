package cn.huanale

import android.app.*
import android.content.*
import android.graphics.ImageDecoder
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.*
import android.view.WindowManager
import androidx.activity.*
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.*
import java.time.LocalDate

class MainActivity:ComponentActivity() {
    var opened by mutableStateOf(false)
    var locked by mutableStateOf(false)
    var draft by mutableStateOf<Bill?>(null)
    var archive by mutableStateOf<Pair<Uri,Boolean>?>(null)
    var busy by mutableStateOf(false)
    val snackbar=SnackbarHostState()
    fun say(text:String){ lifecycleScope.launch { snackbar.currentSnackbarData?.dismiss();snackbar.showSnackbar(text) } }
    fun runTask(error:String="操作未完成，请检查文件或存储空间",task:()->String){
        if(busy) {say("正在处理上一项操作");return}
        busy=true
        lifecycleScope.launch {
            try {say(withContext(Dispatchers.IO){task()})}
            catch(_:Exception){failure(error);say(error)}
            finally {busy=false;revision.value++}
        }
    }
    val file=registerForActivityResult(OpenDocument()){ uri ->
        if(uri!=null) runTask("无法导入，请选择解压后的微信或支付宝账单"){ importFile(uri) }
    }
    val tree=registerForActivityResult(OpenDocumentTree()){ uri ->
        if(uri!=null) runTask("目录授权失败，请选择本机普通文件夹"){
            contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
            prefs.edit().putString("dir",uri.toString()).apply()
            schedule()
            "已开启定期导入"
        }
    }
    fun stopDirectory(){
        prefs.getString("dir",null)?.let {
            runCatching {contentResolver.releasePersistableUriPermission(Uri.parse(it),Intent.FLAG_GRANT_READ_URI_PERMISSION)}
        }
        prefs.edit().remove("dir").apply()
        schedule()
        revision.value++
    }
    val backup=registerForActivityResult(CreateDocument("application/octet-stream")){if(it!=null)archive=it to false}
    val recover=registerForActivityResult(OpenDocument()){if(it!=null)archive=it to true}
    fun handleArchive(pair:Pair<Uri,Boolean>,password:CharArray){
        archive=null
        runTask("操作失败，请核对密码、文件完整性和大小") {
            try {
                if(pair.second){
                    val encrypted=requireNotNull(contentResolver.openInputStream(pair.first)).use {it.bounded(64*1024*1024)}
                    store.restore(Vault.open(encrypted,password))
                    prefs.edit().apply {prefs.all.keys.filter {it.startsWith("scan")}.forEach {remove(it)} }.apply()
                    "已恢复本地账本"
                } else {
                    val data=Vault.seal(store.dump(),password)
                    requireNotNull(contentResolver.openOutputStream(pair.first,"wt")).use {it.write(data)}
                    "已保存加密备份"
                }
            } finally {password.fill(' ')}
        }
    }
    val photo=registerForActivityResult(OpenDocument()){uri->
        if(uri!=null) lifecycleScope.launch {
            busy=true
            try {
                val bitmap=withContext(Dispatchers.IO){
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)){decoder,info,_ ->
                        decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetSampleSize((maxOf(info.size.width,info.size.height)+2399)/2400)
                    }
                }
                val reader=TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                reader.process(InputImage.fromBitmap(bitmap,0)).addOnCompleteListener { result ->
                    reader.close()
                    bitmap.recycle()
                    busy=false
                    val raw=if(result.isSuccessful) result.result.text else ""
                    val p=when { "支付宝" in raw -> ALI; "微信" in raw -> WX;else->"其他" }
                    draft=parsePayment(raw,p,OCR,System.currentTimeMillis())
                    if(draft==null){failure("图片未识别出明确的实付交易");say("图片信息不足，请手动补记")}
                }
            } catch(_:Exception){busy=false;say("无法打开图片或本地识别器")}
        }
    }
    private var signal:CancellationSignal?=null
    fun authenticate(enable:Boolean=false) {
        if(signal!=null)return
        val cancel=CancellationSignal()
        signal=cancel
        val prompt=BiometricPrompt.Builder(this).setTitle(if(enable)"验证后开启应用锁" else "解锁花哪了")
            .setNegativeButton("取消",mainExecutor){_,_->signal=null}.build()
        prompt.authenticate(cancel,mainExecutor,object:BiometricPrompt.AuthenticationCallback(){
            override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult){
                if(signal!==cancel)return
                signal=null
                opened=true
                if(enable) lock(true)
            }
            override fun onAuthenticationError(code:Int,message:CharSequence){
                if(signal===cancel){signal=null;say(message.toString())}
            }
        })
    }
    fun lock(value:Boolean){
        locked=value
        prefs.edit().putBoolean("lock",value).apply()
        lifecycleScope.launch(Dispatchers.IO){SpendingWidget.refresh(this@MainActivity)}
    }
    override fun onStop(){
        signal?.cancel()
        signal=null
        if(locked) opened=false
        super.onStop()
    }
    override fun onResume(){super.onResume();NoticeLink.reconnect(this);revision.value++}
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        if(!android.provider.Settings.canDrawOverlays(this) && !prefs.getBoolean("askedOverlay",false)){
            prefs.edit().putBoolean("askedOverlay",true).apply()
            runCatching { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName"))) }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        locked=prefs.getBoolean("lock",false)
        opened=!locked
        setContent {
            val dark=isSystemInDarkTheme()
            val scheme=if(dark) darkColorScheme(primary=Color(0xffa2dfbb),background=Color(0xff101815),
                surface=Color(0xff1a2622),surfaceVariant=Color(0xff23352e),onSurfaceVariant=Color(0xffa3b9b0),
                primaryContainer=Color(0xff275140),onPrimaryContainer=Color(0xffd4fada))
            else lightColorScheme(primary=Color(0xff14664f),background=Color(0xfff2f5ef),
                surface=Color.White,onSurface=Color(0xff172d26),surfaceVariant=Color(0xffe7eee6),
                onSurfaceVariant=Color(0xff5a6d65),primaryContainer=Color(0xffdcf3d9),onPrimaryContainer=Color(0xff154131))
            MaterialTheme(colorScheme=scheme) {
                if(opened) Dashboard(this)
                else Scaffold(snackbarHost={SnackbarHost(snackbar)}){ padding ->
                    Box(Modifier.fillMaxSize().padding(padding),contentAlignment=Alignment.Center){
                        Button(onClick={authenticate()}){Text("使用指纹或生物识别解锁")}
                    }
                }
            }
        }
    }
}
