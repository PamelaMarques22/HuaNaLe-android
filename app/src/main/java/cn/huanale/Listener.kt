package cn.huanale

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.ref.WeakReference

data class LinkState(
    val connected:Boolean=false,
    val pending:Boolean=false,
    val checked:Boolean=false,
    val detail:String=""
)

private const val WINDOW=30*60*1000L
private val Context.listenerName get()=ComponentName(this,Listener::class.java)
fun Context.hasListenerAccess():Boolean=runCatching {
    getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(listenerName)
}.getOrDefault(false)

// Android owns the binding. Do not run a foreground service or poll in the background.
object NoticeLink {
    val state=MutableStateFlow(LinkState())
    private val main=Handler(Looper.getMainLooper())
    private var reference=WeakReference<Listener>(null)
    private var generation=0
    private var lastAttempt:Long?=null
    private fun update(value:LinkState){
        state.value=value
    }
    fun attached(service:Listener){
        generation++
        reference=WeakReference(service)
        service.prefs.edit().putLong("listenerAttached",System.currentTimeMillis()).apply()
        update(LinkState(connected=true,detail="已收到系统连接回调，正在核验通知通道"))
        inspect(service)
    }
    fun detached(service:Listener){
        if(reference.get()!==service)return
        generation++
        reference.clear()
        lastAttempt=null
        update(LinkState(detail="系统已断开监听"))
        reconnect(service.applicationContext)
    }
    fun reconnect(context:Context,force:Boolean=false) {
        val c=context.applicationContext
        val access=c.hasListenerAccess()
        if(!access) {
            generation++
            reference.clear()
            lastAttempt=null
            update(LinkState(detail="尚未获得系统通知使用权"))
            return
        }
        val live=reference.get()
        if(live!=null && state.value.connected){
            if(force)inspect(live)
            return
        }
        if(!force && (state.value.pending || lastAttempt?.let { SystemClock.elapsedRealtime()-it<30000 }==true))return
        lastAttempt=SystemClock.elapsedRealtime()
        val request=++generation
        update(LinkState(pending=true,detail="正在请求系统连接，最多等待 12 秒"))
        fun attempt(){
            if(request!=generation || !c.hasListenerAccess())return
            runCatching {
                if(c.packageManager.getComponentEnabledSetting(c.listenerName)==PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
                    c.packageManager.setComponentEnabledSetting(c.listenerName,PackageManager.COMPONENT_ENABLED_STATE_ENABLED,PackageManager.DONT_KILL_APP)
                NotificationListenerService.requestRebind(c.listenerName)
            }.onFailure {update(LinkState(pending=true,detail="系统未接受本次重连，正在重试"))}
        }
        attempt()
        main.postDelayed({attempt()},3000)
        main.postDelayed({attempt()},8000)
        main.postDelayed({
            if(request==generation)update(LinkState(checked=true,detail="没有收到系统连接回调。请点下方「修复连接」。"))
        },12000)
    }

    // A user-requested reset only changes our own service, never the system permission.
    fun repair(context:Context){
        val c=context.applicationContext
        if(!c.hasListenerAccess() || state.value.connected){reconnect(c,true);return}
        val pm=c.packageManager
        val component=c.listenerName
        generation++
        update(LinkState(pending=true,detail="正在重启本应用的监听组件"))
        try {
            pm.setComponentEnabledSetting(component,PackageManager.COMPONENT_ENABLED_STATE_DISABLED,PackageManager.DONT_KILL_APP)
        } catch(_:Exception) {
            update(LinkState(checked=true,detail="系统限制重启组件，请在系统设置中关闭再开启通知使用权"))
            return
        } finally {
            runCatching {pm.setComponentEnabledSetting(component,PackageManager.COMPONENT_ENABLED_STATE_ENABLED,PackageManager.DONT_KILL_APP)}
        }
        reconnect(c,true)
    }
    private fun inspect(service:Listener) {
        val request=++generation
        update(LinkState(connected=true,pending=true,detail="正在检查最近 30 分钟仍在通知栏的支付提醒"))
        writer.execute {
            val result=runCatching {
                val current=checkNotNull(service.activeNotifications)
                service.replay(current,System.currentTimeMillis())
            }
            main.post {
                if(request==generation && service===reference.get()){
                    result.onSuccess { update(LinkState(connected=true,checked=true,detail=it)) }
                        .onFailure {
                            reference.clear()
                            update(LinkState(checked=true,detail="系统通知通道查询失败，请修复连接"))
                        }
                }
            }
        }
    }
}

internal fun Context.replay(active:Array<StatusBarNotification>,now:Long):String {
    var matched=0
    var parsed=0
    var saved=0
    var ignored=0
    for(sbn in active){
        if(platform(sbn.packageName)==null || now-sbn.postTime !in 0L..WINDOW)continue
        runCatching {
            val packet=capture(sbn.packageName,sbn.notification,sbn.id,sbn.tag,sbn.postTime,NOTICE) ?: return@runCatching
            matched++
            if(packet.containsKey("data"))parsed++
            if(receive(sbn.packageName,NOTICE,packet,replay=true))saved++
        }.onFailure { ignored++ }
    }
    return when {
        ignored>0 -> "通道正常，$ignored 条提醒无法读取，已处理 $saved 条"
        matched==0 -> "通道正常。最近 30 分钟仍在通知栏的提醒中，没有符合条件的支付通知。"
        else -> "通道正常。近期支付提醒 $matched 条，识别 $parsed 条，新处理 $saved 条（含来源合并）。"
    }
}
class Listener:NotificationListenerService(){
    override fun onListenerConnected(){
        super.onListenerConnected()
        NoticeLink.attached(this)
    }
    override fun onListenerDisconnected(){
        NoticeLink.detached(this)
        super.onListenerDisconnected()
    }
    override fun onDestroy(){
        NoticeLink.detached(this)
        super.onDestroy()
    }
    override fun onNotificationPosted(sbn:StatusBarNotification){
        val pkg=sbn.packageName
        if(platform(pkg)==null)return
        writer.execute {
            runCatching {
                capture(pkg,sbn.notification,sbn.id,sbn.tag,sbn.postTime,NOTICE)?.let {receive(pkg,NOTICE,it)}
            }.onFailure {failure("通知格式异常或保存失败")}
        }
    }
}
class ReconnectReceiver:BroadcastReceiver(){
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action==Intent.ACTION_BOOT_COMPLETED || intent.action==Intent.ACTION_MY_PACKAGE_REPLACED)
            NoticeLink.reconnect(context)
    }
}
