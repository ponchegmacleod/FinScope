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


@Composable fun BudgetsPage() {
    val b=book
    val ui=nav
    val l=b.data
    val a=b.analysis
    val stats=a.month
    ScrollPage("Бюджеты",currency=true,actions={
        ActionIcon(Icons.Outlined.Add,"Добавить лимит",color=c.mint,filled=true) { ui.show { BudgetEditor() } }
    }) {
        Head(b.today.month().label())
        if(l.budgets.isEmpty()) Blank("Лимиты по категориям","Задайте месячную сумму и порог предупреждения. В лимит родителя включаются подкатегории.",
            Icons.Outlined.Speed,"Создать бюджет") { ui.show { BudgetEditor() } }
        for (limit in l.budgets) {
            val cat=l.category(limit.categoryId)
            val amount=b.asOf(limit.limit,limit.currency)
            val spent=a.budgetSpent(limit)
            val limitInfo=b.conversionDetail("Лимит",limit.limit,limit.currency)
            val spentInfo=Detail(cat.name,"Сумма частей категории и её подкатегорий в текущем месяце после возвратов",b.money(spent),
                stats.from..stats.through,if(Edition.lab) stats.operations.filter { t ->
                    ((a.value(t) ?: 0L)<0 || t.kind==Kind.REFUND) &&
                        a.categoryParts(t).any { it.first==cat.id || a.category(it.first).parentId==cat.id }
                }.mapTo(hashSetOf()) { it.id } else null,categoryId=cat.id)
            val ratio=if(amount!=null && amount>0) spent.toFloat()/amount else 0f
            val color=when { ratio>1f -> c.red; ratio*100>=limit.warnAt -> c.amber; else -> tone(cat.color) }
            CardBox {
                ItemRow(cat.name,subtitle="Предупреждение при ${limit.warnAt}%",icon=iconOf(cat.icon),tint=tone(cat.color),chevron=true) {
                    ui.show { BudgetEditor(limit) }
                }
                Gap(8)
                if(!b.hidden && amount!=null) SplitBar(ratio,color)
                Gap(8)
                Metric("Потрачено",b.money(spent),tint=color,
                    detail=spentInfo) {
                    ui.history(Filter(categoryId=cat.id,start=stats.from,end=stats.through))
                }
                Metric("Лимит",b.money(amount),note=if(limit.currency!=b.code) b.money(limit.limit,limit.currency) else null,detail=limitInfo)
                if(amount!=null) Metric(if(spent>amount)"Перерасход" else "Осталось",b.money(abs(amount-spent)),emphasis=true,tint=color,
                    detail=spentInfo.copy(formula=if(spent>amount)"Расходы − лимит" else "Лимит − расходы",
                        lines=limitInfo.lines+listOf("Лимит" to b.money(amount),"Расходы" to b.money(spent))))
                else Link("Указать курс") { ui.go(Page.RATES) }
            }
        }
        if(l.budgets.isNotEmpty()) MainButton("Добавить лимит",Modifier.fillMaxWidth(),Icons.Outlined.Add) { ui.show { BudgetEditor() } }
        Hint("Расходы оцениваются по курсам на день операций. Лимит пересчитывается по текущему курсу. Бюджет не вычитается второй раз из доступных средств.")
        Link("Настроить уведомления") { ui.go(Page.NOTIFICATIONS) }
    }
}
@Composable private fun BudgetEditor(item: Budget?=null) {
    val b=book
    val ui=nav
    val model=vm
    val options=b.data.categories.filter { cat -> cat.id !in listOf("transfer","salary","income","refund") &&
        b.data.budgets.none { it.categoryId==cat.id && it.id!=item?.id } }
    var cat by remember { mutableStateOf(item?.categoryId ?: options.firstOrNull()?.id.orEmpty()) }
    var code by remember { mutableStateOf(item?.currency ?: b.code) }
    var amount by remember { mutableStateOf(item?.limit?.decimal(code).orEmpty()) }
    var percent by remember { mutableStateOf((item?.warnAt ?: 80).toString()) }
    val value=minor(amount,code)
    Sheet("Месячный лимит",privateSheet=b.hidden) {
        Select("Категория",options.map { it.id },cat,{ b.data.category(it).name }) { cat=it }
        Select("Валюта",isoCodes,code,{ it }) { code=it }
        AmountBox("Лимит",amount) { amount=it }
        FieldBox("Предупреждать при, %",percent,keyboard=KeyboardType.Number,limit=3) { percent=it.filter(Char::isDigit) }
        Gap(15)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=value!=null && value>0 && percent.toIntOrNull() in 1..100 && cat.isNotEmpty()) {
            val next=Budget(item?.id ?: uid(),cat,value!!,code,percent.toInt())
            model.edit(ui::close) { it.data.copy(budgets=it.data.budgets.put(next,Budget::id)) }
        }
        if(item!=null) Link("Удалить лимит",color=c.red) {
            ui.show { Confirm("Удалить лимит?","История операций не изменится.") { model.edit { info ->
                info.data.copy(budgets=info.data.budgets.filterNot { it.id==item.id })
            } } }
        }
    }
}

