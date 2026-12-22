package dev.finscope.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.*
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


import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable fun InspectorPanel() {
    val b=book
    val model=vm
    val ui=nav
    val a=b.analysis
    val f=b.forecast
    val last=remember(b.today) { b.today.month().minusMonths(1) }
    var month by remember(last) { mutableStateOf(last) }
    var report by remember(month,b) { mutableStateOf<Backtest?>(null) }
    val months=remember(b) {
        val first=b.data.transactions.minOfOrNull { it.day }?.month() ?: last
        generateSequence(last) { it.minusMonths(1) }.takeWhile { it>=first }.take(2400).toList()
    }
    val prior=b.previous
    val current=b.overview
    ScrollPage("Инспектор",currency=true,actions={
        ActionIcon(Icons.Outlined.Refresh,"Повторить анализ",color=c.amber) { model.analyse() }
    }) {
        CardBox {
            Head("Проверить расчёт"); Gap(6)
            Hint("Нажмите на итог в LAB. Откроются формула, входные данные, курсы и причины исключения операций.")
            Gap(10)
            Metric("Общий баланс",b.money(current.balance),detail=b.balanceDetail())
            Metric("Расходы",b.money(current.spent),detail=b.flowDetail(a.month,false))
            Metric("Доходы",b.money(current.income),detail=b.flowDetail(a.month,true))
            Metric("Можно сегодня",b.money(current.daily),emphasis=true,tint=c.mint,detail=b.planDetail())
            Metric("На будущий месяц",b.money(current.required),
                detail=Detail("Платежи","Неоплаченные обязательные и вероятные платежи следующего месяца",
                    payments=f.next.filter { !it.paid && it.payment.level in setOf(Level.REQUIRED,Level.PROBABLE) }))
            ItemRow("Активные серии",subtitle="Сумма, период и связанные операции",icon=Icons.Outlined.Autorenew,
                value="${f.active.size}",chevron=true) { ui.go(Page.PAYMENTS) }
        }
        Section("До и после")
        CardBox {
            if(prior!=null) {
                Hint("До последнего изменения → сейчас"); Gap()
                fun change(x: Long,y: Long)=b.money(x,prior.currency)+" → "+b.money(y)
                Metric("Операции","${prior.count} → ${current.count}")
                Metric("Баланс",change(prior.balance,current.balance))
                Metric("Доходы",change(prior.income,current.income))
                Metric("Расходы",change(prior.spent,current.spent))
                Metric("Платежи",change(prior.required,current.required))
                Metric("На день",change(prior.daily,current.daily))
                Metric("Серии","${prior.series} → ${current.series}")
                if(prior==current) Hint("Итоги совпадают.",color=c.mint)
            } else Hint("Измените данные или повторите анализ, чтобы сравнить итоги.")
            Gap()
            MainButton("Повторить анализ",Modifier.fillMaxWidth(),Icons.Outlined.Refresh,secondary=true) { model.analyse() }
        }
        Section("Проверка прогноза")
        CardBox {
            Head("Скрытый месяц",size=17); Gap(6)
            Hint("Алгоритм увидит историю и курсы только до начала выбранного месяца. Ручные серии и отметки об оплате отключены.")
            if(months.size<2) {
                Gap()
                Hint("Нужны данные до начала последнего завершённого месяца.",color=c.amber)
                Link("Сгенерировать историю") { ui.extra="generator" }
                return@CardBox
            }
            Gap()
            Select("Проверить месяц",months.dropLast(1),month,{ it.label() }) { month=it }
            Gap()
            MainButton("Сравнить с фактом",Modifier.fillMaxWidth(),Icons.AutoMirrored.Outlined.FactCheck) {
                val selected=month
                var finished: Backtest?=null
                model.action("Вычисляем прогноз",done={ if(month==selected) report=finished }) {
                    finished=evaluateHiddenMonth(b.data,selected)
                }
            }
            val result=report
            if(result!=null) {
                Gap()
                Metric("Прогноз",b.money(result.predicted))
                Metric("Факт",b.money(result.actual))
                Metric("Разница",b.money(result.actual-result.predicted))
                Metric("Совпадения","${result.hits} из ${result.expected}",emphasis=true)
                Metric("Пропущено",result.missed.toString())
                Metric("Лишние прогнозы",result.extra.toString())
                if(result.hits>0) {
                    Metric("Средняя ошибка даты","${result.dateError} дн.")
                    Metric("Сумма абсолютных ошибок",b.money(result.amountError))
                }
                if(result.missing>0) Hint("Нет курса · ${result.missing}. Суммы неполные.",color=c.amber)
                Gap()
                Hint("Факт включает повторяющиеся списания и типичные обязательные категории. Пара определяется по получателю, счёту и дате в пределах шести дней. Одно списание учитывается только в одной паре.")
                Gap(6)
                Link("Открыть операции месяца") { ui.history(Filter(start=month.first(),end=month.last(),title=month.label())) }
            }
        }
    }
}
