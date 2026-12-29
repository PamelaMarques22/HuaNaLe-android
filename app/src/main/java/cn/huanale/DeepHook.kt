package cn.huanale

import android.app.Application
import android.content.ContentValues
import android.os.Bundle
import de.robv.android.xposed.*
import org.json.*

/** Reads payment messages inside WeChat/Alipay, so no system notification is needed. */
private val wxAccounts=setOf("gh_3dfda90e39d6","gh_f0a92aa7146c") // 微信支付、微信收款助手

fun installDeep(app:Application,pkg:String,send:(Bundle)->Unit){
    fun emit(text:String,key:String,at:Long){
        val b=parsePayment(text,platform(pkg)!!,MODULE,at)
        if(b==null){
            XposedBridge.log("花哪了 未识别: "+text.replace(Regex("\\d{6,}"),"*").take(400))
            return
        }
        send(Bundle().apply {
            putString("data",b.json().toString())
            putString("token",digest("$pkg|$key|${b.money}|${b.kind}"))
            putBoolean("deep",true)
        })
    }
    fun hook(name:String,method:String,block:(XC_MethodHook.MethodHookParam)->Unit){
        val cls=XposedHelpers.findClassIfExists(name,app.classLoader)
        val count=if(cls==null) 0 else XposedBridge.hookAllMethods(cls,method,object:XC_MethodHook(){
            override fun afterHookedMethod(p:MethodHookParam){
                if(!p.hasThrowable()) runCatching { block(p) }.onFailure { XposedBridge.log(it) }
            }
        }).size
        XposedBridge.log("花哪了 Hook $name.$method: $count")
    }
    if(pkg==WECHAT) hook("com.tencent.wcdb.database.SQLiteDatabase","insertWithOnConflict"){ p ->
        if(p.args[0]!="message") return@hook
        val v=p.args.filterIsInstance<ContentValues>().firstOrNull() ?: return@hook
        if(v.getAsString("talker") !in wxAccounts || v.getAsInteger("isSend")==1) return@hook
        val xml=v.getAsString("content") ?: return@hook
        fun tag(n:String)=Regex("<$n>\\s*(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?\\s*</$n>")
            .find(xml)?.groupValues?.get(1)?.trim().orEmpty()
        val text=(tag("title")+"\n"+tag("des")).replace(
            Regex("(?m)^(收款方|商户名称|支付方式|交易单号)[ \\t]*(?![:： \\t])"),"$1：")
        val at=v.getAsLong("createTime") ?: System.currentTimeMillis()
        emit(text,v.getAsString("msgSvrId") ?: at.toString(),at)
    }
    if(pkg==ALIPAY) hook("com.alipay.mobile.rome.longlinkservice.syncmodel.SyncMessage","getData"){ p ->
        val data=p.result as? String ?: return@hook
        val items=runCatching { JSONArray(data) }.getOrNull() ?: JSONArray().put(data)
        for(i in 0 until items.length()){
            val item=items.get(i).toString()
            val out=StringBuilder()
            flatten(item,out,0)
            val text=out.toString()
            if(hasAmountMarker(text) || "交易金额：" in text) emit(text,digest(item),System.currentTimeMillis())
        }
    }
}

private fun flatten(v:Any?,out:StringBuilder,depth:Int){
    if(depth>8) return
    when(v){
        is JSONObject -> {
            val t=v.opt("title") as? String
            val c=v.opt("content") as? String
            val pair=t!=null && c!=null && c.firstOrNull()!='{' && c.firstOrNull()!='['
            if(pair) out.appendLine(t!!.trimEnd(':','：')+"："+c)
            v.keys().forEach { k ->
                if(pair && (k=="title" || k=="content")) return@forEach
                val x=v.get(k)
                if(k=="money") out.appendLine("交易金额：$x")
                else if(k in setOf("title","content","status","templateName","subTitle") || x is JSONObject || x is JSONArray ||
                    (x is String && (x.startsWith("{") || x.startsWith("[")))) flatten(x,out,depth+1)
            }
        }
        is JSONArray -> for(i in 0 until v.length()) flatten(v.get(i),out,depth+1)
        is String -> {
            val json:Any?=runCatching {
                if(v.startsWith("{")) JSONObject(v) else if(v.startsWith("[")) JSONArray(v) else null
            }.getOrNull()
            if(json!=null) flatten(json,out,depth+1) else out.appendLine(v)
        }
    }
}
