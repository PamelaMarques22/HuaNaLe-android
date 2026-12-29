package cn.huanale

import org.junit.Assert.*
import org.junit.Test
import java.util.zip.*
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

class LedgerTest {
    private val t=parseDate("2026-01-31 23:59:55")!!
    private val b=Bill(1300,t,WX,"光明早餐",via=setOf(NOTICE))
    private fun parse(s:String)=parsePayment(s,WX,NOTICE,t)
    @Test fun money(){
        assertEquals(100005L,"¥1,000.05".cents())
        assertEquals(1L,"0.01元".cents())
        assertEquals("0.10",10L.display())
        listOf("0","1.005","1,2","NaN","1e5","").forEach {assertNull(it.cents())}
    }
    @Test fun actualAmount(){
        val x=parse("支付成功 原价25元 优惠3元 实付22.00元，商户：面馆，商品：面条，支付方式：零钱，订单号：X10001")!!
        assertEquals(2200L,x.money)
        assertEquals("面馆",x.merchant)
        assertEquals("面条",x.product)
        assertEquals("零钱",x.method)
        assertEquals("X10001",x.order)
        assertEquals("餐饮",x.category)
    }
    @Test fun rejectNoise(){
        for(s in listOf("支付失败 30元","即将扣款30元","未付款30元","支付成功 验证码123456 30元",
            "支付成功 应付30元 优惠5元","订单支付成功 优惠5元","支付成功 ¥3.456","支付成功 8元 9元",
            "退款申请成功 100元","已在候机厅等你 12元","普通聊天30元"))assertNull(s,parse(s))
    }
    @Test fun categories(){
        listOf("还款","提现","充值","转账","红包").forEach {
            val b=parse(it+(if(it=="红包")"发送" else "")+"成功 1.00元")!!
            assertEquals(it,b.kind)
            assertEquals(0L,b.net)
        }
        assertEquals(IN,parse("收款成功 8元")!!.kind)
        assertTrue(parse("自动续费成功 20元")!!.recurring)
    }
    @Test fun merchantAndTime(){
        val x=parse("您已向小吃店付款12.50元 2026-02-01 08:00:00")!!
        assertEquals("小吃店",x.merchant)
        assertEquals(2,x.time.local().monthValue)
    }
    @Test fun privateTitles(){
        assertFalse(allowedTitle(WECHAT,"张三"))
        assertFalse(allowedTitle("other.app","支付宝"))
        assertTrue(allowedTitle(WECHAT,"微信支付"))
    }
    @Test fun repeated(){
        assertFalse(reconcile(b.copy(time=t+2000),listOf(b)).merged)
        assertFalse(reconcile(b.copy(via=setOf(FILE),order="ABC01"),listOf(b.copy(order="ABC02"))).merged)
        assertFalse(reconcile(b.copy(via=setOf(MODULE),platform=ALI),listOf(b)).merged)
        assertFalse(reconcile(b.copy(via=setOf(MODULE),merchant="另一家"),listOf(b)).merged)
        assertFalse(reconcile(b.copy(via=setOf(FILE)),listOf(b,b.copy(time=t+5000))).merged)
    }
    @Test fun merge(){
        val x=reconcile(b.copy(via=setOf(MODULE)),listOf(b))
        assertTrue(x.merged)
        assertEquals(2,x.bill.via.size)
        assertFalse(reconcile(b.copy(via=setOf(MODULE)),listOf(x.bill)).merged)
    }
    @Test fun mismatch(){
        val x=reconcile(b.copy(money=99,via=setOf(FILE),order="12345"),listOf(b.copy(order="12345")))
        assertTrue(x.merged)
        assertEquals(99L,x.bill.money)
        assertTrue("不符" in x.bill.note)
    }
    @Test fun refunds(){
        val base=b.copy(order="AA123")
        val r=parse("退款成功 5元，原订单号：AA123")!!.copy(time=t+60000)
        assertEquals(REFUND,r.kind)
        assertEquals(-500L,r.net)
        assertEquals(2,r.time.local().monthValue)
        assertTrue(audit(listOf(base,r)).status[b.id]!!.startsWith("部分退款"))
        assertEquals("全额退款",audit(listOf(base,r,r.copy(money=800))).status[b.id])
        assertEquals("退款超额",audit(listOf(base,r.copy(money=2000))).status[b.id])
        assertTrue(audit(listOf(r)).warnings.containsKey(r.id))
    }
    @Test fun anomalies(){
        val rows=(0..6).map { b.copy(id="$it",time=t+it*1000,money=if(it==6)9999 else 1300) }
        val a=audit(rows)
        assertTrue(a.warnings["1"]!!.any {"重复" in it})
        assertTrue(a.warnings["6"]!!.any {"中位数" in it})
        assertEquals(2,audit(listOf(b,b.copy(id="2",time=t+28L*86400000))).subscriptions.size)
    }
    @Test fun csv(){
        val csv="""微信支付账单明细
交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号
2026-01-01 10:00:00,商户消费,店,"a,b",支出,¥18.12,零钱,支付成功,001234
2026-01-01 10:00:00,商户消费,店,b,支出,¥18.12,零钱,支付失败,001235
2026-01-01 10:00:00,商户消费,店,b,支出,¥18.12,零钱,异常,001236"""
        val f=statement(csv.toByteArray())
        assertEquals("a,b",f.entries.single().bill.product)
        assertEquals(1,f.skipped)
        assertEquals(1,f.rejected)
        assertEquals(f.entries.single().token,statement(csv.toByteArray()).entries.single().token)
    }
    @Test fun alipay(){
        val csv="""支付宝交易明细
交易时间,交易分类,交易对方,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号
2026/1/1 9:01:01,餐饮美食,小店,早餐,支出,2.80,余额,交易成功,1234567890123456789012345678"""
        val b=statement(csv.toByteArray(Charset.forName("GB18030"))).entries.single().bill
        assertEquals(ALI,b.platform)
        assertEquals(280L,b.money)
        assertEquals(28,b.order.length)
    }
    @Test fun xlsx(){
        val headers=listOf("交易时间","交易类型","交易对方","商品","收/支","金额(元)","支付方式","当前状态","交易单号")
        val data=ByteArrayOutputStream()
        ZipOutputStream(data).use {zip->
            fun put(path:String,s:String){zip.putNextEntry(ZipEntry(path));zip.write(s.toByteArray());zip.closeEntry()}
            put("xl/sharedStrings.xml","<sst>"+headers.joinToString(""){"<si><t>$it</t></si>"}+"</sst>")
            val h=headers.indices.joinToString(""){"<c t=\"s\"><v>$it</v></c>"}
            put("xl/worksheets/sheet1.xml","""<worksheet><sheetData><row>$h</row><row>
                <c r="A2"><v>46023.5</v></c><c r="B2" t="inlineStr"><is><t>商户消费</t></is></c>
                <c r="C2"><v>水果店</v></c><c r="E2"><v>支出</v></c><c r="F2"><v>24.5</v></c>
                <c r="H2"><v>支付成功</v></c></row></sheetData></worksheet>""")
        }
        val b=statement(data.toByteArray()).entries.single().bill
        assertEquals(2450L,b.money)
        assertEquals(12,b.time.local().hour)
        assertEquals("水果店",b.merchant)
    }
    @Test fun archive(){
        val pwd="long-test-password".toCharArray()
        val bytes=b.json().toString().toByteArray()
        val data=Vault.seal(bytes,pwd)
        assertArrayEquals(bytes,Vault.open(data,pwd))
        assertTrue(runCatching { Vault.open(data,"wrong key".toCharArray()) }.isFailure)
        data[35]=(data[35]+1).toByte()
        assertTrue(runCatching { Vault.open(data,pwd) }.isFailure)
    }
}
