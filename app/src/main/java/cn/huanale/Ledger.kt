package cn.huanale

import java.math.BigDecimal
import java.security.MessageDigest
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.abs

const val WX = "微信"
const val ALI = "支付宝"
const val MODULE = "模块"
const val NOTICE = "通知"
const val FILE = "官方"
const val OCR = "图片"
const val MANUAL = "手动"
const val OUT = "消费"
const val REFUND = "退款"
const val IN = "收入"
const val UNKNOWN = "未注明商户"
val kinds = listOf(OUT, REFUND, IN, "转账","红包","充值","提现","还款")
val platforms = listOf(WX, ALI, "其他")
val sources = listOf(MODULE, NOTICE, FILE, OCR, MANUAL)
val stamp: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
    .withResolverStyle(java.time.format.ResolverStyle.STRICT)
fun Long.local(): LocalDateTime = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDateTime()
fun LocalDateTime.ms() = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
fun Long.display() = BigDecimal.valueOf(this,2).toPlainString()
fun String.cents(): Long? {
    val s = trim().replace("￥","").replace("¥","").removeSuffix("元").trim()
    if (!Regex("""[+-]?(?:\d{1,10}|\d{1,3}(?:,\d{3}){1,2})(?:\.\d{1,2})?""").matches(s)) return null
    return s.replace(",","").toBigDecimal().abs().movePointRight(2).longValueExact().takeIf { it>0 }
}
fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    .joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
fun String.clean() = trim().replace(Regex("[\\p{Cntrl}]")," ").take(100)
    .let { if(it == "/" || it == "-") "" else it }
fun String.key() = lowercase().filter { it.isLetterOrDigit() }
private val classes = mapOf("餐饮" to "外卖|餐饮|饭|餐厅|咖啡|奶茶|面馆|饿了么|快餐|麦当劳|肯德基|食堂",
    "出行" to "打车|滴滴|车票|地铁|公交|加油|出行|铁路|停车",
    "购物" to "淘宝|天猫|京东|拼多多|网购|商场|服饰", "日用" to "超市|便利店|生鲜|水果|菜场",
    "居住" to "房租|水费|电费|燃气|物业", "健康" to "医院|药房|医疗|诊所",
    "学习" to "书店|课程|培训|教育", "娱乐" to "游戏|电影|音乐|视频|会员|订阅|续费")
val categories = classes.keys.toList() + "其他"
private val patterns=classes.mapValues { Regex(it.value) }
fun classify(value:String) = patterns.entries.firstOrNull { it.value.containsMatchIn(value) }?.key ?: "其他"
fun kindOf(label:String, income:Boolean=false):String =
    when {
        "转账退回" in label || "转账退款" in label -> "转账"
        "红包退回" in label || "红包退款" in label -> "红包"
        "退款" in label || "退回" in label -> REFUND
        "红包" in label -> "红包"
        "还款" in label -> "还款"
        "提现" in label -> "提现"
        "充值" in label && "话费" !in label && "游戏" !in label -> "充值"
        "转账" in label || "转出" in label || "转入" in label -> "转账"
        income || "收款成功" in label || "收款到账" in label || "微信支付收款" in label || "二维码收款" in label -> IN
        else -> OUT
    }

data class Bill(
    val money:Long, val time:Long, val platform:String, val merchant:String = UNKNOWN,
    val product:String="", val method:String="", val kind:String=OUT, val order:String="",
    val original:String="", val via:Set<String>, val confidence:Int=100,
    val category:String=classify(merchant+product), val note:String="",
    val id:String=UUID.randomUUID().toString(), val edited:Boolean=false, val reviewed:Boolean=false
) {
    val net get() = when(kind){OUT->money; REFUND-> -money; else->0L}
    val recurring get() = Regex("自动续|自动扣|代扣|订阅|连续包|会员续|包月|包年").containsMatchIn(product+merchant)
    val official get() = FILE in via
    val live get() = MODULE in via || NOTICE in via
    val known get() = merchant != UNKNOWN && merchant.key().isNotEmpty()
    fun validate():Bill {
        require(money in 1..999999999999L && time in 1..4102444800000L && platform in platforms &&
            kind in kinds && confidence in 0..100 && via.isNotEmpty() && sources.containsAll(via))
        require(listOf(merchant,product,method,category,order,original,id,note).all { it.length<=240 })
        return this
    }
}
data class Entry(val bill:Bill, val token:String)
data class Decision(val bill:Bill, val merged:Boolean)

