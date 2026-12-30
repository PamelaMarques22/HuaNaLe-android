package cn.huanale

import android.app.Application
import android.content.ContentValues
import android.os.Bundle
import de.robv.android.xposed.*
import org.json.*

/** Reads payment messages inside WeChat/Alipay, so no system notification is needed. */
internal val wxAccounts=setOf("gh_3dfda90e39d6","gh_f0a92aa7146c") // 微信支付、微信收款助手

/** Diagnostic text that records only length and amount-marker presence. */
internal fun unrecognizedPaymentLog(text:String):String {
    val amount=hasAmountMarker(text) || "交易金额：" in text
    return "花哪了 未识别: 长度=${text.length} 含金额标记=$amount"
}

internal fun safeHookFailureLog(error:Throwable)=
    "花哪了 Hook 处理失败: ${error.javaClass.name}"

internal fun wechatTag(xml:String,name:String)=
    Regex("<$name>\\s*(?:<!\\[CDATA\\[)?([\\s\\S]*?)(?:\\]\\]>)?\\s*</$name>")
        .find(xml)?.groupValues?.get(1)?.trim().orEmpty()

/** Filters WeChat WCDB `message` inserts to incoming WeChat Pay / Collection Assistant rows. */
internal fun wechatDeepPayload(table:Any?,values:ContentValues?):Triple<String,String,Long>? {
    if(table!="message" || values==null) return null
    if(values.getAsString("talker") !in wxAccounts || values.getAsInteger("isSend")==1) return null
    val xml=values.getAsString("content") ?: return null
    val text=(wechatTag(xml,"title")+"\n"+wechatTag(xml,"des")).replace(
        Regex("(?m)^(收款方|商户名称|支付方式|交易单号)[ \\t]*(?![:： \\t])"),"$1：")
    val at=values.getAsLong("createTime") ?: System.currentTimeMillis()
    return Triple(text,values.getAsString("msgSvrId") ?: at.toString(),at)
}

/** Flattens Alipay SyncMessage payloads and keeps items that look like they contain an amount. */
internal fun alipayDeepEvents(data:String):List<Pair<String,String>> {
    val items=runCatching { JSONArray(data) }.getOrNull() ?: JSONArray().put(data)
    return buildList {
        for(i in 0 until items.length()){
            val item=items.get(i).toString()
            val out=StringBuilder()
            flatten(item,out,0)
            val text=out.toString()
            if(hasAmountMarker(text) || "交易金额：" in text) add(text to digest(item))
        }
    }
}

fun installDeep(app:Application,pkg:String,send:(Bundle)->Unit){
    fun emit(text:String,key:String,at:Long){
        val b=parsePayment(text,platform(pkg)!!,MODULE,at)
        if(b==null){
            XposedBridge.log(unrecognizedPaymentLog(text))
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
                if(!p.hasThrowable()) runCatching { block(p) }.onFailure { XposedBridge.log(safeHookFailureLog(it)) }
            }
        }).size
        XposedBridge.log("花哪了 Hook $name.$method: $count")
    }
    if(pkg==WECHAT) hook("com.tencent.wcdb.database.SQLiteDatabase","insertWithOnConflict"){ p ->
        wechatDeepPayload(p.args[0],p.args.filterIsInstance<ContentValues>().firstOrNull())?.let { (text,key,at) ->
            emit(text,key,at)
        }
    }
    if(pkg==ALIPAY) hook("com.alipay.mobile.rome.longlinkservice.syncmodel.SyncMessage","getData"){ p ->
        val data=p.result as? String ?: return@hook
        alipayDeepEvents(data).forEach { (text,key) -> emit(text,key,System.currentTimeMillis()) }
    }
}

internal fun flatten(v:Any?,out:StringBuilder,depth:Int){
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
