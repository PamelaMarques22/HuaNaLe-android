package cn.huanale

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

const val WECHAT="com.tencent.mm"
const val ALIPAY="com.eg.android.AlipayGphone"
fun platform(pkg:String) = when(pkg){ WECHAT->WX; ALIPAY->ALI; else->null }
private val wxTitle=Regex("""(?:微信支付|微信收款助手|微信支付助手|微信支付通知|微信支付服务)""")
private val aliTitle=Regex("""(?:支付宝支付|支付助手|花呗|商家服务|支付成功|付款成功|退款成功|扣款成功|自动扣款成功|交易提醒|支付通知|退款到账|收款到账|支付宝到账提醒|支付宝支付成功|支付宝交易提醒)(?:通知|提醒)?""")
private val resultTitle=Regex("""(?:微信支付|支付宝)?\s*(?:支付成功|付款成功|退款成功|扣款成功|已成功支付|自动扣费成功|收款到账|交易成功)\s*[:：]?\s*[¥￥]?\s*\d{1,9}(?:\.\d{1,2})?\s*元?""")
fun paymentServiceTitle(pkg:String,title:String)=when(pkg){
    WECHAT -> wxTitle.matches(title)
    ALIPAY -> aliTitle.matches(title) || resultTitle.matches(title)
    else -> false
}
fun allowedTitle(pkg:String,title:String):Boolean {
    val t=title.trim()
    return paymentServiceTitle(pkg,t) || (pkg==ALIPAY && t=="支付宝") ||
        (pkg==WECHAT && (t=="微信支付成功" || t=="微信支付凭证" || (t.startsWith("微信支付") && resultTitle.matches(t))))
}
val failed=Regex("未支付成功|未付款成功|不成功|未能支付|支付中|待处理|待支付|等待支付|请支付|请付款|未扣款|未扣费|扣款中|未完成支付|失败|交易关闭|交易取消|已取消|已关闭|已撤销|未支付|待支付|未付款|待付款|处理中|退款中|退款申请|等待付款|即将|预扣|待扣|待确认|未收款|待收款|待领取|未领取|未完成|将于|预计|未到账|申请中|正在退款|未成功")
val sensitive=Regex("验证码|密码|校验码|动态码|安全码|付款码数字|登录|授权码|短信码|密钥|支付口令|支付凭证号|https?://|卡号[:：]?\\s*[0-9]{12,}")
private val success=Regex("支付成功|付款成功|已完成付款|已成功消费|已消费|已(?:成功)?(?:支付|付款|扣款|扣费)|成功(?:支付|付款|扣款|扣费)|扣款成功|扣费成功|消费成功|交易成功|收款到账|收款成功|退款到账|退款成功|退款已到账|已退回|转账成功|红包已领取|红包发送成功|充值成功|提现成功|还款成功|续费成功|完成支付|[0-9]元的支出|微信支付收款|二维码收款|(?:向|在)[^，。；\\n]{1,28}(?:付款|支付|消费)\\s*[¥￥0-9]")
private val paidReceipt=Regex("""(?:微信支付凭证|支付成功通知|付款成功通知)[\s\S]{0,150}?(?:付款金额|支付金额|实付金额|实际支付|扣款金额)\s*[:：]?\s*[￥¥0-9]""")
private val paidAt=Regex("""(?:你|您)?已(?:成功)?(?:向|在)[^，。；\n]{1,32}(?:支付|付款|消费)(?:了)?\s*(?:人民币)?\s*[￥¥0-9]""")
fun hasConfirmedPayment(text:String)=success.containsMatchIn(text) || paidReceipt.containsMatchIn(text) || paidAt.containsMatchIn(text)
fun hasAmountMarker(text:String)=marked.containsMatchIn(text)
private const val num="""((?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]{1,10})(?:\.[0-9]{1,2})?)(?![0-9.,])"""
private val paid=Regex("""(?:实际支付金额|实际付款金额|实际支付|实付金额|实付款|实付|实际付款|实际扣款|实际扣费)\s*[:：]?\s*[¥￥]?\s*"""+num)
private val refund=Regex("""(?:退款金额|退回金额|退款到账|退款成功|已退回|已退款)\s*[:：]?\s*[¥￥]?\s*"""+num)
private val marked=Regex("""[¥￥]\s*"""+num+"""|(?<![\d.,])"""+num+"""\s*元""")
private val contextual=Regex("""(?:支付金额|付款金额|扣款金额|消费金额|交易金额|收款金额|转账金额|红包金额)\s*[:：]?\s*[¥￥]?\s*"""+num)
private val dateToken=Regex("""20\d\d[-/]\d{1,2}[-/]\d{1,2} \d{1,2}:\d{2}(?::\d{2})?""")
fun parseDate(s:String):Long? = runCatching {
    LocalDateTime.parse(s.trim().replace('/','-'),DateTimeFormatter.ofPattern("uuuu-M-d H:mm[:ss]")
        .withResolverStyle(java.time.format.ResolverStyle.STRICT)).ms()
}.getOrNull()
private fun String.field(names:String):String = Regex("""(?:^|[，,。；;\s])(?:$names)\s*[:：]\s*([^，,。；;\n]{1,80})""")
    .find(this)?.groupValues?.get(1)?.split(Regex("""\s+\S{2,6}[:：]"""))?.first()?.clean().orEmpty()