@Composable fun GoalsPage() {
    val b=book
    val ui=nav
    ScrollPage("Накопления",currency=true,actions={
        ActionIcon(Icons.Outlined.Add,"Создать цель",color=c.mint,filled=true) { ui.show { GoalEditor() } }
    }) {
        if(b.data.goals.isEmpty()) Blank("Копите на важное","Укажите сумму, срок и уже отложенные средства.",
            Icons.Outlined.Savings,"Создать цель") { ui.show { GoalEditor() } }
        for (g in b.data.goals) {
            val target=b.asOf(g.target,g.currency)
            val saved=b.asOf(g.saved,g.currency)
            val remain=(g.target-g.saved).coerceAtLeast(0)
            val due=g.deadline
            val goalInfo=b.conversionDetail(g.name,g.target,g.currency)
            val leftInfo=b.conversionDetail(g.name,remain,g.currency).copy(formula="Цель − накоплено с переводом в валюту итогов",
                lines=goalInfo.lines+listOf("Накоплено" to b.money(g.saved,g.currency),"Осталось" to b.money(remain,g.currency)))
            CardBox(tap={ ui.show { GoalEditor(g) } }) {
                ItemRow(g.name,subtitle=due?.let { "До ${it.dateLabel(true)}" },icon=Icons.Outlined.Flag,chevron=true)
                if(!b.hidden) { Gap(8);SplitBar(g.saved.toFloat()/g.target,c.mint);Gap(9) }
                Metric("Накоплено",b.money(saved),emphasis=true,tint=c.mint,detail=b.conversionDetail(g.name,g.saved,g.currency))
                Metric("Цель",b.money(target),detail=goalInfo)
                if (remain==0L) Tag("Готово") else {
                    Metric("Осталось",b.money(b.asOf(remain,g.currency)),detail=leftInfo)
                    if(due!=null && due>=b.today) {
                        val months=java.time.temporal.ChronoUnit.MONTHS.between(b.today.month(),due.month())+1
                        Metric("В месяц",b.money(b.asOf((remain+months-1)/months,g.currency)),
                            detail=leftInfo.copy(formula="Остаток делим на число месяцев, включая текущий. Округляем вверх в валюте цели.",
                                lines=leftInfo.lines+("Месяцы" to months.toString())))
                    }
                }
                Link("Обновить сумму") { ui.show { GoalEditor(g) } }
            }
        }
        Hint("Цели отслеживаются отдельно. Чтобы не потратить накопления, исключите сберегательный счёт из доступного бюджета или настройте резерв.")
        Link("Параметры бюджета") { ui.show { PlanSettings() } }
    }
}
@Composable private fun GoalEditor(item: SavingsGoal?=null) {
    val b=book
    val ui=nav
    val model=vm
    var title by remember { mutableStateOf(item?.name.orEmpty()) }
    var code by remember { mutableStateOf(item?.currency ?: b.code) }
    var total by remember { mutableStateOf(item?.target?.decimal(code).orEmpty()) }
    var stored by remember { mutableStateOf(item?.saved?.decimal(code) ?: "0") }
    var end by remember { mutableStateOf(item?.deadline) }
    val target=minor(total,code)
    val saved=minor(stored,code)
    Sheet("Цель накопления",privateSheet=b.hidden) {
        FieldBox("Название",title) { title=it }
        Select("Валюта",isoCodes,code,{ it }) { code=it }
        AmountBox("Целевая сумма",total) { total=it }
        AmountBox("Уже отложено",stored) { stored=it }
        Toggle("Указать срок",end!=null) { end=if(it) b.today+180 else null }
        end?.let { DateButton("Срок",it) { d -> end=d } }
        Gap(15)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=title.isNotBlank() && target!=null && target>0 && saved!=null && saved>=0) {
            val goal=SavingsGoal(item?.id ?: uid(),clean(title),target!!,saved!!,code,end)
            model.edit(ui::close) { it.data.copy(goals=it.data.goals.put(goal,SavingsGoal::id)) }
        }
        if(item!=null) Link("Удалить цель",color=c.red) {
            ui.show { Confirm("Удалить цель?",item.name) {
                model.edit { info -> info.data.copy(goals=info.data.goals.filterNot { it.id==item.id }) }
            } }
        }
    }
}
