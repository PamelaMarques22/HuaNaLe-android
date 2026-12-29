package cn.huanale

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import java.time.*
import java.time.temporal.TemporalAdjusters

val colors @Composable get()=MaterialTheme.colorScheme
val muted @Composable get()=colors.onSurfaceVariant
val lime=Color(0xffcef29a)
val forest=Color(0xff123d35)
val peach=Color(0xffffd198)
private val pages=listOf("首页","账单","统计","核查","我的")
private val icons=listOf(Icons.Default.Home,Icons.AutoMirrored.Filled.List,Icons.Default.DateRange,Icons.Default.CheckCircle,Icons.Default.Person)
private val corners=RoundedCornerShape(24.dp)
@Composable fun Panel(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit){
    Surface(modifier.fillMaxWidth(),shape=corners,color=colors.surface){
        Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
    }
}
@Composable fun Heading(s:String){ Text(s,fontWeight=FontWeight.Bold,fontSize=18.sp) }
@Composable fun Hint(s:String){ Text(s,color=muted,fontSize=13.sp,lineHeight=20.sp) }
@Composable fun Fact(k:String,v:String,action:(()->Unit)?=null){
    Row(Modifier.fillMaxWidth().then(if(action!=null) Modifier.clickable(onClick=action) else Modifier).padding(vertical=6.dp),
        verticalAlignment=Alignment.CenterVertically){
        Text(k,Modifier.weight(1f),fontSize=15.sp)
        Spacer(Modifier.width(6.dp))
        Text(v,color=if(action!=null)colors.primary else muted,fontSize=14.sp,modifier=Modifier.widthIn(max=190.dp))
        if(action!=null) Text("  ›",color=colors.primary,fontSize=19.sp)
    }
}
@Composable fun Choices(list:List<String>,value:String,choose:(String)->Unit){
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        list.forEach { s->FilterChip(selected=value==s,onClick={choose(s)},label={Text(s)},
            colors=FilterChipDefaults.filterChipColors(selectedContainerColor=colors.primaryContainer,selectedLabelColor=colors.onPrimaryContainer)) }
    }
}
fun Long.moneyText()="¥"+display()
fun Long.dateText()=if(this>0) local().format(stamp) else "暂无记录"
@Composable fun BillLine(b:Bill,warning:String?=null,open:()->Unit){
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(19.dp)).background(colors.surface).clickable(onClick=open)
        .padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Box(Modifier.size(42.dp).background(colors.primaryContainer,CircleShape),contentAlignment=Alignment.Center){
            Text((if(b.kind==OUT) b.category else b.kind).take(1),fontWeight=FontWeight.Bold,color=colors.onPrimaryContainer)
        }
        Column(Modifier.weight(1f)){
            Text(b.merchant,maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
            Hint("${b.time.dateText().substring(5,16)}  ·  ${b.platform}")
            if(warning!=null) Text(warning,fontSize=12.sp,color=colors.error)
        }
        Column(horizontalAlignment=Alignment.End){
            Text((when(b.kind){OUT->"−"; IN,REFUND->"+";else->""})+b.money.display(),
                color=if(b.kind==REFUND || b.kind==IN) colors.primary else colors.onSurface,fontWeight=FontWeight.Bold,fontSize=17.sp)
            Hint(if(b.kind==OUT) b.category else b.kind)
        }
    }
}
@Composable fun Dashboard(a:MainActivity){
    var page by rememberSaveable { mutableIntStateOf(0) }
    var modal by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Bill?>(null) }
    val tick by revision.collectAsState()
    val link by NoticeLink.state.collectAsState()
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(tick){while(true){today=LocalDate.now();delay(60000)}}
    var state by remember {mutableStateOf<Pair<Summary,Audit>?>(null)}
    LaunchedEffect(tick,today){
        state=withContext(Dispatchers.IO){val s=a.store.summary();s to audit(s.rows)}
    }
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var day by remember { mutableIntStateOf(0) }
    var review by remember { mutableStateOf("待核查") }
    fun open(b:Bill){selected=b;modal="详情"}
    fun detail(b:Bill){a.draft=b}
    BackHandler(page!=0){page=0}
    Scaffold(containerColor=colors.background,snackbarHost={SnackbarHost(a.snackbar)},bottomBar={
        NavigationBar(containerColor=colors.surface,tonalElevation=0.dp){
            pages.forEachIndexed { i,s -> NavigationBarItem(page==i,{page=i},
                icon={ Icon(icons[i],s) },label={Text(s)},colors=NavigationBarItemDefaults.colors(
                    indicatorColor=colors.primaryContainer,selectedIconColor=colors.onPrimaryContainer)) }
        }
    }) { padding ->
        val data=state
        if(data==null){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()};return@Scaffold}
        val (summary,audit)=data
        val all=summary.rows
        val current=remember(all,today){all.filter { YearMonth.from(it.time.local())==YearMonth.from(today) }}
        val verified=remember(all){all.count { it.official }}
        val coverage=if(all.isEmpty()) "暂无流水" else "${verified*100/all.size}%  ·  $verified/${all.size}"
        val updates=remember(tick){listOf(WECHAT,ALIPAY).filter {pkg->
            val old=a.prefs.getString("okVersion"+pkg,null) ?: a.prefs.getString("base"+pkg,null)
            val now=a.version(pkg)
            if(old==null && now!="未检测到") a.prefs.edit().putString("base"+pkg,now).apply()
            old!=null && now!=old
        }}
        Column(Modifier.padding(padding).fillMaxSize().widthIn(max=720.dp)){
            Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically){
                if(page==0){
                    Image(painterResource(R.drawable.icon),null,Modifier.size(36.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Text(if(page==0)"花哪了" else pages[page],fontSize=25.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                if(page<2) FilledTonalButton(colors=ButtonDefaults.filledTonalButtonColors(containerColor=colors.primaryContainer,contentColor=colors.onPrimaryContainer),onClick={modal="补记"}){
                    Icon(Icons.Default.Add,null,Modifier.size(18.dp));Text(" 补记")
                } else TextButton(onClick={modal="模块"}){Text("模块状态")}
            }
            if(a.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Crossfade(page,label="切换页面"){ p->
                val filtered=remember(all,search,filter){if(p!=1) emptyList() else all.filter { (filter=="全部"||it.kind==filter) &&
                                (it.merchant+it.product+it.category+it.order+it.platform+it.money.display()).contains(search,true) }}
                LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp,4.dp,16.dp,24.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp)){
                    when(p){
                        0->{
                            item { Hero(current,summary.budget,today){modal="预算"} }
                            if(updates.isNotEmpty()) item { Panel(Modifier.clickable {modal="模块"}){
                                Text("应用版本变化，请核对自动捕获",color=colors.error)
                                Hint("通知监听和官方账单仍可使用  ›")
                            }}
                            if(!link.connected || all.none {it.live})item{
                                Panel(Modifier.clickable{modal="模块"}){
                                    Heading(if(link.connected)"检查自动记账" else if(link.pending)"正在连接通知监听" else "通知监听未连接")
                                    Hint(if(link.connected) "检查并补记通知栏里的支付提醒  ›" else "点此查看连接状态或修复监听  ›")
                                }
                            }
                            if(audit.warnings.isNotEmpty()) item {Panel { Fact("有 ${audit.warnings.size} 笔需要核查","去查看"){review="待核查";page=3} }}
                            item { Row(verticalAlignment=Alignment.CenterVertically){
                                Heading("最近流水"); Spacer(Modifier.weight(1f));TextButton(onClick={page=1}){Text("查看全部  ›")}
                            }}
                            if(all.isEmpty()) item { Empty("还没有交易","导入官方账单，或从下一笔支付开始记录。"){page=3} }
                            items(all.take(5),key={it.id}){b-> BillLine(b){open(b)} }
                        }
                        1->{
                            item { OutlinedTextField(search,{search=it},Modifier.fillMaxWidth(),singleLine=true,
                                leadingIcon={Icon(Icons.Default.Search,null)},placeholder={Text("搜索商户、商品、分类或订单号")},shape=corners) }
                            item { Choices(listOf("全部")+kinds,filter){filter=it} }
                            val results=filtered
                            item { Hint("共 ${results.size} 笔  ·  净消费 ${results.sumOf { it.net }.moneyText()}") }
                            items(results,key={it.id}){b->BillLine(b){open(b)}}
                        }
                        2->{
                            val rows=all.filter { YearMonth.from(it.time.local())==month }
                            item { Overview(all,today) }
                            item { MonthChart(month,rows,day,{month=month.plusMonths(it);day=0},{day=if(day==it) 0 else it}) }
                            if(day!=0){
                                val matches=rows.filter { it.time.local().dayOfMonth==day }
                                item { Hint("${month.monthValue} 月 $day 日 · ${matches.size} 笔") }
                                items(matches,key={it.id}){b->BillLine(b){open(b)}}
                            }
                            val spending=rows.filter {it.kind==OUT}
                            item { Ranking("商户排行",spending.groupBy {it.merchant}) }
                            item { Ranking("分类支出",spending.groupBy {it.category}) }
                            val recurring=spending.filter {it.id in audit.subscriptions}
                            item { Panel { Heading("订阅与周期扣费");Fact("当月合计",recurring.sumOf {it.money}.moneyText())
                                Hint("按续费字样或同商户同额月度、年度间隔推断。") } }
                            items(recurring,key={"sub"+it.id}){b->BillLine(b){open(b)}}
                        }
                        3->{
                            item { Panel {
                                Heading("官方账单核查")
                                Fact("流水覆盖",coverage)
                                Hint("已关联官方文件的流水占全部流水的比例。未导入的交易无法据此判断是否漏记。")
                                if(summary.report.isNotBlank()) Text(summary.report,fontSize=14.sp)
                                Button({a.file.launch(arrayOf("*/*"))},Modifier.fillMaxWidth()){Text("导入微信 / 支付宝 CSV 或 XLSX")}
                                if(a.prefs.contains("dir")) Fact("定期扫描已开启","关闭"){a.stopDirectory()}
                                else Fact("自动导入","选择本机账单目录"){a.tree.launch(null)}
                                Hint("仅选择存放已解压账单的专用文件夹。电量充足时约每 6 小时扫描一次。")
                            }}
                            item { Choices(listOf("待核查","未对上官方","仅官方","已匹配"),review){review=it} }
                            val results=all.filter {when(review){
                                "待核查" -> it.id in audit.warnings
                                "未对上官方" -> !it.official
                                "仅官方" -> it.official && it.via.size==1
                                else -> it.official && it.via.size>1
                            }}
                            if(results.isEmpty()) item {Panel {Hint("当前筛选下没有记录")}}
                            items(results,key={it.id}){b-> BillLine(b,audit.warnings[b.id]?.joinToString(" · ")){open(b)} }
                        }
                        4->{
                            item { Panel {
                                Heading("记账设置")
                                Fact("模块与来源","运行状态"){modal="模块"}
                                Fact("每月生活费",if(summary.budget==0L)"设置" else summary.budget.moneyText()){modal="预算"}
                                Fact("指纹与生物识别",if(a.locked)"已开启" else "开启"){if(a.locked)a.lock(false) else a.authenticate(true)}
                                Hint("应用锁开启后，桌面组件隐藏金额。后台仍可记账。")
                            }}
                            item { Panel {
                                Heading("本地数据")
                                Fact("加密备份","保存到文件"){a.backup.launch("花哪了-$today.hnl")}
                                Fact("恢复账本","选择备份"){a.recover.launch(arrayOf("*/*"))}
                                Hint("恢复将替换全部流水、预算和分类规则。请妥善保存密码，文件仅保存在你选择的位置。")
                            }}
                            item { Panel {Heading("花哪了   ${BuildConfig.VERSION_NAME}");Hint("本地个人账本 · 不申请联网权限。金额以人民币分保存。净消费按支付日计支出、到账日计退款，转账等单列。")}}
                        }
                    }
                }
            }
        }
        fun close(){modal=""}
        when(modal){
            "预算"->BudgetDialog(a,summary.budget,::close)
            "模块"->Sheet("模块与来源",::close){ ModulePanel(a,summary,coverage,updates) }
            "补记"->Sheet("补记一笔",::close){
                Fact("手动录入","填写交易"){close();detail(Bill(0,System.currentTimeMillis(),WX,via=setOf(MANUAL)))}
                Fact("本地文字识别","选择图片"){close();a.photo.launch(arrayOf("image/*"))}
                Hint("只选择本人已裁剪的交易信息，不要选含验证码、付款码、凭证或聊天的图片。识别后可校对。")
            }
            "详情"->selected?.let { b -> Sheet("交易详情",::close){
                Detail(b,audit)
                Fact("核查标记",if(b.reviewed)"撤销已核查" else "标为已核查"){
                    a.runTask{a.store.review(b.id,!b.reviewed);"核查标记已更新"};close()
                }
                Fact("重复流水","手动合并"){modal="合并"}
                Row { Button(onClick={close();detail(b)}){Text("编辑与分类")}
                    TextButton(onClick={modal="删除"}){Text("删除",color=colors.error)} }
            }}
            "合并"->selected?.let { base -> Sheet("选择同一笔交易",::close){
                Hint("仅列出十分钟内同平台、同类型、同额且单号不冲突的流水。保留当前详情并合并来源，操作不可撤销。")
                val options=all.filter { x -> x.id!=base.id && x.kind==base.kind && base.money==x.money &&
                    x.platform==base.platform && kotlin.math.abs(x.time-base.time)<=600000 &&
                    (x.order.isBlank() || base.order.isBlank() || base.order==x.order) }
                if(options.isEmpty()) Hint("没有可合并的流水")
                options.forEach { x ->
                    Fact(x.merchant,x.time.dateText()+" "+x.via.joinToString("、")){
                        modal="确认合并"+x.id
                    }
                }
            }}
            "删除"->Sheet("确认删除这笔流水？",::close){
                Hint("重新导入对应的官方账单时，这笔交易可能再次出现。")
                Button(onClick={val b=selected!!;a.runTask{a.store.delete(b);"已删除"};close()}){Text("确认删除")}
            }
        }
        if(modal.startsWith("确认合并"))Sheet("确认合并两笔流水？",::close){
            Hint("两次独立支付请取消。本操作将减少一条记录。")
            Button(onClick={val id=modal.removePrefix("确认合并");val base=selected!!.id
                a.runTask{a.store.combine(base,id);"合并完成"};close()}){Text("确认同一笔")}
        }
        a.draft?.let { Editor(a,it,all.any { b->b.id==it.id }) }
        a.archive?.let { ArchiveDialog(a,it) }
    }
}
@Composable fun Empty(title:String,desc:String,action:()->Unit){
    Panel { Heading(title);Hint(desc);OutlinedButton(onClick=action){Text("前往核查")} }
}
@Composable fun Sheet(title:String,close:()->Unit,body:@Composable ColumnScope.()->Unit){
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,securePolicy=androidx.compose.ui.window.SecureFlagPolicy.SecureOn)){
        Surface(Modifier.padding(16.dp).widthIn(max=520.dp).fillMaxWidth().heightIn(max=720.dp),shape=corners,color=colors.surface){
            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Heading(title);Spacer(Modifier.weight(1f));IconButton(onClick=close){Icon(Icons.Default.Close,"关闭")}
                }
                body()
            }
        }
    }
}
