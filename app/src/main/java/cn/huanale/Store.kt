package cn.huanale

import android.content.*
import android.database.sqlite.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*
import java.time.LocalDate

val revision=MutableStateFlow(0L)
val Context.prefs get() = getSharedPreferences("settings",Context.MODE_PRIVATE)
val Context.store get()=Store.instance(applicationContext)
data class Summary(val rows:List<Bill>,val budget:Long,val duplicates:Int,val last:Long,val report:String,val captured:Int)
class Store private constructor(val context:Context):SQLiteOpenHelper(context,"hua.db",null,1){
    companion object {
        private var db:Store?=null
        @Synchronized fun instance(c:Context)=db ?: Store(c.applicationContext).also { db=it }
    }
    override fun onCreate(d:SQLiteDatabase) {
        d.execSQL("CREATE TABLE bills(id TEXT PRIMARY KEY, p TEXT, ord TEXT, t INTEGER, data TEXT, added INTEGER, live INTEGER)")
        d.execSQL("CREATE INDEX by_order ON bills(p,ord)")
        d.execSQL("CREATE INDEX by_time ON bills(p,t)")
        d.execSQL("CREATE TABLE seen(token TEXT PRIMARY KEY,bill TEXT)")
        d.execSQL("CREATE TABLE vars(k TEXT PRIMARY KEY,v TEXT)")
    }
    override fun onUpgrade(d:SQLiteDatabase,old:Int,new:Int)=Unit
    private fun rows(sql:String,vararg args:String):List<Bill> = readableDatabase.rawQuery(sql,args).use {
        buildList { while(it.moveToNext()) add(fromJson(JSONObject(it.getString(0)))) }
    }
    private fun scalar(sql:String,vararg args:String)=readableDatabase.rawQuery(sql,args).use {
        if(it.moveToFirst()) it.getString(0) else null
    }
    private fun get(key:String)=scalar("SELECT v FROM vars WHERE k=?",key).orEmpty()
    private fun put(key:String,value:Any)=writableDatabase.execSQL("INSERT OR REPLACE INTO vars VALUES(?,?)",arrayOf(key,value.toString()))
    @Synchronized fun summary()=Summary(rows("SELECT data FROM bills ORDER BY t DESC"),
        get("budget").toLongOrNull()?:0,get("dup").toIntOrNull()?:0,get("last").toLongOrNull()?:0,
        get("report"),scalar("SELECT count(*) FROM bills WHERE added>=? AND live=1",LocalDate.now().atStartOfDay().ms().toString())!!.toInt())
    @Synchronized private fun <T> change(action:()->T):T {
        val d=writableDatabase
        d.beginTransaction()
        val result=try {action().also { d.setTransactionSuccessful() }} finally {d.endTransaction()}
        revision.value++
        runCatching { SpendingWidget.refresh(context) }
        return result
    }
    private fun save(b:Bill,added:Long=System.currentTimeMillis()) {
        b.validate()
        writableDatabase.execSQL("INSERT OR REPLACE INTO bills VALUES(?,?,?,?,?,COALESCE((SELECT added FROM bills WHERE id=?),?),?)",
            arrayOf(b.id,b.platform,b.order,b.time,b.json().toString(),b.id,added,if(b.live) 1 else 0))
    }
    fun budget(value:Long)=change { put("budget",value) }
    fun delete(b:Bill)=change {
        writableDatabase.delete("bills","id=?",arrayOf(b.id))
        writableDatabase.delete("seen","bill=?",arrayOf(b.id))
    }
    fun review(id:String,checked:Boolean)=change {
        val row=rows("SELECT data FROM bills WHERE id=?",id).single()
        save(row.copy(reviewed=checked))
    }
    fun combine(id:String,second:String)=change {
        val base=rows("SELECT data FROM bills WHERE id=?",id).single()
        val other=rows("SELECT data FROM bills WHERE id=?",second).single()
        require(id!=second && base.platform==other.platform && base.kind==other.kind && base.money==other.money)
        require(base.order.isBlank() || other.order.isBlank() || base.order==other.order)
        save(base.copy(via=base.via+other.via,order=base.order.ifBlank {other.order},
            merchant=if(base.known)base.merchant else other.merchant,original=base.original.ifBlank {other.original},
            product=base.product.ifBlank {other.product},method=base.method.ifBlank {other.method},
            edited=true,reviewed=true,note=""))
        writableDatabase.execSQL("UPDATE seen SET bill=? WHERE bill=?",arrayOf(id,second))
        writableDatabase.delete("bills","id=?",arrayOf(second))
    }
    fun find(token:String)=rows("SELECT data FROM bills WHERE id=(SELECT bill FROM seen WHERE token=?)",token).singleOrNull()
    fun edit(b:Bill,learn:Boolean)=change {
        val latest=rows("SELECT data FROM bills WHERE id=?",b.id).singleOrNull()
        save(b.copy(edited=true,via=b.via+latest?.via.orEmpty(),note=""))
        if(learn && b.known) put("rule"+b.merchant.key(),b.category)
        put("last",System.currentTimeMillis())
    }
    @Synchronized fun post(entries:List<Entry>,file:Statement?=null,replay:Boolean=false):String {
        if(replay && entries.size==1 && scalar("SELECT bill FROM seen WHERE token=?", entries.single().token)!=null) return ""
        return change {
        var fresh=0
        var merged=0
        var repeats=0
        val rules=mutableMapOf<String,String>()
        for((b,token) in entries){
            if(scalar("SELECT bill FROM seen WHERE token=?",token)!=null){repeats++;continue}
            val lo=(b.time-90000).toString()
            val hi=(b.time+90000).toString()
            val candidates=rows("SELECT data FROM bills WHERE p=? AND t BETWEEN ? AND ?",b.platform,lo,hi).toMutableList()
            if(b.order.isNotBlank()) candidates+=rows("SELECT data FROM bills WHERE p=? AND ord=?",b.platform,b.order)
            val other=when {
                token.startsWith(MODULE)->NOTICE+token.removePrefix(MODULE)
                token.startsWith(NOTICE)->MODULE+token.removePrefix(NOTICE)
                else->null
            }
            val deep=MODULE+"D*"
            val isDeep=token.startsWith(MODULE+"D")
            fun has(id:String,d:Boolean)=scalar("SELECT token FROM seen WHERE bill=? AND token ${if(d) "" else "NOT "}GLOB ?",id,deep)!=null
            // One in-app record pairs with one notification record of the same payment.
            val pairedId=other?.let {scalar("SELECT bill FROM seen WHERE token=?",it)} ?: if(!b.live) null else
                candidates.filter { it.live && it.platform==b.platform && it.kind==b.kind && it.money==b.money &&
                    kotlin.math.abs(it.time-b.time)<=90000 && !has(it.id,isDeep) && has(it.id,!isDeep) }
                    .minByOrNull { kotlin.math.abs(it.time-b.time) }?.id
            if(pairedId!=null)candidates+=rows("SELECT data FROM bills WHERE id=?",pairedId)
            val decision=reconcile(b,candidates.distinctBy { it.id },pairedId,other!=null)
            val chosen=decision.bill
            val learned=rules.getOrPut(chosen.merchant.key()){get("rule"+chosen.merchant.key())}
            save(if(chosen.edited || learned.isBlank()) chosen else chosen.copy(category=learned))
            writableDatabase.execSQL("INSERT INTO seen VALUES(?,?)",arrayOf(token,chosen.id))
            if(decision.merged) merged++ else fresh++
        }
        if(fresh+merged>0) put("last",System.currentTimeMillis())
        put("dup",(get("dup").toIntOrNull()?:0)+merged+repeats)
        val report="新增 $fresh · 合并 $merged · 已有 $repeats" +
            if(file!=null) " · 跳过 ${file.skipped} · 未识别 ${file.rejected}" else ""
        if(file!=null) put("report",file.platform+"  "+report)
        report
        }
    }
    @Synchronized fun dump():ByteArray {
        val result=JSONObject()
        listOf("bills" to "data,added","seen" to "token,bill","vars" to "k,v").forEach { (table,cols) ->
            val array=JSONArray()
            readableDatabase.rawQuery("SELECT $cols FROM $table",null).use { cursor ->
                while(cursor.moveToNext()) array.put(JSONArray().put(cursor.getString(0)).put(cursor.getString(1)))
            }
            result.put(table,array)
        }
        return result.toString().toByteArray()
    }
    fun restore(bytes:ByteArray)=change {
        val root=JSONObject(String(bytes,Charsets.UTF_8))
        for(table in listOf("bills","seen","vars")){
            val data=root.getJSONArray(table)
            writableDatabase.delete(table,null,null)
            for(i in 0 until data.length()){
                val pair=data.getJSONArray(i)
                val a=pair.getString(0)
                val b=pair.getString(1)
                when(table){
                    "bills"->save(fromJson(JSONObject(a)),b.toLong())
                    "vars"->put(a,b)
                    else->writableDatabase.execSQL("INSERT INTO seen VALUES(?,?)",arrayOf(a,b))
                }
            }
        }
    }
}
