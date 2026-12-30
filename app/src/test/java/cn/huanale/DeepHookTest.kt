package cn.huanale

import android.content.ContentValues
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class DeepHookTest {
    private val at=parseDate("2026-03-01 12:00:00")!!
    private val secret="城南秘密茶铺"
    private val amount="12.34"

    private fun values(
        talker:String="gh_3dfda90e39d6",
        isSend:Int=0,
        content:String?=payXml(),
        msgSvrId:String?="wx-msg-1",
        createTime:Long?=at
    )=ContentValues().apply {
        put("talker",talker)
        put("isSend",isSend)
        if(content!=null) put("content",content)
        if(msgSvrId!=null) put("msgSvrId",msgSvrId)
        if(createTime!=null) put("createTime",createTime)
    }

    private fun payXml(
        title:String="微信支付",
        des:String="支付成功\n商户名称 $secret\n支付金额 ${amount}元\n支付方式 零钱\n交易单号 WXORDER01"
    )="""<msg><appmsg><title><![CDATA[$title]]></title><des><![CDATA[$des]]></des></appmsg></msg>"""

    @Test fun unrecognizedLogOmitsMerchantAmountAndPayload(){
        val raw="微信支付\n商户名称：$secret\n支付成功 $amount 元\n卡号尾号 1234\n"+("隐私正文".repeat(80))
        val line=unrecognizedPaymentLog(raw)
        assertEquals("花哪了 未识别: 长度=${raw.length} 含金额标记=true",line)
        assertFalse(line.contains(secret))
        assertFalse(line.contains(amount))
        assertFalse(line.contains("1234"))
        assertFalse(line.contains("隐私正文"))
        assertFalse(line.contains("商户名称"))
        assertTrue(line.length<80)
        val noAmount=unrecognizedPaymentLog("普通聊天 $secret")
        assertEquals("花哪了 未识别: 长度=${("普通聊天 $secret").length} 含金额标记=false",noAmount)
        assertFalse(noAmount.contains(secret))
    }

    @Test fun hookFailureLogOmitsExceptionMessage(){
        val error=IllegalStateException("insert failed for $secret $amount 元 payload=$secret")
        val line=safeHookFailureLog(error)
        assertEquals("花哪了 Hook 处理失败: java.lang.IllegalStateException",line)
        assertFalse(line.contains(secret))
        assertFalse(line.contains(amount))
        assertFalse(line.contains("payload"))
    }

    @Test fun wechatAcceptsIncomingPayAndCollectionAssistant(){
        val pay=wechatDeepPayload("message",values())!!
        assertTrue(pay.first.contains("微信支付"))
        assertTrue(pay.first.contains("商户名称：$secret"))
        assertEquals("wx-msg-1",pay.second)
        assertEquals(at,pay.third)
        val bill=parsePayment(pay.first,WX,MODULE,pay.third)!!
        assertEquals(1234L,bill.money)
        assertEquals(secret,bill.merchant)
        assertEquals("WXORDER01",bill.order)

        val collect=wechatDeepPayload("message",values(talker="gh_f0a92aa7146c",
            content=payXml(title="微信收款助手",des="微信支付收款 8.00元\n收款方 路边摊")))!!
        val income=parsePayment(collect.first,WX,MODULE,collect.third)!!
        assertEquals(IN,income.kind)
        assertEquals(800L,income.money)
    }

    @Test fun wechatRejectsOtherTablesTalkersOutgoingAndEmpty(){
        assertNull(wechatDeepPayload("rcontact",values()))
        assertNull(wechatDeepPayload("message",null))
        assertNull(wechatDeepPayload("message",values(talker="wxid_friend")))
        assertNull(wechatDeepPayload("message",values(isSend=1)))
        assertNull(wechatDeepPayload("message",values(content=null)))
        val chat=wechatDeepPayload("message",values(content=payXml(title="普通联系人",des="今晚吃饭吗")))!!
        assertNull(parsePayment(chat.first,WX,MODULE,chat.third))
        val failed=wechatDeepPayload("message",values(content=payXml(des="支付失败\n商户名称 $secret\n支付金额 ${amount}元")))!!
        assertNull(parsePayment(failed.first,WX,MODULE,failed.third))
    }

    @Test fun wechatFallsBackToCreateTimeWhenMessageIdMissing(){
        val payload=wechatDeepPayload("message",values(msgSvrId=null,createTime=at))!!
        assertEquals(at.toString(),payload.second)
        val noTime=wechatDeepPayload("message",values(createTime=null))!!
        assertTrue(noTime.third>0)
    }

    @Test fun wechatInsertsMissingFieldColons(){
        val xml=payXml(des="支付成功\n收款方 $secret\n支付方式零钱\n交易单号WXORDER02\n支付金额 9.50元")
        val text=wechatDeepPayload("message",values(content=xml))!!.first
        assertTrue(text.contains("收款方：$secret"))
        assertTrue(text.contains("支付方式：零钱"))
        assertTrue(text.contains("交易单号：WXORDER02"))
        val bill=parsePayment(text,WX,MODULE,at)!!
        assertEquals(950L,bill.money)
        assertEquals(secret,bill.merchant)
    }

    @Test fun alipayFlattensTitleContentAndMoney(){
        val item=JSONObject()
            .put("title","支付成功")
            .put("content","你已在${secret}付款")
            .put("money","${amount}元")
            .toString()
        val events=alipayDeepEvents(item)
        assertEquals(1,events.size)
        val text=events.single().first
        assertTrue(text.contains("支付成功：你已在${secret}付款"))
        assertTrue(text.contains("交易金额：${amount}元"))
        assertEquals(digest(item),events.single().second)
        val bill=parsePayment(text,ALI,MODULE,at)!!
        assertEquals(1234L,bill.money)
        assertEquals(secret,bill.merchant)
    }

    @Test fun alipayReadsNestedJsonAndSkipsItemsWithoutAmount(){
        val nested=JSONObject()
            .put("templateName","支付通知")
            .put("content",JSONObject().put("title","付款成功").put("content","已支付").put("money","3.20元").toString())
            .toString()
        val chat=JSONObject().put("title","朋友").put("content","晚上一起吃饭").toString()
        val array=JSONArray().put(chat).put(nested).toString()
        val events=alipayDeepEvents(array)
        assertEquals(1,events.size)
        assertTrue(events.single().first.contains("交易金额：3.20元") || events.single().first.contains("3.20元"))
        val bill=parsePayment(events.single().first,ALI,MODULE,at)!!
        assertEquals(320L,bill.money)

        val plain=alipayDeepEvents("支付成功 ¥6.00")
        assertEquals(1,plain.size)
        assertTrue(plain.single().first.contains("支付成功 ¥6.00"))
        assertTrue(alipayDeepEvents("""{"title":"通知","content":"无金额"}""").isEmpty())
    }

    @Test fun flattenStopsAtDepthLimitAndKeepsPlainLines(){
        val out=StringBuilder()
        var nested:Any="leaf-secret-$secret"
        repeat(12){ nested=JSONObject().put("content",nested) }
        flatten(nested,out,0)
        assertFalse(out.toString().contains(secret))
        val lines=StringBuilder()
        flatten("plain-line",lines,0)
        assertEquals("plain-line\n",lines.toString())
    }
}
