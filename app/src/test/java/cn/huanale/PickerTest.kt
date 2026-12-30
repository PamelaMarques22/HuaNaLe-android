package cn.huanale

import android.content.Context
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class PickerTest {
    private val context:Context get()=RuntimeEnvironment.getApplication()
    private val windows:WindowManager get()=context.getSystemService(WindowManager::class.java)
    private val clock get()=Shadows.shadowOf(Looper.getMainLooper())
    private val tokens=mutableListOf<String>()

    @Before fun setUp(){
        resetPicker()
        ShadowSettings.setCanDrawOverlays(false)
    }

    @After fun tearDown(){
        overlayRoot()?.let { root ->
            collect(root).filterIsInstance<Button>().firstOrNull()?.performClick()
        }
        idle()
        clock.idleFor(Duration.ofSeconds(16))
        resetPicker()
        overlayRoot()?.let { runCatching { windows.removeView(it) } }
        tokens.forEach { token -> context.store.find(token)?.let { context.store.delete(it) } }
        tokens.clear()
        ShadowSettings.setCanDrawOverlays(false)
    }

    private fun save(token:String,kind:String=OUT,merchant:String="浮窗茶铺",money:Long=1560):Bill {
        tokens+=token
        val bill=Bill(money,System.currentTimeMillis(),WX,merchant,kind=kind,via=setOf(MODULE))
        context.store.post(listOf(Entry(bill,token)))
        return context.store.find(token)!!
    }

    private fun idle(){ clock.idle() }

    private fun overlayRoot():ViewGroup? {
        val root=(Shadows.shadowOf(windows) as ShadowWindowManagerImpl).views.firstOrNull() ?: return null
        return root as? ViewGroup
    }

    private fun collect(view:View,out:MutableList<View> = mutableListOf()):List<View> {
        out+=view
        if(view is ViewGroup) for(i in 0 until view.childCount) collect(view.getChildAt(i),out)
        return out
    }

    @Test fun missingOverlayPermissionClearsQueueAndSkipsWindow(){
        save("picker-denied")
        assertFalse(Settings.canDrawOverlays(context))
        context.askCategory("picker-denied")
        idle()
        assertEquals(0,pickerQueueSize())
        assertFalse(pickerShowing())
        assertNull(overlayRoot())
        assertEquals("其他",context.store.find("picker-denied")!!.category)
    }

    @Test fun grantedPermissionShowsExpenseAmountAndMerchant(){
        ShadowSettings.setCanDrawOverlays(true)
        save("picker-show",merchant="浮窗茶铺",money=1560)
        context.askCategory("picker-show")
        idle()
        assertTrue(pickerShowing())
        val root=overlayRoot()
        assertNotNull(root)
        val texts=collect(root!!).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue(texts.any { it.contains("¥15.60") && it.contains("浮窗茶铺") })
        assertTrue(texts.any { it.contains("餐饮") || it=="✓ 其他" || it.contains("其他") })
    }

    @Test fun skipsMissingAndNonExpenseBillsThenShowsNextExpense(){
        ShadowSettings.setCanDrawOverlays(true)
        save("picker-refund",kind=REFUND,merchant="退款铺")
        save("picker-income",kind=IN,merchant="收入铺")
        save("picker-out",merchant="正餐铺",money=2200)
        context.askCategory("missing-token")
        context.askCategory("picker-refund")
        context.askCategory("picker-income")
        context.askCategory("picker-out")
        idle()
        assertTrue(pickerShowing())
        val texts=collect(overlayRoot()!!).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue(texts.any { it.contains("正餐铺") && it.contains("¥22.00") })
        assertFalse(texts.any { it.contains("退款铺") || it.contains("收入铺") })
    }

    @Test fun choosingCategoryUpdatesBillAndClosesOverlay(){
        ShadowSettings.setCanDrawOverlays(true)
        save("picker-edit",merchant="分类书店",money=1800)
        context.askCategory("picker-edit")
        idle()
        val button=collect(overlayRoot()!!).filterIsInstance<Button>().first { it.text.toString().contains("学习") }
        button.performClick()
        idle()
        assertFalse(pickerShowing())
        assertNull(overlayRoot())
        assertEquals("学习",context.store.find("picker-edit")!!.category)
    }

    @Test fun overlayTimesOutAfterFifteenSeconds(){
        ShadowSettings.setCanDrawOverlays(true)
        save("picker-timeout")
        context.askCategory("picker-timeout")
        idle()
        assertTrue(pickerShowing())
        clock.idleFor(Duration.ofSeconds(14))
        assertTrue(pickerShowing())
        clock.idleFor(Duration.ofSeconds(2))
        assertFalse(pickerShowing())
        assertNull(overlayRoot())
    }

    @Test fun secondExpenseWaitsUntilFirstPickerCloses(){
        ShadowSettings.setCanDrawOverlays(true)
        save("picker-first",merchant="第一家",money=1000)
        save("picker-second",merchant="第二家",money=2000)
        context.askCategory("picker-first")
        context.askCategory("picker-second")
        idle()
        assertTrue(pickerShowing())
        assertEquals(1,pickerQueueSize())
        var texts=collect(overlayRoot()!!).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue(texts.any { it.contains("第一家") })
        collect(overlayRoot()!!).filterIsInstance<Button>().first { it.text.toString().contains("其他") }.performClick()
        idle()
        assertTrue(pickerShowing())
        texts=collect(overlayRoot()!!).filterIsInstance<TextView>().map { it.text.toString() }
        assertTrue(texts.any { it.contains("第二家") && it.contains("¥20.00") })
        assertEquals(0,pickerQueueSize())
    }
}
