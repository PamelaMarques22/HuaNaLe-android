package cn.huanale

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.*
import java.nio.charset.Charset
import java.time.LocalDate
import java.util.zip.ZipInputStream

const val MAX_FILE=16*1024*1024
fun InputStream.bounded(limit:Int):ByteArray {
    val out=ByteArrayOutputStream()
    val buf=ByteArray(16384)
    while(true){
        val n=read(buf)
        if(n<0) break
        require(n+out.size()<=limit)
        out.write(buf,0,n)
    }
    return out.toByteArray()
}
private fun csv(s:String):List<List<String>> {
    val rows=mutableListOf<List<String>>()
    var row=mutableListOf<String>()
    val field=StringBuilder()
    var quote=false
    var i=0
    var cells=0
    while(i<=s.length){
        val c=s.getOrNull(i++) ?: '\n'
        when {
            c=='"' && quote && s.getOrNull(i)=='"' -> { field.append(c); i++ }
            c=='"' -> quote=!quote
            !quote && (c==',' || c=='\n') -> {
                require(++cells<=600000)
                row+=field.toString().trim()
                field.clear()
                if(c=='\n'){ rows+=row; row=mutableListOf() }
            }
            else -> field.append(c)
        }
    }
    require(!quote)
    return rows
}
private fun xml(bytes:ByteArray, block:(XmlPullParser)->Unit) {
    val parser=XmlPullParserFactory.newInstance().newPullParser()
    if(parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL)) parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
    parser.setInput(bytes.inputStream(),null)
    while(parser.nextToken()!=XmlPullParser.END_DOCUMENT){
        require(parser.eventType!=XmlPullParser.DOCDECL)
        block(parser)
    }
}
private fun excel(bytes:ByteArray):List<List<String>> {
    var budget=40*1024*1024
    val files=mutableMapOf<String,ByteArray>()
    ZipInputStream(bytes.inputStream()).use { zip ->
        repeat(300) {
            val e=zip.nextEntry ?: return@use
            val data=zip.bounded(budget)
            budget-=data.size
            if(e.name in setOf("xl/sharedStrings.xml","xl/worksheets/sheet1.xml")) files[e.name]=data
        }
    }
    val strings=mutableListOf<String>()
    val text=StringBuilder()
    files["xl/sharedStrings.xml"]?.let { bytesXml ->
        xml(bytesXml) { p ->
            if(p.eventType==XmlPullParser.START_TAG && p.name=="t") text.append(p.nextText())
            if(p.eventType==XmlPullParser.END_TAG && p.name=="si"){
                require(strings.size<300000)
                strings+=text.toString().trim()
                text.clear()
            }
        }
    }
    val rows=mutableListOf<List<String>>()
    var row=mutableListOf<String>()
    var col=0
    var type:String?=null
    var cells=0
    xml(requireNotNull(files["xl/worksheets/sheet1.xml"])) { p ->
        if(p.eventType==XmlPullParser.START_TAG) when(p.name){
            "row" -> row=mutableListOf()
            "c" -> {
                col=p.getAttributeValue(null,"r")?.takeWhile { it in 'A'..'Z' }
                    ?.fold(0){v,c-> v*26+(c-'A'+1)}?.minus(1) ?: row.size
                require(col in 0..127)
                type=p.getAttributeValue(null,"t")
                text.clear()
            }
            "v","t" -> text.append(p.nextText())
        }
        if(p.eventType==XmlPullParser.END_TAG) when(p.name){
            "c" -> {
                while(row.size<=col){ require(++cells<=600000); row.add("") }
                row[col]=if(type=="s") strings[text.toString().toInt()] else text.toString().trim()
            }
            "row" -> { require(rows.size<60000); rows+=row }
        }
    }
    return rows
}
data class Statement(val entries:List<Entry>,val rejected:Int,val skipped:Int,val platform:String)
fun statement(bytes:ByteArray):Statement {
    require(bytes.size<=MAX_FILE)
    val rows=if(bytes.take(2)==listOf(80.toByte(),75.toByte())) excel(bytes) else {
        val utf=bytes.toString(Charsets.UTF_8)
        csv((if('\uFFFD' in utf) bytes.toString(Charset.forName("GB18030")) else utf).removePrefix("\uFEFF"))
    }
    val start=rows.indexOfFirst { r -> "交易时间" in r && "交易对方" in r && r.any { it.startsWith("金额") } }
    require(start>=0)
    val headers=rows[start].map { it.substringBefore("(").substringBefore("（").trim() }
    val pre=rows.take(start).joinToString { it.joinToString() }
    val platform=when {
        "支付宝" in pre || "交易订单号" in headers || "交易分类" in headers || "交易号" in headers -> ALI
        "微信" in pre || "交易单号" in headers -> WX
        else -> error("未知格式")
    }
    require(headers.any { it in setOf("当前状态","交易状态") } && "收/支" in headers)
    var bad=0
    var skip=0
    val counts=mutableMapOf<String,Int>()
    val entries=rows.drop(start+1).mapNotNull { r ->
        fun col(vararg fields:String)=fields.firstNotNullOfOrNull { name -> r.getOrNull(headers.indexOf(name))?.clean() }.orEmpty()
        val date=col("交易时间")
        if(date.isBlank() || r.size<3) return@mapNotNull null
        val status=col("当前状态","交易状态")
        val label=col("交易类型","交易分类")
        val dir=col("收/支")
        val item=col("商品","商品说明","商品名称")
        if(failed.containsMatchIn(status) || sensitive.containsMatchIn(item+col("交易对方")+col("支付方式","收/付款方式","付款方式"))){skip++;return@mapNotNull null}
        val time=parseDate(date) ?: date.toBigDecimalOrNull()?.takeIf { it.toInt() in 30000..73000 }?.let {
            LocalDate.of(1899,12,30).atStartOfDay().plusSeconds(it.multiply(86400.toBigDecimal())
                .setScale(0,java.math.RoundingMode.HALF_UP).longValueExact()).ms()
        }
        val money=col("金额").cents()
        val refundRow="退款" in label || item.startsWith("退款-") || (dir!="支出" && "退款" in status)
        val kind=when {
            refundRow && ("转账" in label || "红包" in label) -> if("转账" in label) "转账" else "红包"
            refundRow -> REFUND
            else -> kindOf(label,dir=="收入")
        }
        if(time==null || time !in 1..4102444800000L || money==null || status.isBlank() ||
            !Regex("成功|已支付|已收钱|已到账|已转账|已存入|已收款|已领取|已转入|已完成|退款|已退|已扣款|对方已收").containsMatchIn(status)
            || (kind==OUT && dir!="支出")){bad++;return@mapNotNull null}
        val order=orderId(col("交易订单号","交易单号","交易号","订单号"))
        val original=orderId(col("原交易单号","原交易订单号","原订单号","原交易号")).ifBlank {
            if(kind==REFUND && '_' in order) orderId(order.substringBefore('_')) else ""
        }
        val bill=Bill(money,time,platform,col("交易对方").ifBlank { UNKNOWN },item,
            safeMethod(col("支付方式","收/付款方式","付款方式")),kind,order,original,setOf(FILE),
            note=if(kind==OUT && ("退款" in status || "已退" in status)) "原单显示退款，请核对退款流水" else "")
        val key=digest(listOf(platform,kind,order,time,money,bill.merchant,item,status).joinToString("|"))
        val serial=counts.getOrDefault(key,0)
        counts[key]=serial+1
        Entry(bill,"file-$key-$serial")
    }
    return Statement(entries,bad,skip,platform)
}
