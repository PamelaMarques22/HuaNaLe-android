package cn.huanale

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.*
import android.widget.*

private val ui=Handler(Looper.getMainLooper())
private val queue=ArrayDeque<String>()
private var showing=false

internal fun resetPicker(){
    ui.removeCallbacksAndMessages(null)
    queue.clear()
    showing=false
}

internal fun pickerQueueSize()=queue.size
internal fun pickerShowing()=showing

/** Floating category picker shown once for each newly recorded expense. */
fun Context.askCategory(token:String){
    val app=applicationContext
    ui.post { queue.addLast(token); app.showNext() }
}

private fun Context.showNext(){
    if(showing) return
    if(!Settings.canDrawOverlays(this)){ queue.clear(); return }
    val token=queue.removeFirstOrNull() ?: return
    val bill=store.find(token)?.takeIf { it.kind==OUT } ?: return showNext()
    val themed=ContextThemeWrapper(this,android.R.style.Theme_Material_Light)
    val windows=getSystemService(WindowManager::class.java)
    val box=LinearLayout(themed).apply {
        orientation=LinearLayout.VERTICAL
        setBackgroundColor(Color.WHITE)
        setPadding(32,24,32,48)
    }
    var done=false
    fun close(){
        if(done) return
        done=true
        runCatching { windows.removeView(box) }
        showing=false
        showNext()
    }
    box.addView(TextView(themed).apply {
        text="¥${bill.money.display()}  ${bill.merchant}"
        textSize=18f
        setTextColor(Color.BLACK)
    })
    categories.chunked(3).forEach { row ->
        val line=LinearLayout(themed)
        row.forEach { name ->
            val button=Button(themed).apply {
                text=if(name==bill.category) "✓ $name" else name
                setOnClickListener {
                    runCatching { store.find(token)?.let { store.edit(it.copy(category=name),true) } }
                    close()
                }
            }
            line.addView(button,LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f))
        }
        box.addView(line)
    }
    val params=WindowManager.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT).apply { gravity=Gravity.BOTTOM }
    showing=runCatching { windows.addView(box,params) }.isSuccess
    if(showing) ui.postDelayed({ close() },15000)
}
