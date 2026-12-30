package cn.huanale

import android.app.*
import android.net.Uri
import android.os.Bundle
import de.robv.android.xposed.*
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.Executors

/** Legacy Xposed API, loaded only by the framework in the two user-selected scopes. */
class PaymentModule:IXposedHookLoadPackage {
    override fun handleLoadPackage(param:XC_LoadPackage.LoadPackageParam) {
        val pkg=param.packageName
        if(platform(pkg)==null || !param.isFirstApplication) return
        runCatching {
            XposedHelpers.findAndHookMethod(Application::class.java,"attach",
                android.content.Context::class.java,object:XC_MethodHook(){
                    override fun afterHookedMethod(p:MethodHookParam){
                        if(p.hasThrowable()) return
                        runCatching { install(p.thisObject as Application,pkg) }
                    }
                })
        }
    }
    private var installed=false
    private fun install(app:Application,pkg:String){
        if(app.packageName!=pkg || installed) return
        installed=true
        val worker=Executors.newSingleThreadExecutor()
        fun send(action:String,data:Bundle?){
            for(attempt in 1..3){
                val ok=runCatching { app.contentResolver.call(Uri.parse(BRIDGE),action,null,data) }
                if(ok.isSuccess) return
                XposedBridge.log("花哪了 发送失败: "+(ok.exceptionOrNull()?.javaClass?.name ?: "unknown"))
                Thread.sleep(2000L*attempt)
            }
        }
        XposedHelpers.findAndHookMethod(NotificationManager::class.java,"notify",String::class.java,
            Int::class.javaPrimitiveType,Notification::class.java,object:XC_MethodHook(){
                override fun afterHookedMethod(p:MethodHookParam){
                    if(p.hasThrowable()) return
                    runCatching {
                        val notification=p.args[2] as Notification
                        val id=p.args[1] as Int
                        val tag=p.args[0] as? String
                        val now=System.currentTimeMillis()
                        worker.execute {
                            runCatching {
                                capture(pkg,notification,id,tag,now,MODULE)?.let { send("payment",it) }
                            }
                        }
                    }
                }
            })
        installDeep(app,pkg){ data -> worker.execute { send("payment",data) } }
        worker.execute { runCatching { send("ready",Bundle().apply {putInt("build",BuildConfig.VERSION_CODE)}) } }
    }
}