fun safeMethod(value:String) = value.clean().replace(Regex("\\d{5,}"),"").take(35)
fun orderId(value:String) = value.trim().takeIf { Regex("[A-Za-z0-9_-]{5,80}").matches(it) }.orEmpty()
fun parsePayment(raw:String,platform:String,source:String,at:Long):Bill? {
    val s=raw.take(2400).replace('　',' ').replace('\u00a0',' ')
        .replace(Regex("""([¥￥])\s*([0-9]{1,9}\.\d{2}),\s*(?=\D)"""),"$1$2，")
    if(sensitive.containsMatchIn(s) || failed.containsMatchIn(s) || !hasConfirmedPayment(s)) return null
    val kind=kindOf(s.substringBefore("商品说明").substringBefore("商品名称")
        .replace(Regex("红包抵扣|红包优惠|使用红包|抵扣红包"),""))
    val primary=if(kind==REFUND) refund else paid
    val explicit=primary.findAll(s).map { it.groupValues[1] }.distinct().toList()
    val others=marked.findAll(s).map { it.groupValues[1].ifBlank { it.groupValues[2] } }.distinct().toList()
    val amount=when {
        explicit.isNotEmpty() -> explicit.singleOrNull()
        Regex("优惠|红包抵|立减|折扣|应付|原价").containsMatchIn(s) -> null
        others.isNotEmpty() -> others.singleOrNull()
        else -> contextual.findAll(s).singleOrNull()?.groupValues?.get(1)
    }?.cents() ?: return null
    val merchant=s.field("商户名称|商家名称|商户|商家|收款方|收款商户|商户全称|商家全称|交易对方|交易对象|对方|付款给").ifBlank {
        Regex("""(?:向|在)([^\n，,。；;：:¥￥]{1,32}?)(?:付款|支付|消费|成功扣款)""").find(s)?.groupValues?.get(1)?.clean()
    }.orEmpty().ifBlank { UNKNOWN }
    val item=s.field("商品名称|商品说明|商品|项目").ifBlank {
        listOf("自动续费","自动扣款","自动扣费","会员续费","外卖","扫码支付","付款码","网购","订阅").firstOrNull { it in s }.orEmpty()
    }
    val time=dateToken.find(s)?.value?.let(::parseDate) ?: at
    val order=orderId(s.field(if(kind==REFUND) "退款单号|退款订单号" else "订单号|交易单号|交易订单号|交易号"))
    return Bill(amount,time,platform,merchant,item,safeMethod(s.field("支付方式|付款方式|资金渠道")),
        kind,order,orderId(s.field("原订单号|原交易单号|原交易号")),setOf(source),
        if(source==OCR) 70 else if(order.isNotBlank()) 96 else if(merchant==UNKNOWN) 72 else 88)
}
