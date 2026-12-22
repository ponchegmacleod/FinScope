package dev.finscope.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.finscope.*
import dev.finscope.core.*
import dev.finscope.data.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*


import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect

@Composable fun Trace(points: List<Datum>,description: String,modifier: Modifier=Modifier,
                      color: Color=c.mint,fill: Boolean=true,selected: Long?=null,zero: Boolean=false,
                      second: List<Datum> = emptyList(),onDay: ((Long)->Unit)?=null) {
    val p=c
    val vals=remember(points,second,zero) { (points+second).mapNotNull { it.value } + if(zero) listOf(0L) else emptyList() }
    if (vals.isEmpty() || points.isEmpty()) {
        Box(modifier,contentAlignment=Alignment.Center) { Hint("Нет значений для графика") }
        return
    }
    val max=vals.max()
    val min=vals.min()
    val act by rememberUpdatedState(onDay)
    Canvas(modifier.fillMaxWidth().semantics { contentDescription=description }.pointerInput(points) {
        detectTapGestures { point ->
            val idx=((point.x/size.width).coerceIn(0f,1f)*(points.size-1)).roundToInt()
            act?.invoke(points[idx].day)
        }
    }) {
        val width=size.width-14.dp.toPx()
        val h=size.height-20.dp.toPx()
        fun x(i: Int)=7.dp.toPx()+width*i/max(1,points.lastIndex)
        fun y(value: Long)=10.dp.toPx()+if(max==min) h/2 else h*(max-value).toFloat()/(max-min).toFloat()
        if(zero && min<0L && max>0L) drawLine(p.red.copy(alpha=0.6f),Offset(0f,y(0)),Offset(size.width,y(0)),1.dp.toPx(),
            pathEffect=PathEffect.dashPathEffect(floatArrayOf(8f,8f)))
        fun paint(series: List<Datum>,tone: Color,shaded: Boolean) {
            var start=0
            while (start<series.size) {
                if(series[start].value==null) { start++; continue }
                var end=start
                val path=Path()
                path.moveTo(x(start),y(series[start].value!!))
                while(end+1<series.size && series[end+1].value!=null) {
                    end++
                    val high=y(series[end].value!!)
                    val last=y(series[end-1].value!!)
                    val mid=(x(end-1)+x(end))*0.5f
                    if (series.size<=46) path.cubicTo(mid,last,mid,high,x(end),high)
                    else path.lineTo(x(end),high)
                }
                if(shaded) {
                    val area=Path().apply { addPath(path); lineTo(x(end),size.height); lineTo(x(start),size.height); close() }
                    drawPath(area,Brush.verticalGradient(listOf(tone.copy(alpha=0.25f),tone.copy(alpha=0.01f))))
                }
                drawPath(path,tone,style=Stroke(width=2.3.dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
                if (start==end) drawCircle(tone,3.dp.toPx(),Offset(x(end),y(series[end].value!!)))
                start=end+1
            }
        }
        if(second.isNotEmpty()) paint(second,p.red,false)
        paint(points,color,fill)
        val index=if (selected==null) points.lastIndex else points.indexOfFirst { it.day==selected }
        points.getOrNull(index)?.value?.let { v ->
            val hit=Offset(x(index),y(v))
            if(selected!=null) drawLine(p.quiet.copy(alpha=0.55f),Offset(hit.x,0f),Offset(hit.x,size.height),1.dp.toPx())
            drawCircle(color.copy(alpha=0.18f),7.dp.toPx(),hit)
            drawCircle(color,3.8.dp.toPx(),hit)
        }
    }
}

@Composable fun SplitBar(ratio: Float,tone: Color,modifier: Modifier=Modifier) {
    val width by animateFloatAsState(ratio.coerceIn(0f,1f),tween(360),label="Доля")
    Box(modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(c.line)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(width).clip(CircleShape).background(tone))
    }
}
@Composable fun Ring(stats: PeriodStats,selected: String?,pick: (String)->Unit) {
    val b=book
    val parts=stats.categories.filter { it.amount>0L }
    val sum=parts.sumOf { it.amount }.coerceAtLeast(1)
    val arcs=parts.map { it.amount.toFloat()/sum.toFloat()*360f }
    val colors=parts.map { tone(b.data.category(it.id).color) }
    val p=c
    val current by rememberUpdatedState(pick)
    val focused=parts.find { it.id==selected }
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
        Canvas(Modifier.size(205.dp).semantics { contentDescription="Доли расходов по категориям" }
            .pointerInput(parts) {
                detectTapGestures { pos ->
                    var angle=(atan2(pos.y-size.height/2,pos.x-size.width/2)*180f/PI.toFloat()+450f)%360f
                    for ((i,sweep) in arcs.withIndex()) {
                        if(angle<=sweep) { current(parts[i].id); break }
                        angle-=sweep
                    }
                }
            }) {
            val off=Offset(15.dp.toPx(),15.dp.toPx())
            val s=Size(size.width-2*off.x,size.height-2*off.y)
            val stroke=20.dp.toPx()
            var start=-90f
            if (arcs.isEmpty()) drawArc(p.raised,0f,360f,false,off,s,style=Stroke(stroke))
            for ((i,arc) in arcs.withIndex()) {
                val gap=if(arcs.size<2) 0f else minOf(arc*0.1f,2.1f)
                val chosen=parts[i].id==selected
                drawArc(colors[i].copy(alpha=if(selected==null || chosen) 1f else 0.48f),start+gap/2,arc-gap,false,off,s,
                    style=Stroke(if(chosen) 27.dp.toPx() else stroke))
                start+=arc
            }
        }
        Column(Modifier.width(136.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            Txt(focused?.let { b.data.category(it.id).name } ?: "Расходы",size=13,color=c.quiet,align=TextAlign.Center,lines=2)
            Gap(3)
            Figure(b.money(focused?.amount ?: stats.spent),size=19,min=12)
            if (focused!=null && !b.hidden) { Gap(3); Hint("${focused.amount.portion(100,sum)}%") }
        }
    }
}

@Composable fun MonthBars(months: List<PeriodStats>,active: YearMonth,select: (YearMonth)->Unit) {
    val maximum=months.maxOfOrNull { maxOf(it.income,it.spent) }?.coerceAtLeast(1L) ?: 1L
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(3.dp)) {
        for (m in months) {
            val ym=m.from.month()
            val enabled=ym==active
            Column(Modifier.weight(1f).clip(smallShape).background(if(enabled) c.raised else Color.Transparent)
                .clickable { select(ym) }.padding(vertical=9.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                Row(Modifier.height(110.dp),verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                    for((v,color) in listOf(m.income to c.green,m.spent to c.red)) {
                        val h=(v.toFloat()/maximum.toFloat()).coerceIn(0.008f,1f)
                        Box(Modifier.width(9.dp).fillMaxHeight(h).background(color.copy(alpha=if(enabled) 1f else 0.72f),
                            RoundedCornerShape(topStart=5.dp,topEnd=5.dp)))
                    }
                }
                Gap(8)
                Txt(ym.label(false).take(4),size=12,color=if(enabled) c.ink else c.quiet,weight=FontWeight.Medium)
            }
        }
    }
}
@Composable fun Heatmap(month: YearMonth,stats: PeriodStats,today: Long,select: (Long)->Unit) {
    val first=month.atDay(1).dayOfWeek.value-1
    val n=month.lengthOfMonth()
    val maximum=stats.days.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    Row(Modifier.fillMaxWidth()) { listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEach {
        Txt(it,Modifier.weight(1f),12,c.quiet,align=TextAlign.Center)
    } }
    Gap(6)
    repeat((first+n+6)/7) { w ->
        Row(Modifier.fillMaxWidth()) {
            for (i in 0..6) {
                val d=w*7+i-first+1
                val day=month.first()+d-1
                val v=stats.days[day] ?: 0L
                val ratio=sqrt(v.coerceAtLeast(0L).toFloat()/maximum)
                val tint=if(v>0L) c.red.copy(alpha=0.09f+0.74f*ratio) else c.raised
                val valid=d in 1..n
                Box(Modifier.weight(1f).aspectRatio(1f).padding(2.dp).clip(RoundedCornerShape(9.dp))
                    .background(if(valid) tint else Color.Transparent)
                    .then(if(valid && day==today) Modifier.border(1.dp,c.mint,RoundedCornerShape(9.dp)) else Modifier)
                    .clickable(enabled=valid && day<=today) { select(day) },contentAlignment=Alignment.Center) {
                    if(valid) Txt(d.toString(),size=13,color=when {
                        day>today -> c.quiet.copy(alpha=0.55f)
                        ratio>0.72f -> if(c.dark) Color(0xFF211019) else Color.White
                        else -> c.ink
                    })
                }
            }
        }
    }
}
