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


import dev.finscope.labkit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable fun InspectorDetail(detail: Detail) {
    val b=book
    val ui=nav
    val p=detail.plan
    val f=b.forecast
    val trail by produceState<AuditTrail?>(null,b,detail) {
        value=withContext(Dispatchers.Default) {
            trace(f,detail.range,detail.ids,detail.accountId,detail.balance,p,detail.payments,
                detail.seriesId,detail.items,detail.categoryId)
        }
    }
    Sheet("Инспектор") {
        Tag(detail.name,color=c.amber); Gap()
        Figure(detail.result,size=27,color=c.mint)
        Gap()
        Txt(detail.formula,weight=FontWeight.Medium)
        if(detail.note.isNotBlank()) { Gap(6); Hint(detail.note) }
        Gap()
        detail.range?.let { Metric("Период","${it.first.formatted()} – ${it.last.formatted()}") }
        detail.confidence?.let { Metric("Уверенность","$it%") }
        detail.lines.forEach { (k,v) -> Metric(k,v) }
        if(p!=null) PlanTrace(p)
        val audit=trail
        if(audit==null) { Gap(); LinearProgressIndicator(Modifier.fillMaxWidth(),color=c.mint); return@Sheet }
        if(audit.bases.isNotEmpty()) BalanceTrace(audit,p!=null)
        val scheduled=detail.payments ?: p?.usedPayments
        if(scheduled!=null) DueTrace(scheduled,p?.withIncome)
        if(audit.matches.isNotEmpty()) {
            Gap(); Hair(); Gap()
            Head("Регулярные платежи")
            Hint("Нажмите на серию, чтобы сравнить связанные операции.")
            var index by remember(audit) { mutableIntStateOf(0) }
            audit.matches.drop(index*6).take(6).forEach { s ->
                val payment=s.payment
                ItemRow(payment.name,subtitle="${payment.cadence.title} · ${payment.confidence}% · ${s.history.size} опер.\n${payment.reason}",
                    icon=Icons.Outlined.Autorenew,value=b.money(payment.amount,payment.currency),chevron=true) {
                    ui.show { PaymentInfo(payment.id,null) }
                }
            }
            if(audit.matches.size>6) Pager(index,audit.matches.size,6) { index=it }
        }
        if(audit.included.isNotEmpty() || audit.excluded.isNotEmpty()) AuditList(audit,detail)
        else if(detail.lines.isEmpty() && scheduled==null) Hint("В этом расчёте нет движений по счетам.")
    }
}

@Composable private fun PlanTrace(p: SpendingPlan) {
    val b=book
    val rows=p.calendar
    val binding=remember(p) { rows.minByOrNull { (it.afterReserve/(it.day-b.today+1)).coerceAtLeast(0) } }
    Gap(); Hair(); Gap()
    Head("Расчёт по дням")
    Hint("${b.today.formatted()} – ${p.endDay.formatted()} · ${p.days} дн.")
    Metric("Доступные счета",b.money(p.available))
    if(p.purchase>0) Metric("Покупка",b.money(-p.purchase))
    Metric("Обязательные",b.money(-p.required))
    Metric("Вероятные",b.money(-p.probable))
    Metric("Повседневные",b.money(-p.necessary),note="${b.money(p.dailyNecessary)} × ${p.days}")
    Metric("Резерв",b.money(-p.reserve))
    Metric(if(p.withIncome) "Доход по сценарию" else "Исключённый доход",b.money(p.expectedIncome))
    Hair()
    Metric("Свободно к концу",b.money(p.free),emphasis=true)
    Metric("Без вероятных платежей",b.money(p.freeConfirmed))
    Gap(6)
    Hint("Дневной бюджет ограничен минимальным значением за весь период. Для каждой даты делим остаток после резерва на число прошедших дней, включая сегодня. Округляем вниз, минимум 0.")
    if(binding!=null) {
        Gap()
        Hint("Ограничение ${binding.day.formatted()}")
        Txt("${b.money(binding.afterReserve)} ÷ ${binding.day-b.today+1} → ${b.money(p.daily)}",weight=FontWeight.Medium)
    }
    Metric("Только подтверждённые в день",b.money(p.dailyConfirmed))
    Metric("На ближайшую неделю",b.money(p.weekly),note="Лимит × ${minOf(7,p.days)} дн.")
    if(p.incomplete) Hint("Неполные входные данные · ${p.missing}",color=c.amber)
    if(p.stale) Hint("Есть счета без свежих остатков.",color=c.amber)
    if(p.shortfalls.isNotEmpty()) {
        Gap()
        Hint("Недостаток на отдельном счёте не вычитается второй раз.")
        p.shortfalls.take(5).forEach { Metric(it.account.name,b.money(it.missing,it.account.currency),note=it.due.day.formatted(),tint=c.red) }
    }
}

