package cn.huanale

import android.app.Notification
import android.content.Context
import android.os.Looper
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class DeviceModelTest {
    private val context:Context get()=RuntimeEnvironment.getApplication()
    @Test fun createActivity(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(controller.get().opened)
        controller.pause().stop().destroy()
    }
    @Test fun notificationFilters(){
        val n=Notification.Builder(context,"pay").setContentTitle("微信支付").setContentText("支付成功，实付 ¥12.34").build()
        val packet=capture(WECHAT,n,1,null,System.currentTimeMillis(),NOTICE)
        assertNotNull(packet?.getString("data"))
        n.category=Notification.CATEGORY_MESSAGE
        assertNotNull(capture(WECHAT,n,1,null,System.currentTimeMillis(),NOTICE)?.getString("data"))
        n.extras.putCharSequence(Notification.EXTRA_TITLE,"普通联系人")
        assertNull(capture(WECHAT,n,1,null,System.currentTimeMillis(),NOTICE))
    }
    @Test fun persistence(){
        val db=context.store
        val b=Bill(1234,System.currentTimeMillis(),WX,"茶铺",via=setOf(MODULE))
        db.post(listOf(Entry(b,"m"),Entry(b.copy(via=setOf(NOTICE)),"n")))
        db.post(listOf(Entry(b.copy(via=setOf(FILE),order="12345"),"f")))
        assertEquals(3,db.summary().rows.single().via.size)
        db.budget(100000)
        val data=db.dump()
        db.delete(db.summary().rows.single())
        assertTrue(db.summary().rows.isEmpty())
        db.restore(data)
        assertEquals(100000L,db.summary().budget)
        assertEquals("12345",db.summary().rows.single().order)
        assertTrue(runCatching {db.restore("""{"bills":[]}""".toByteArray())}.isFailure)
        assertEquals(1,db.summary().rows.size)
        db.delete(db.summary().rows.single())
    }
    @Test fun concurrentEqualPayments(){
        val db=context.store
        val base=Bill(3210,System.currentTimeMillis(),ALI,"早餐铺",via=setOf(MODULE))
        val second=base.copy(id="other",time=base.time+2500)
        db.post(listOf(Entry(base,MODULE+"first"),Entry(second,MODULE+"second"),
            Entry(second.copy(id="n2",via=setOf(NOTICE)),NOTICE+"second"),
            Entry(base.copy(id="n1",via=setOf(NOTICE)),NOTICE+"first")))
        val rows=db.summary().rows.filter {it.merchant=="早餐铺"}
        assertEquals(2,rows.size)
        assertTrue(rows.all {it.via.size==2})
        db.review(second.id,true)
        assertTrue(db.summary().rows.first {it.id==second.id}.reviewed)
        db.combine(base.id,second.id)
        assertEquals(1,db.summary().rows.count {it.merchant=="早餐铺"})
        db.delete(base)
    }
    @Test fun rulesAndMultipleImports(){
        val db=context.store
        val manual=Bill(9200,System.currentTimeMillis(),ALI,"晨间书店",via=setOf(MANUAL),category="阅读")
        db.edit(manual,true)
        val later=manual.copy(id="read",time=manual.time+200000,via=setOf(FILE),category="学习")
        val entry=Entry(later,"read-token")
        db.post(listOf(entry))
        db.post(listOf(entry))
        assertEquals("阅读",db.summary().rows.single {it.id=="read"}.category)
        db.delete(manual)
        db.delete(later)
    }
}