// Candidates come from the platform/order and platform/time indexes. Pair different channels once.
fun reconcile(new:Bill, candidates:List<Bill>, pairedId:String?=null, strictLive:Boolean=false):Decision {
    val same = candidates.filter { it.platform==new.platform && it.kind==new.kind }
    val orderMatch = same.singleOrNull { new.order.isNotBlank() && it.order==new.order &&
        (new.kind!=REFUND || (it.time/1000==new.time/1000 && it.money==new.money)) }
    val paired = same.singleOrNull { it.id==pairedId && it.money==new.money }
    val near = same.filter {
        !(strictLive && new.live && it.live && it.id!=pairedId) &&
        it.via.intersect(new.via).isEmpty() && it.money==new.money &&
        (it.order.isBlank() || new.order.isBlank() || new.order==it.order) &&
        (it.original.isBlank() || new.original.isBlank() || it.original==new.original) &&
        ((it.known && new.known && it.merchant.key()==new.merchant.key() && abs(it.time-new.time)<=90000) ||
         (it.live && new.live && it.time==new.time && it.merchant==new.merchant && it.product==new.product))
    }
    val old = paired ?: orderMatch ?: near.singleOrNull()
    if(old==null) return Decision(if(near.size>1) new.copy(note="多笔候选，待核对") else new,false)
    val (best,other) = if(!old.edited && (new.official || (!old.official && (new.confidence>old.confidence || MODULE in new.via)))) new to old else old to new
    return Decision(best.copy(id=old.id,via=old.via+new.via,
        reviewed=old.reviewed && old.money==new.money,
        order=best.order.ifBlank { other.order }, original=best.original.ifBlank { other.original },
        merchant=if(best.known) best.merchant else other.merchant,
        product=best.product.ifBlank { other.product }, method=best.method.ifBlank { other.method },
        note=when {
            old.money!=new.money -> "同订单金额不符，另一个金额 ¥${other.money.display()}"
            old.note.isNotBlank() -> old.note
            else -> new.note
        }),true)
}
data class Audit(val warnings:Map<String,List<String>>, val status:Map<String,String>, val subscriptions:Set<String>)
fun audit(rows:List<Bill>):Audit {
    val warnings=mutableMapOf<String,MutableList<String>>()
    val status=mutableMapOf<String,String>()
    val subscriptions=mutableSetOf<String>()
    fun warn(b:Bill,s:String){warnings.getOrPut(b.id){mutableListOf()}.add(s)}
    val expenses=rows.filter { it.kind==OUT }
    val orders=expenses.filter { it.order.isNotBlank() }.groupBy { it.platform to it.order }
    val returns=rows.filter { it.kind==REFUND }.groupBy { it.platform to it.original }
    returns.forEach { (key,list) ->
        val base=orders[key]?.singleOrNull()
        if(base==null) list.forEach { warn(it,"退款未关联原订单") }
        else {
            val sum=list.sumOf { it.money }
            status[base.id]=when {
                sum>base.money -> "退款超额".also { warn(base,it) }
                sum==base.money -> "全额退款"
                else -> "部分退款 ¥${sum.display()}"
            }
        }
    }
    rows.forEach {
        if(it.note.isNotBlank() && !(it.id in status && it.note.startsWith("原单显示"))) warn(it,it.note)
        if(it.confidence<80) warn(it,"识别信息有限")
    }
    expenses.groupBy { it.platform to it.merchant.key() }.values.forEach { group ->
        val sorted=group.sortedBy { it.time }
        val previous=mutableMapOf<Long,Bill>()
        sorted.forEachIndexed { i,b ->
            if(b.recurring) subscriptions+=b.id
            if(b.known) {
                val last=previous.put(b.money,b)
                if(last!=null) {
                    val days=java.time.temporal.ChronoUnit.DAYS.between(last.time.local().toLocalDate(),b.time.local().toLocalDate())
                    if(b.time-last.time<=120000) warn(b,"两分钟内同额，疑似重复扣费")
                    if(days in 27..33 || days in 364..366) subscriptions.addAll(listOf(last.id,b.id))
                }
                if(i>=5 && b.money>sorted.subList(maxOf(0,i-20),i).map { it.money }.sorted().let { it[it.size/2] }*3)
                    warn(b,"超过该商户近期中位数三倍")
            }
        }
    }
    rows.filter { it.reviewed }.forEach {warnings.remove(it.id)}
    return Audit(warnings,status,subscriptions)
}
