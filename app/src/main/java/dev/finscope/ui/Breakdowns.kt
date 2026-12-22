package dev.finscope.ui

import dev.finscope.core.*
import dev.finscope.data.Book

fun Book.eventsDetail(list: List<Due>,level: Level): Detail {
    val unpaid=list.filter { !it.paid && it.payment.level==level }
    return Detail(level.title,"Сумма неоплаченных событий выбранного типа в валюте итогов",
        money(unpaid.sumOf { it.equivalent ?: 0L }),payments=unpaid,
        note="Уже оплачено и исключено · ${list.count { it.paid && it.payment.level==level }}")
}

fun Book.nextDetail(level: Level?=null,reserve: Boolean=false): Detail {
    val rows=forecast.next
    if(level!=null) return eventsDetail(rows,level)
    val selected=rows.filter { !it.paid && (it.payment.level==Level.REQUIRED || it.payment.level==Level.PROBABLE) }
    return if(reserve) Detail("Запас на колебания","Сумма положительных разниц между верхней границей и ожидаемой суммой каждого платежа",
        money(forecast.recommendedReserve),payments=selected,lines=selected.map {
            it.payment.name to money(asOf((it.payment.high-it.payment.amount).coerceAtLeast(0),it.payment.currency))
        })
    else Detail("На следующий месяц","Подтверждённые + вероятные без уже оплаченных",
        money(forecast.nextRequired+forecast.nextProbable),payments=selected,
        lines=listOf("Обязательные" to money(forecast.nextRequired),"Вероятные" to money(forecast.nextProbable)))
}

fun Book.conversionDetail(title: String,value: Long,from: String,day: Long=today,to: String=code): Detail {
    val fx=analysis.rates.rate(from,to,day)
    return Detail(title,"Исходная сумма × доступный курс на ${day.formatted()}. Округление до минимальной единицы $to.",
        money(analysis.rates.convert(value,from,to,day),to),lines=buildList {
            add("Исходная сумма" to money(value,from))
            if(from!=to) {
                if(fx!=null) {
                    if(!hidden) add(fx.path to fx.shortPrice())
                    add("Дата курса" to fx.day.formatted())
                    add("Источник" to fx.source)
                } else add("Курс" to "Нет данных")
            }
        })
}

fun Book.essentialsDetail(p: SpendingPlan): Detail {
    val config=data.settings
    val manual=config.dailyEssentials
    if(manual!=null) return conversionDetail("Повседневные",manual,config.planCurrency).let {
        it.copy(formula="Заданная сумма на день в валюте итогов × число дней периода",
            lines=it.lines+listOf("На день" to money(p.dailyNecessary),"Дни" to p.days.toString(),"На период" to money(p.necessary)))
    }
    val e=forecast.essentials
    return Detail("Повседневные","Расходы на продукты, топливо, транспорт, семью, здоровье и аптеки без регулярных серий делим на срок наблюдения. Берём до 90 дней, делитель не меньше 7.",
        money(p.necessary),e.from..today,e.ids,lines=listOf("Сумма выборки" to money(e.total),"Делитель" to e.days.toString(),
            "На день" to money(e.amount),"Дни периода" to p.days.toString(),"На период" to money(p.necessary)))
}
