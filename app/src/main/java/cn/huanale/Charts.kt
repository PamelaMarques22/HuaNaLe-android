package cn.huanale

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import java.time.*

@Composable fun Hero(rows:List<Bill>,budget:Long,today:LocalDate,budgetClick:()->Unit) {
    val sum=rows.sumOf {it.net}
    val spent=rows.filter {it.time.local().toLocalDate()==today}.sumOf { it.net }
    val left=budget-sum
    val days=today.lengthOfMonth()-today.dayOfMonth+1
    val ratio=if(budget>0L)(sum.toFloat()/budget).coerceIn(0f,1f) else 0f
    val progress by animateFloatAsState(ratio,tween(650),label="预算进度")
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(
        Brush.linearGradient(listOf(forest,Color(0xff195348),Color(0xff153b36)))).clickable(onClick=budgetClick)){
        Canvas(Modifier.matchParentSize()){
            val center=Offset(size.width*.91f,size.height*.09f)
            repeat(9){i-> drawCircle(lime.copy(alpha=.12f),size.width*(.09f+i*.029f),center,style=Stroke(1.dp.toPx())) }
            drawCircle(peach,5.dp.toPx(),Offset(size.width*.77f,size.height*.17f))
        }
        Column(Modifier.padding(22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text("今日净消费   /   ${today.monthValue} 月 ${today.dayOfMonth} 日",color=lime,fontSize=14.sp)
            Text("¥ "+spent.display(),color=Color.White,fontSize=if(spent.display().length>9)30.sp else 43.sp,
                fontWeight=FontWeight.Bold,letterSpacing=(-1).sp)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text("本月净消费  "+sum.moneyText(),color=Color.White,fontSize=14.sp)
                Text(if(budget==0L)"设置预算 ›" else "预算 ${budget.moneyText()}",color=lime,fontSize=13.sp)
            }
            Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(Color.White.copy(alpha=.18f))){
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(if(left<0)peach else lime,CircleShape))
            }
            Row {
                listOf("剩余预算" to left,"每天还能花" to (left.coerceAtLeast(0)/days)).forEach { (k,v)->
                    Column(Modifier.weight(1f)){
                        Text(k,color=Color(0xffbbd3c7),fontSize=13.sp)
                        Text(if(budget==0L)"—" else v.moneyText(),color=if(v<0 && budget>0L)peach else Color.White,
                            fontWeight=FontWeight.SemiBold,fontSize=20.sp)
                    }
                }
            }
        }
    }
}
@Composable fun Overview(all:List<Bill>,today:LocalDate){
    Panel {
        Heading("消费概览")
        val starts=listOf(today,today.minusDays(today.dayOfWeek.value-1L),today.withDayOfMonth(1),today.withDayOfYear(1))
        listOf("今日","本周","本月","今年").forEachIndexed {i,k->
            val lo=starts[i].atStartOfDay().ms()
            val hi=today.plusDays(1).atStartOfDay().ms()
            Fact(k,all.sumOf { if(it.time in lo until hi) it.net else 0L }.moneyText())
        }
    }
}
@Composable fun MonthChart(month:YearMonth,rows:List<Bill>,selected:Int,move:(Long)->Unit,pick:(Int)->Unit){
    val daily=rows.groupBy {it.time.local().dayOfMonth}
    val net=(1..month.lengthOfMonth()).map { d->daily[d].orEmpty().sumOf { it.net } }
    val max=(net.maxOrNull()?:0).coerceAtLeast(1)
    val min=(net.minOrNull()?:0).coerceAtMost(0)
    val ink=colors.primary
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically){
            IconButton(onClick={move(-1)}){Text("‹",fontSize=26.sp)}
            Spacer(Modifier.weight(1f));Heading("${month.year} 年 ${month.monthValue} 月")
            Spacer(Modifier.weight(1f));IconButton(onClick={move(1)},enabled=month<YearMonth.now()){Text("›",fontSize=26.sp)}
        }
        Fact("净消费",net.sum().moneyText())
        Hint("每日趋势  ·  峰值 ${(net.maxOrNull()?:0L).moneyText()}")
        if(rows.isEmpty()) Hint("该月暂无流水") else Canvas(Modifier.fillMaxWidth().height(124.dp).padding(vertical=6.dp)){
            val step=size.width/net.size
            fun y(v:Long)=size.height*((max-v).toDouble()/(max.toDouble()-min)).toFloat()
            drawLine(ink.copy(.22f),Offset(0f,y(0)),Offset(size.width,y(0)),1.dp.toPx())
            net.forEachIndexed { i,v ->
                val x=step*(i+.5f)
                if(v!=0L) drawLine(if(v<0L) Color(0xffd38147) else ink,Offset(x,y(0)),Offset(x,y(v)),step*.55f,StrokeCap.Round)
            }
        }
        HorizontalDivider(color=colors.surfaceVariant)
        Hint("消费日历  ·  点击日期查看明细，橙色表示净退款")
        Row { "一二三四五六日".forEach { Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Hint(it.toString())} } }
        val offset=month.atDay(1).dayOfWeek.value-1
        repeat((offset+net.size+6)/7){r->
            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                repeat(7){c->
                    val d=r*7+c-offset+1
                    val mod=Modifier.weight(1f).height(34.dp)
                    if(d !in 1..net.size) Spacer(mod) else {
                        val v=net[d-1]
                        val shade=when {
                            v<0 -> peach
                            v==0L -> colors.surfaceVariant
                            else -> lerp(Color(0xffcdefcd),Color(0xff187457),kotlin.math.sqrt(v.toFloat()/max))
                        }
                        val shape=RoundedCornerShape(9.dp)
                        Box(mod.clip(shape).background(shade).then(if(d==selected)Modifier.border(2.dp,ink,shape) else Modifier)
                            .clickable {pick(d)},contentAlignment=Alignment.Center){
                            Text("$d",color=if(shade.luminance()<.32)Color.White else forest,fontSize=13.sp)
                        }
                    }
                }
            }
        }
    }
}
@Composable fun Ranking(title:String,groups:Map<String,List<Bill>>){
    Panel {
        Heading(title)
        Hint("按消费原额排序 · 不含退款和转账")
        val list=groups.mapValues { e->e.value.sumOf {it.money} }.toList().sortedByDescending {it.second}.take(8)
        if(list.isEmpty())Hint("暂无消费")
        list.forEachIndexed {i,(name,amount)->
            Row {Text("${i+1}    $name",Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis);Text(amount.moneyText(),fontWeight=FontWeight.SemiBold)}
            Box(Modifier.fillMaxWidth().height(6.dp).background(colors.surfaceVariant,CircleShape)){
                Box(Modifier.fillMaxHeight().fillMaxWidth(amount.toFloat()/list.first().second).background(colors.primary,CircleShape))
            }
        }
    }
}
