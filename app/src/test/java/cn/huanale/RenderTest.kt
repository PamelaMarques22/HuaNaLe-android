package cn.huanale

import android.graphics.*
import android.os.Looper
import android.view.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.time.Duration

/** Render real Compose views using Android native graphics in Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="zh-rCN-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderTest {
    @Test fun openAndNavigate() {
        val controller=Robolectric.buildActivity(MainActivity::class.java).setup()
        val view=controller.get().window.decorView
        fun frame(name:String){
            repeat(10){
                Thread.sleep(15)
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            }
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val folder=File("build/screens").apply {mkdirs()}
            File(folder,"$name.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
            assertTrue(bitmap.width>0)
            bitmap.recycle()
        }
        frame("home")
        for(i in 1..4){
            val x=view.width*(i+.5f)/5
            val y=view.height-65*view.resources.displayMetrics.density
            val now=android.os.SystemClock.uptimeMillis()
            for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
                val event=MotionEvent.obtain(now,now+action*25L,action,x,y,0)
                view.dispatchTouchEvent(event)
                event.recycle()
            }
            frame("tab$i")
        }
        controller.pause().stop().destroy()
    }
}
