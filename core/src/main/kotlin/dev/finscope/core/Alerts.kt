package dev.finscope.core

enum class AlertKind(val title: String) {
    DUE("Напоминания о платежах"), NEAR("Приближение к лимиту"), OVER("Превышение бюджета"),
    LARGE("Необычные списания"), SUBS("Новые подписки"), RISK("Прогноз нехватки денег"),
    WEEK("Еженедельный отчёт"), MONTH("Итоги месяца"), STATEMENT("Обновление выписки")
}
fun UserSettings.enabled(kind: AlertKind)=kind.name in alerts.split(',')
data class LocalAlert(val id: String,val title: String,val text: String)

fun alerts(f: ForecastEngine): List<LocalAlert> = buildList {
    val a=f.analysis
    val code=a.code
    val s=a.state.settings
    val day=f.today
    val date=day.date()
    fun report(key: String,t: PeriodStats,title: String) {
        val content="Доход ${t.income.money(code)} · расход ${t.spent.money(code)}"
        if (t.operations.isNotEmpty())
            add(LocalAlert(key,title,if(t.missing>0) "$content · часть курсов недоступна" else content))
    }
    if(s.enabled(AlertKind.DUE)) for (d in f.upcoming) {
        if(d.income || d.day-day!=s.reminderDays.toLong()) continue
        val p=d.payment
        add(LocalAlert("bill/${d.id}","Платёж ${d.day.date()}","${p.name} · ${p.amount.money(p.currency)}"))
    }
    for (b in a.state.budgets) {
        val limit=a.rates.convert(b.limit,b.currency,code,day) ?: continue
        val expense=a.budgetSpent(b)
        val over=expense>limit
        if(over && s.enabled(AlertKind.OVER) || !over && expense>=limit.portion(b.warnAt.toLong(),100) && s.enabled(AlertKind.NEAR))
            add(LocalAlert("budget/${b.id}/${day.month()}/$over",if (over) "Лимит превышен" else "Лимит почти исчерпан",
                "${a.category(b.categoryId).name} · ${expense.money(code)} из ${limit.money(code)}"))
    }
    if (s.enabled(AlertKind.LARGE)) for(t in a.anomalies.filter { it.day>=day-1 })
        add(LocalAlert("large/${t.id}","Необычно крупный расход","${t.merchant} · ${amountText(a.value(t)?.unaryMinus(),code)}"))
    if (s.enabled(AlertKind.SUBS)) for ((p,history) in f.active.filter { it.payment.categoryId=="subs" }) {
        if(history.size in 2..3 && history.maxOf { it.day }>=day-7)
            add(LocalAlert("sub/${p.id}","Похоже на новую подписку","${p.name} · ${p.amount.money(p.currency)}"))
    }
    if (s.enabled(AlertKind.RISK) && f.budget.deficitDay!=null)
        add(LocalAlert("risk/${f.budget.deficitDay}","Риск нехватки денег",
            "${f.budget.deficit.money(code)} · с ${f.budget.deficitDay!!.date()}"))
    if (s.enabled(AlertKind.WEEK) && date.dayOfWeek.value==1)
        report("week/$day",a.stats(day-7,day-1),"Итоги недели")
    if (s.enabled(AlertKind.MONTH) && date.dayOfMonth==1)
        report("month/${day.month()}",a.stats((day-1).month().first(),day-1),"Итоги месяца")
    if(s.enabled(AlertKind.STATEMENT)) for (account in a.state.accounts.filter { it.type!=AccountType.CASH }) {
        val last=a.state.sessions.filter { !it.undone && it.accountId==account.id }.maxOfOrNull { it.day } ?: account.openedDay
        if (day-last>=30)
            add(LocalAlert("refresh/${account.id}/${day/7}","Пора обновить выписку",account.name))
    }
}
