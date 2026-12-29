package cn.huanale

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*

@Composable fun Field(title:String,value:String,type:KeyboardType=KeyboardType.Text,write:(String)->Unit){
    OutlinedTextField(value, {write(it.take(100))},Modifier.fillMaxWidth(),singleLine=true,label={Text(title)},
        visualTransformation=if(type==KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions=KeyboardOptions(keyboardType=type))
}
@Composable fun BudgetDialog(a:MainActivity,budget:Long,close:()->Unit){
    var text by remember { mutableStateOf(if(budget==0L) "" else budget.display()) }
    Sheet("月度生活费",close){
        Field("每月预算（元）",text,KeyboardType.Decimal){text=it}
        Hint("每日额度为剩余预算除以本月剩余天数，含今天。")
        Button({val n=text.cents()!!;a.runTask{a.store.budget(n);"预算已保存"};close()},
            enabled=text.cents()!=null && !text.startsWith('-')){Text("保存预算")}
        if(budget>0L) TextButton({a.runTask{a.store.budget(0);"已取消预算"};close()}){Text("取消预算")}
    }
}
@Composable fun ArchiveDialog(a:MainActivity,pair:Pair<Uri,Boolean>){
    var password by remember { mutableStateOf("") }
    var check by remember { mutableStateOf("") }
    Sheet(if(pair.second)"恢复加密账本" else "设置备份密码",{a.archive=null}){
        Hint(if(pair.second)"将覆盖当前账本、预算和分类规则。建议先备份现有数据。" else "至少 8 位。忘记密码将无法恢复。")
        Field("备份密码",password,KeyboardType.Password){password=it}
        if(!pair.second)Field("再次输入",check,KeyboardType.Password){check=it}
        Button({a.handleArchive(pair,password.toCharArray())},enabled=password.length>=8 && (pair.second || check==password)){
            Text(if(pair.second)"解密并替换账本" else "加密保存")
        }
    }
}
@Composable fun Detail(b:Bill,audit:Audit){
    Text(b.money.moneyText(),fontSize=32.sp,color=colors.primary)
    Fact("商户",b.merchant);Fact("商品",b.product.ifBlank {"未提供"})
    Fact("时间",b.time.dateText());Fact("平台",b.platform);Fact("方式",b.method.ifBlank{"未提供"})
    Fact("类型",b.kind);Fact("分类",b.category)
    Fact("订单号",b.order.ifBlank{"未提供"})
    if(b.kind==REFUND)Fact("原订单",b.original.ifBlank {"未关联"})
    Fact("退款状态",audit.status[b.id] ?: if(b.kind==REFUND)"退款流水" else "暂无关联退款")
    Fact("来源",b.via.joinToString("、")+(if(b.edited)" · 已编辑" else ""))
    Fact("规则可信度","${b.confidence} / 100")
    audit.warnings[b.id]?.forEach { Text(it,color=colors.error) }
}
@Composable fun Editor(a:MainActivity,b:Bill,existing:Boolean){
    var money by remember {mutableStateOf(if(b.money>0)b.money.display() else "")}
    var merchant by remember {mutableStateOf(b.merchant.takeIf {b.known}.orEmpty())}
    var product by remember {mutableStateOf(b.product)}
    var method by remember {mutableStateOf(b.method)}
    var time by remember {mutableStateOf(b.time.dateText())}
    var platform by remember {mutableStateOf(b.platform)}
    var kind by remember {mutableStateOf(b.kind)}
    var category by remember {mutableStateOf(if(existing)b.category else "")}
    var learn by remember {mutableStateOf(false)}
    var order by remember {mutableStateOf(b.order)}
    var original by remember {mutableStateOf(b.original)}
    Sheet(if(existing)"编辑交易" else if(OCR in b.via)"校对图片识别" else "手动补记",{a.draft=null}){
        Field("实际金额（元）",money,KeyboardType.Decimal){money=it}
        Field("交易商户",merchant){merchant=it}
        Field("商品或服务",product){product=it}
        Choices(platforms,platform){platform=it}
        Choices(kinds,kind){kind=it}
        Hint("分类建议 · "+classify(merchant+product))
        Choices(categories,category){category=it}
        Field("自定义分类（留空自动分类）",category){category=it.take(16)}
        Row(verticalAlignment=Alignment.CenterVertically){
            Checkbox(learn,{learn=it});Text("记住该商户分类")
        }
        Field("交易时间（年-月-日 时:分:秒）",time){time=it}
        Field("支付方式",method){method=it}
        Field(if(kind==REFUND)"退款单号" else "订单号（可选）",order){order=it}
        if(kind==REFUND)Field("原订单号（关联退款）",original){original=it}
        val t=parseDate(time)
        val valid=money.cents()!=null && !money.startsWith("-") && t!=null && t>0L && t<=System.currentTimeMillis()+60000 &&
            (order.isBlank() || orderId(order).isNotBlank()) && (original.isBlank() || orderId(original).isNotBlank()) &&
            !sensitive.containsMatchIn(merchant+product+method)
        if(!valid)Hint("请检查金额、时间和单号。单号限 5–80 位字母、数字、短横线和下划线。")
        Button(onClick={
            val updated=b.copy(money=money.cents()!!,time=t!!,merchant=merchant.clean().ifBlank {UNKNOWN},
                product=product.clean(),method=safeMethod(method),platform=platform,kind=kind,order=orderId(order),
                original=if(kind==REFUND)orderId(original) else "",category=category.clean().ifBlank {classify(merchant+product)})
            val rememberShop=learn
            a.runTask {
                if(existing || rememberShop) a.store.edit(updated,rememberShop)
                else a.store.post(listOf(Entry(updated,"user-"+updated.id)))
                "已保存"
            }
            a.draft=null
        },modifier=Modifier.fillMaxWidth(),enabled=valid && !a.busy){Text("保存交易")}
    }
}
@Composable fun ModulePanel(a:MainActivity,s:Summary,coverage:String,updates:List<String>){
    val p=a.prefs
    val boot=Settings.Global.getInt(a.contentResolver,"boot_count",-1)
    val tick by revision.collectAsState()
    val link by NoticeLink.state.collectAsState()
    val access=remember(tick,link){a.hasListenerAccess()}
    var confirm by remember {mutableStateOf(false)}
    fun settings(){
        runCatching { a.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .onFailure {a.say("请从系统设置搜索通知使用权")}
    }
    Fact("系统通知监听",when {
        link.connected && link.checked -> "已连接 · 核验通过"
        link.connected -> "正在核验"
        !access -> "未授权"
        link.pending -> "正在重连"
        else -> "已授权，未连接"
    }){settings()}
    Hint(link.detail.ifEmpty {"等待系统回调"})
    if(!access){
        Button({settings()}){Text("打开通知使用权设置")}
    } else if(link.connected){
        Button({NoticeLink.reconnect(a,true)},enabled=!link.pending){Text("检查并补记")}
        Hint("只检查最近 30 分钟仍在通知栏的支付提醒。请先保留提醒，再点检查。应用内消息或没有金额的通知无法自动入账。")
    } else {
        if(confirm){
            Text("将重启花哪了的通知监听组件。部分手机可能需要重新开启通知使用权，账本会保留。")
            Row {
                Button({confirm=false;NoticeLink.repair(a)},enabled=!link.pending){Text("确认修复")}
                TextButton({confirm=false}){Text("取消")}
            }
        } else {
            Button({confirm=true},enabled=!link.pending){Text("修复连接")}
        }
        TextButton({settings()}){Text("打开系统通知使用权设置")}
        Hint("若修复后仍未连接，请在通知使用权里关闭再开启花哪了，允许自启动并取消后台电量限制。普通通知开关与通知使用权是两项设置。")
    }
    Fact("最近连接",p.getLong("listenerAttached",0).dateText())
    Fact("模块版本",BuildConfig.VERSION_NAME)
    listOf(WECHAT,ALIPAY).forEach {pkg->
        val v=a.version(pkg)
        val last=p.getLong("module"+pkg,0)
        val recent=boot>=0 && p.getInt("moduleBoot"+pkg,-2)==boot && last>0 && p.getString("moduleVer"+pkg,null)==v
        HorizontalDivider()
        Fact(platform(pkg)!!,v)
        val loaded=recent && p.getInt("moduleBuild"+pkg,0)==BuildConfig.VERSION_CODE
        Fact("模块激活信号",if(loaded)"当前版本已加载" else if(recent)"需重启该应用" else "未确认")
        for((label,key) in listOf("通知" to "notice","模块" to "hook")){
            val result=p.getString("capture"+key+pkg,null)
            if(result!=null){
                val at=p.getLong("captureAt"+key+pkg,0).dateText()
                Hint("$label · $at\n$result")
            }
        }
        Fact("上次加载",last.dateText())
        Fact("上次模块入账",p.getLong("hookOK"+pkg,0).dateText())
        Fact("上次通知入账",p.getLong("noticeOK"+pkg,0).dateText())
        val verified=p.getString("okVersion"+pkg,null)==v
        Fact("版本兼容性",if(verified)"本机曾解析该版本" else "未实测")
        if(pkg in updates) Text("版本变化或未检测到，请检查作用域及支付通知，导入账单核查。",color=colors.error)
    }
    Hint("在 LSPosed 中启用花哪了，仅选择微信和支付宝，重启对应应用。加载回报不能证明每笔支付都能识别。")
    HorizontalDivider()
    Fact("目录导入",if(p.contains("dir"))"已设置" else "未启用")
    Fact("上次扫描",p.getLong("scanned",0).dateText())
    Fact("图片识别","本地模型 · 按需")
    Fact("手动补记","可用")
    Fact("今日实时新增",s.captured.toString())
    Fact("累计去重",s.duplicates.toString())
    Fact("最近记账",s.last.dateText())
    Fact("最近解析失败",p.getString("failure",null) ?: "暂无记录")
    Fact("官方覆盖率",coverage)
}
