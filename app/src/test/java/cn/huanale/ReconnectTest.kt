package cn.huanale

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import android.os.Process
import android.service.notification.StatusBarNotification
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNotificationListenerService
import java.time.Duration
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class ReconnectTest {
    private val app get()=RuntimeEnvironment.getApplication()
    private val clock get()=Shadows.shadowOf(Looper.getMainLooper())
    private val requests get()=ShadowNotificationListenerService.getRebindRequestCount()
    private fun access(grant:Boolean){
        Shadows.shadowOf(app.getSystemService(NotificationManager::class.java))
            .setNotificationListenerAccessGranted(ComponentName(app,Listener::class.java),grant)
    }
    private fun reset(){
        access(false)
        NoticeLink.reconnect(app)
        assertFalse(NoticeLink.state.value.connected)
    }
    private fun alert(pkg:String,title:String,text:String,id:Int,at:Long):StatusBarNotification{
        val n=Notification.Builder(app,"payment").setContentTitle(title)
            .setCategory(Notification.CATEGORY_MESSAGE).setWhen(at).setContentText(text).build()
        return StatusBarNotification(pkg,pkg,id,null,111,0,0,n,Process.myUserHandle(),at)
    }
    @Test fun permissionWithoutCallbackRetriesThenStops(){
        reset()
        val start=requests
        assertFalse(NoticeLink.state.value.pending)
        access(true)
        NoticeLink.reconnect(app)
        assertFalse(NoticeLink.state.value.connected)
        assertTrue(NoticeLink.state.value.pending)
        assertEquals(start+1,requests)
        NoticeLink.reconnect(app)
        clock.idleFor(Duration.ofSeconds(13))
        assertEquals(start+3,requests)
        assertFalse(NoticeLink.state.value.connected)
        assertFalse(NoticeLink.state.value.pending)
        assertTrue(NoticeLink.state.value.detail.contains("修复连接"))
        clock.idleFor(Duration.ofMinutes(3))
        assertEquals(start+3,requests)
        NoticeLink.repair(app)
        assertEquals(start+4,requests)
        reset()
    }
    @Test fun bootAndUpdateRebindOnlyWithPermission(){
        reset()
        val receiver=ReconnectReceiver()
        val start=requests
        receiver.onReceive(app,Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(start,requests)
        access(true)
        receiver.onReceive(app,Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(start+1,requests)
        reset()
        access(true)
        receiver.onReceive(app,Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(start+2,requests)
        reset()
    }
    @Test fun actualCallbacksUpdateStateAndCancelOldRetries(){
        reset()
        access(true)
        NoticeLink.reconnect(app)
        val start=requests
        val controller=Robolectric.buildService(Listener::class.java).create()
        val service=controller.get()
        service.onListenerConnected()
        writer.submit {}.get(5,TimeUnit.SECONDS)
        clock.idleFor(Duration.ofSeconds(15))
        assertTrue(NoticeLink.state.value.detail,NoticeLink.state.value.connected)
        assertTrue(NoticeLink.state.value.checked)
        assertEquals(start,requests)
        service.onListenerDisconnected()
        assertFalse(NoticeLink.state.value.connected)
        assertEquals(start+1,requests)
        reset()
        controller.destroy()
    }
    @Test fun replayOnlyRecentPaymentAlertsAndAvoidDoubleCounting(){
        val now=System.currentTimeMillis()
        val active=arrayOf(
            alert(WECHAT,"微信支付","微信支付凭证\n付款金额：￥14.50\n收款方：小店",900,now),
            alert(ALIPAY,"支付成功 8.25元","商户名称：测试商家",901,now),
            alert(WECHAT,"微信支付","支付成功 ¥20",902,now-31*60000),
            alert(WECHAT,"联系人","支付成功 ¥31",903,now),
            alert(ALIPAY,"支付宝","支付成功 ¥32",904,now),
            alert("other.pkg","微信支付","支付成功 ¥33",905,now))
        val db=app.store
        val before=db.summary()
        assertTrue(app.replay(active,now).contains("新处理 2 条"))
        assertTrue(app.replay(active,now).contains("新处理 0 条"))
        val after=db.summary()
        assertEquals(before.duplicates,after.duplicates)
        val created=after.rows.filter { it.id !in before.rows.map(Bill::id) }
        assertEquals(listOf(825L,1450L),created.map(Bill::money).sorted())
        created.forEach { db.delete(it) }
    }
    @Test fun chatCredentialsAndUnconfirmedAmountsAreNotBooked(){
        val now=System.currentTimeMillis()
        val raw="支付成功 10元 验证码123456"
        val otp=alert(WECHAT,"微信支付",raw,930,now)
        val packet=capture(WECHAT,otp.notification,930,null,now,NOTICE)!!
        assertEquals(setOf("reason"),packet.keySet())
        assertEquals("UNSAFE",packet.getString("reason"))
        val chat=alert(WECHAT,"微信支付","支付成功 ¥99",931,now)
        chat.notification.extras.putCharSequence(Notification.EXTRA_CONVERSATION_TITLE,"对话")
        assertNull(capture(WECHAT,chat.notification,931,null,now,MODULE))
        val db=app.store
        val initial=db.summary().rows
        app.replay(arrayOf(otp,chat,alert(ALIPAY,"支付成功","付款失败 20元",932,now),
            alert(WECHAT,"微信支付","微信支付凭证，点击查看",933,now)),now)
        assertEquals(initial,db.summary().rows)
        assertFalse(app.prefs.all.values.any { it.toString().contains("123456") })
    }
    @Test fun livePostAndModuleAndReplayBecomeOneBill(){
        val now=System.currentTimeMillis()
        val n=alert(WECHAT,"微信支付","支付成功 ￥65.50，商户：测试商户",954,now)
        val controller=Robolectric.buildService(Listener::class.java).create()
        val initial=app.store.summary()
        controller.get().onNotificationPosted(n)
        writer.submit {}.get(5,TimeUnit.SECONDS)
        assertEquals(initial.rows.size+1,app.store.summary().rows.size)
        assertTrue(app.receive(WECHAT,MODULE,capture(WECHAT,n.notification,954,null,now,MODULE)!!))
        app.replay(arrayOf(n),now)
        val b=app.store.summary().rows.filterNot {it in initial.rows}.single()
        assertEquals(6550L,b.money)
        assertEquals(setOf(MODULE,NOTICE),b.via)
        app.store.delete(b)
        controller.destroy()
    }
}
