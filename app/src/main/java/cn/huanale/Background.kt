package cn.huanale

import android.app.*
import android.app.job.*
import android.appwidget.*
import android.content.*
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.RemoteViews
import java.time.LocalDate
import java.util.concurrent.Executors

fun Context.importFile(uri:Uri):String {
    val parsed=statement(requireNotNull(contentResolver.openInputStream(uri)).use { it.bounded(MAX_FILE) })
    return store.post(parsed.entries,parsed)
}
fun Context.schedule(){
    val jobs=getSystemService(JobScheduler::class.java)
    if(!prefs.contains("dir")) jobs.cancel(37)
    else require(jobs.schedule(JobInfo.Builder(37,ComponentName(this,ImportJob::class.java))
        .setPersisted(true).setRequiresBatteryNotLow(true).setPeriodic(6*3600000L).build())==JobScheduler.RESULT_SUCCESS)
}
private val queue=Executors.newSingleThreadExecutor()
class ImportJob:JobService(){
    @Volatile private var stopped=false
    override fun onStartJob(params:JobParameters):Boolean{
        stopped=false
        queue.execute {
            val ok=runCatching {
                val tree=Uri.parse(requireNotNull(prefs.getString("dir",null)))
                val children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
                val cols=arrayOf("document_id","_display_name","last_modified","_size")
                requireNotNull(contentResolver.query(children,cols,null,null,null)).use { cursor ->
                    while(!stopped && cursor.moveToNext()){
                        val name=cursor.getString(1).orEmpty().lowercase()
                        if(!name.endsWith(".csv") && !name.endsWith(".xlsx")) continue
                        val uri=DocumentsContract.buildDocumentUriUsingTree(tree,cursor.getString(0))
                        val key="scan"+digest(uri.toString())
                        val mark="${cursor.getLong(2)}-${cursor.getLong(3)}"
                        if(mark!="0-0" && prefs.getString(key,null)==mark) continue
                        runCatching {
                            importFile(uri)
                            prefs.edit().putString(key,mark).apply()
                        }.onFailure {failure("自动导入失败，请检查文件格式、大小或目录授权")}
                    }
                }
                prefs.edit().putLong("scanned",System.currentTimeMillis()).apply()
            }.onFailure {failure("目录不可用，请重新授权")}.isSuccess
            if(!stopped) jobFinished(params,!ok)
        }
        return true
    }
    override fun onStopJob(p:JobParameters):Boolean {stopped=true;return true}
}

class SpendingWidget:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        val pending=goAsync()
        queue.execute {try {refresh(context)} finally {pending.finish()} }
    }
    companion object {
        fun refresh(c:Context){
            val manager=AppWidgetManager.getInstance(c)
            val ids=manager.getAppWidgetIds(ComponentName(c,SpendingWidget::class.java))
            if(ids.isEmpty()) return
            val views=RemoteViews(c.packageName,R.layout.widget)
            val text=if(c.prefs.getBoolean("lock",false)) "已隐藏" else {
                val today=LocalDate.now()
                val db=c.store.readableDatabase
                val spent=db.rawQuery("SELECT data FROM bills WHERE t>=? AND t<?",arrayOf(today.atStartOfDay().ms().toString(),
                    today.plusDays(1).atStartOfDay().ms().toString())).use {
                    var v=0L
                    while(it.moveToNext()) v+=fromJson(org.json.JSONObject(it.getString(0))).net
                    v
                }
                "¥ "+spent.display()
            }
            views.setTextViewText(R.id.total,text)
            views.setOnClickPendingIntent(R.id.total,PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE))
            manager.updateAppWidget(ids,views)
        }
    }
}