@Composable private fun BalanceTrace(audit: AuditTrail,available: Boolean) {
    val b=book
    Gap(); Hair(); Gap()
    Head("Остатки и переоценка")
    Hint("Валюта итогов · ${b.code}. Остатки переводятся на ${b.today.formatted()}, расходы и поступления на дату операции.")
    b.analysis.portfolio.accounts.filter { it.account.id in audit.bases }.forEach { row ->
        val account=row.account
        val code=account.currency
        val base=audit.bases.getValue(account.id)
        val anchor=base.day
        val reason=when { anchor==null -> "Начальный остаток"; base.notice -> "Уведомление"; else -> "Остаток по выписке" }
        Gap()
        Txt(account.name,weight=FontWeight.Bold)
        if(available && !account.included) { Hint("Счёт исключён из бюджета",color=c.amber); return@forEach }
        Metric(reason,b.money(base.amount,code),note=anchor?.formatted())
        Metric("Движение после",b.money(row.balance-base.amount,code))
        Metric("Остаток",b.money(row.balance,code))
        if(code!=b.code) {
            RateHint(code,b.code,b.today)
            Metric("В итогах",b.money(row.equivalent),tint=if(row.equivalent==null) c.amber else c.mint)
        }
    }
}

@Composable private fun RateHint(from: String,to: String,day: Long) {
    if(from==to || book.hidden) return
    val q=book.analysis.rates.rate(from,to,day)
    if(q==null) Hint("${from} → $to · курса нет",color=c.amber)
    else Hint("${q.path} × ${q.shortPrice()} · ${q.day.formatted()} · ${q.source}")
}

@Composable private fun DueTrace(events: List<Due>,includeIncome: Boolean?) {
    val b=book
    val ui=nav
    var index by remember(events) { mutableIntStateOf(0) }
    Gap(); Hair(); Gap()
    Head("Платежи по датам")
    if(events.isEmpty()) Hint("На выбранный период ничего не запланировано.")
    events.drop(index*8).take(8).forEach { d ->
        val payment=d.payment
        val note=when {
            d.paid -> "Уже оплачен"
            d.income && includeIncome==false -> "Доход вне расчёта"
            d.equivalent==null -> "Нет курса"
            else -> payment.level.single()
        }
        ItemRow(payment.name,subtitle="${d.day.formatted()} · $note\nУверенность ${payment.confidence}%",value=b.money(d.equivalent),chevron=true) {
            ui.show { PaymentInfo(payment.id,d.day) }
        }
        if(payment.currency!=b.code) {
            Hint(b.money(payment.amount,payment.currency))
            RateHint(payment.currency,b.code,b.today)
        }
    }
    if(events.size>8) Pager(index,events.size,8) { index=it }
}

@Composable private fun AuditList(audit: AuditTrail,detail: Detail) {
    val b=book
    val a=b.analysis
    val ui=nav
    var excluded by remember(audit) { mutableStateOf(false) }
    val lines=if(excluded) audit.excluded else audit.included
    val balances=detail.balance || detail.plan!=null
    var page by remember(audit,excluded) { mutableIntStateOf(0) }
    Gap(); Hair(); Gap()
    Head(if(balances) "Операции в остатках" else "Операции"); Gap(9)
    Chips(listOf(false,true),excluded,{ if(it) "Вне · ${audit.excluded.size}" else "В расчёте · ${audit.included.size}" }) { excluded=it }
    Gap(8)
    if(lines.isEmpty()) { Hint(if(excluded) "Исключений нет." else "Операций нет."); return }
    if(excluded) {
        val reasons=remember(lines) { lines.groupingBy { it.excluded }.eachCount() }
        reasons.forEach { (why,n) -> Metric(why.orEmpty(),n.toString()) }
    }
    if(detail.items==null) Link("Открыть выборку в истории") {
        ui.history(Filter(ids=lines.mapTo(hashSetOf()) { it.movement.id },title=detail.name))
    }
    lines.drop(page*8).take(8).forEach { line ->
        val t=line.movement
        val hasPrice=t.useOriginalPrice()
        val movement=a.rates.movement(t)
        val quotedCode=if(hasPrice) t.originalCurrency else t.currency
        val target=if(balances) t.currency else b.code
        val source=if(hasPrice) t.originalAmount else t.amount
        val value=if(balances) movement else a.rates.value(t,b.code)
        Hair()
        val open:(()->Unit)?=if(detail.items!=null) null else ({ ui.show { TxInfo(t.id) } })
        ItemRow(t.merchant,subtitle="${t.day.formatted()} · ${t.kind.title}",value=b.money(source,quotedCode),chevron=open!=null,onClick=open)
        line.excluded?.let { Hint(it,color=c.amber) }
        if(t.pending) Hint("Уведомление до сверки",color=c.amber)
        if(t.approximate) Hint("Сумма расчётная",color=c.amber)
        if(t.originalAmount!=null && t.originalCurrency!=t.currency && !hasPrice) {
            Hint("Валюта покупки · ${b.money(t.originalAmount,t.originalCurrency)}")
            if(t.rate!=null && !b.hidden) Hint("${t.rateSource.orEmpty()} · ${t.rate} ${t.currency}")
        }
        if(quotedCode!=target) RateHint(quotedCode,target,t.day)
        val category=detail.categoryId
        if(category!=null && line.excluded==null && a.splits.containsKey(t.id)) {
            a.categoryParts(t).filter { it.first==category || a.category(it.first).parentId==category }.forEach {
                Hint("${a.category(it.first).name} · ${b.money(it.second)}")
            }
        }
        if(quotedCode!=target && line.excluded==null) Hint("Эквивалент · ${b.money(value,target)}",color=c.mint)
        Gap(8)
    }
    if(lines.size>8) Pager(page,lines.size,8) { page=it }
}
