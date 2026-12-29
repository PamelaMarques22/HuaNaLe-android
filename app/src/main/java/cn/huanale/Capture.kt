package cn.huanale

import android.app.Notification
import android.content.*
import android.net.Uri
import android.os.*
import android.service.notification.*
import org.json.JSONObject
import java.util.concurrent.Executors

const val BRIDGE="content://cn.huanale.ingest"
fun Context.failure(reason:String) {
    prefs.edit().putString("failure",reason).apply()
    revision.value++
}
@Suppress("DEPRECATION")
fun Context.version(pkg:String)=runCatching { packageManager.getPackageInfo(pkg,0).versionName }.getOrNull() ?: "未检测到"
fun Context.pulse(pkg:String,key:String){
    if(key.endsWith("OK")) prefs.edit().putString("okVersion"+pkg,version(pkg)).apply()
    prefs.edit().putLong(key+pkg,System.currentTimeMillis()).putString(key+"Ver"+pkg,version(pkg))
        .putInt(key+"Boot"+pkg,android.provider.Settings.Global.getInt(contentResolver,"boot_count",-1)).apply()
    revision.value++
}

// Inspect only a single, clearly labelled payment alert. Never read conversation history.
enum class Drop(val message:String){
    EMPTY("支付提醒的正文不可见"),
    UNSAFE("提醒含敏感信息，已跳过"),
    PENDING("交易未成功或仍在处理中"),
    UNCONFIRMED("未识别到明确的交易完成标记"),
    AMOUNT("金额被隐藏、缺失或有歧义"),
    INVALID("提醒字段不完整"),
    STORE("账本写入失败")
}
private fun skipped(reason:Drop)=Bundle().apply {putString("reason",reason.name)}
fun capture(pkg:String,n:Notification,id:Int,tag:String?,posted:Long,source:String):Bundle? {
    val platform=platform(pkg) ?: return null
    if(n.flags and Notification.FLAG_GROUP_SUMMARY!=0 || n.category==Notification.CATEGORY_CALL) return null
    val extras=n.extras ?: return null
    if(extras.containsKey(Notification.EXTRA_MESSAGES) || extras.containsKey(Notification.EXTRA_HISTORIC_MESSAGES)
        || extras.containsKey(Notification.EXTRA_CONVERSATION_TITLE) || n.actions?.any { !it.remoteInputs.isNullOrEmpty() }==true) return null
    val title=extras.getCharSequence(Notification.EXTRA_TITLE)?.take(96)?.toString()?.trim() ?: return null
    if(!allowedTitle(pkg,title)) return null
    if(n.category==Notification.CATEGORY_MESSAGE && !paymentServiceTitle(pkg,title)) return null
    val bodies=listOfNotNull(Notification.EXTRA_BIG_TEXT, Notification.EXTRA_TEXT).mapNotNull {
        extras.getCharSequence(it)?.take(2000)?.toString()?.trim()?.takeIf(String::isNotEmpty)
    }.distinct()
    val input=(listOf(title)+bodies).joinToString("\n")
    if(sensitive.containsMatchIn(input)) return skipped(Drop.UNSAFE)
    if(failed.containsMatchIn(input)) return skipped(Drop.PENDING)
    val at=n.`when`.takeIf { it>0 && kotlin.math.abs(it-posted)<86400000 } ?: posted
    val raw=title+"\n"+bodies.firstOrNull().orEmpty()
    val b=parsePayment(raw,platform,source,at)
        ?: return skipped(when {
            bodies.isEmpty() && !hasAmountMarker(title) -> Drop.EMPTY
            !hasConfirmedPayment(raw) -> Drop.UNCONFIRMED
            else -> Drop.AMOUNT
        })
    return Bundle().apply {
        putString("data",b.json().toString())
        putString("token",digest(listOf(pkg,id,tag,n.`when`.takeIf { it>0 } ?: (posted/5000),b.money,b.order,b.kind,b.merchant).joinToString("|")))
    }
}

internal val writer=Executors.newSingleThreadExecutor()
internal fun Context.receive(pkg:String,source:String,packet:Bundle,replay:Boolean=false):Boolean {
    val key=if(source==MODULE) "hook" else "notice"
    fun report(result:String){
        prefs.edit().putString("capture"+key+pkg,result).putLong("captureAt"+key+pkg,System.currentTimeMillis()).apply()
        revision.value++
    }
    fun reject(reason:Drop):Boolean {
        report(reason.message)
        failure("${platform(pkg)} · $source · ${reason.message}")
        return false
    }
    val json=packet.getString("data") ?: return reject(Drop.values().firstOrNull { it.name==packet.getString("reason") } ?: Drop.INVALID)
    val token=packet.getString("token") ?: return reject(Drop.INVALID)
    if(json.length>=4096 || !token.matches(Regex("[a-f0-9]{64}")))return reject(Drop.INVALID)
    val bill=runCatching {fromJson(JSONObject(json))}.getOrNull() ?: return reject(Drop.INVALID)
    if(bill.platform!=platform(pkg) || bill.via!=setOf(source) || bill.edited || sensitive.containsMatchIn(json))
        return reject(Drop.INVALID)
    val result=try { store.post(listOf(Entry(bill.copy(id=java.util.UUID.randomUUID().toString()),source+(if(packet.getBoolean("deep")) "D" else "")+token)),replay=replay) }
        catch(_:Exception){return reject(Drop.STORE)}
    if(result.isEmpty()) return false
    pulse(pkg,key+"OK")
    if(!replay && result.startsWith("新增 1")) askCategory(source+(if(packet.getBoolean("deep")) "D" else "")+token)
    report((if(replay)"补读 · " else "")+result)
    return true
}

// No query or file access. Binder verifies the UID, independently of the payload.
class Ingest:ContentProvider(){
    override fun onCreate()=true
    override fun call(method:String,arg:String?,extras:Bundle?):Bundle? {
        val c=context ?: return null
        val uid=Binder.getCallingUid()
        val pkg=callingPackage ?: return null
        if(platform(pkg)==null || c.packageManager.getPackagesForUid(uid)?.contains(pkg)!=true) return null
        val identity=Binder.clearCallingIdentity()
        try {
            when(method){
                "ready" -> {
                    c.prefs.edit().putInt("moduleBuild"+pkg,extras?.getInt("build",0) ?: 0).apply()
                    c.pulse(pkg,"module")
                }
                "payment" -> if(extras!=null) c.receive(pkg,MODULE,extras)
            }
        } catch(_:Exception){c.failure("模块数据校验或保存失败")}
        finally {Binder.restoreCallingIdentity(identity)}
        return null
    }
    override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?)=null
    override fun getType(u:Uri)=null
    override fun insert(u:Uri,v:ContentValues?)=null
    override fun delete(u:Uri,s:String?,a:Array<out String>?)=0
    override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?)=0
}
