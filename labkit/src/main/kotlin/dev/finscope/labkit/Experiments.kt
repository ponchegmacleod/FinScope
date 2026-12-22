package dev.finscope.labkit

import dev.finscope.core.*
import java.util.Random
import kotlin.math.*

/** Predict first, then advance only the test ledger. Never moves system time. */
object Simulation {
    fun month(state: Ledger,day: Long): Ledger {
        val a=AnalyticsEngine(state,day)
        val f=ForecastEngine(a)
        val end=day.date().plusMonths(1).day()
        val p=SafeToSpendCalculator.compute(f,end,includeIncome=true)
        val seed=state.settings.labSeed
        val random=Random(seed+day)
        val known=state.transactions.filter { it.day in day+1..end }
        val occurrences=f.upcoming.filter { it.day in day+1..end }
        val generated=mutableListOf<Transaction>()
        val existing=known.mapTo(hashSetOf()) { it.id }
        val acc=state.accounts.filter { it.included }.ifEmpty { state.accounts }
        require(acc.isNotEmpty())
        fun add(t: Transaction) { if(existing.add(t.id)) generated+=t }
        for (d in occurrences) {
            val item=d.payment
            if (known.any { it.payeeKey()==item.seriesKey() && abs(it.day-d.day)<=2 }) continue
            val ac=a.accountMap[item.accountId] ?: continue
            val expected=if (item.low==item.high) item.amount else
                (item.amount+(item.high-item.low).portion(random.nextInt(81)-40L,100)).coerceIn(item.low,item.high)
            val sign=if (d.income) 1L else -1L
            val movement=a.rates.convert(expected,item.currency,ac.currency,day) ?: continue
            add(Transaction("sim-${d.id}",ac.id,d.day,if(d.income)500 else 620,item.name,movement*sign,
                ac.currency,item.categoryId,if(d.income) Kind.INCOME else Kind.EXPENSE,Source.TEST,
                originalAmount=sign*expected,originalCurrency=item.currency,rate=if(ac.currency==item.currency)null
                else absoluteRate(expected,item.currency,movement,ac.currency),rateDay=day,rateSource="Тест"))
        }
        val daily=p.dailyNecessary.coerceAtLeast(if(state.settings.dailyEssentials==null) 1200 else 0)
        val food=listOf("Biedronka","Lidl","Żabka","Kaufland")
        for (date in day+1..end) {
            if (daily==0L || known.any { it.day==date && it.id.startsWith("sim-buy-") }) continue
            val index=(date-day).toInt()
            val account=acc[random.nextInt(acc.size)]
            val fuel=index%6==0
            val restaurant=index%4==0
            val category=if (fuel) "fuel" else if(restaurant)"cafe" else "food"
            val name=if(fuel) if(account.currency=="BYN") "Белоруснефть" else "Orlen"
                else if (restaurant) "Costa Coffee" else if(account.currency=="BYN") "Евроопт" else food[random.nextInt(food.size)]
            val percentage=if(fuel) 175L+random.nextInt(70) else 55L+random.nextInt(60)
            val value=a.rates.convert(daily.portion(percentage,100),a.code,account.currency,day) ?: continue
            if (value==0L) continue
            add(Transaction("sim-buy-$date",account.id,date,735+random.nextInt(535),name,
                -value,account.currency,category,Kind.EXPENSE,Source.TEST,originalAmount=-value))
        }
        val next=state.copy(transactions=(state.transactions+generated).sortedWith(transactionOrder),
            settings=state.settings.copy(virtualDay=end))
        val observed=AnalyticsEngine(next,end)
        val result=Forecast(id="simulation-$day-$end",day=day,endDay=end,currency=a.code,projectedBalance=p.projectedBalance,
            obligations=p.required+p.probable,predictedSpend=p.required+p.probable+p.necessary,
            actualBalance=observed.portfolio.available)
        return next.copy(forecasts=state.forecasts.put(result,Forecast::id))
    }
    fun randomOperation(state: Ledger,today: Long): Ledger {
        val rng=Random(state.settings.labSeed+state.transactions.size*19L+today)
        val account=state.accounts[rng.nextInt(state.accounts.size)]
        val shops=listOf("Кофейня","Orlen","Lidl","Uber","Żabka","Spotify","Евроопт","Rossmann","Amazon")
        val n=rng.nextInt(shops.size)
        val amountLong=(120L+rng.nextInt(14980))
        return state.record(Movement(account,today,400+rng.nextInt(900),shops[n],amountLong,
            account.currency,Kind.EXPENSE,source=Source.TEST))
    }
}

object TestNotices {
    data class Template(val name: String,val bank: String,val text: String)
    val all=listOf(
        Template("Покупка PKO",PKO,"Płatność kartą *4321 42,90 PLN, sklep: Biedronka, 14:01"),
        Template("Покупка Беларусбанк",BB,"Покупка *1234 31,52 BYN, магазин: Евроопт, 18:25"),
        Template("Зарплата",PKO,"Поступление 7460,00 PLN, получатель: Зарплата, карта *4321"),
        Template("Перевод",BB,"Перевод *1234 45,00 BYN, получатель: Семья"),
        Template("Иностранная валюта",PKO,"Покупка 100 USD, списано 405 PLN, магазин: Amazon, карта *4321"),
        Template("Отмена",PKO,"Отмена операции *4321 42,90 PLN, магазин: Biedronka, 14:01"),
        Template("Возврат",PKO,"Возврат 23,09 PLN, магазин: Allegro, карта *4321"),
        Template("Другой формат",BB,"Доступна новая банковская услуга"),
        Template("Повтор PKO",PKO,"Płatność kartą *4321 42,90 PLN, sklep: Biedronka, 14:01"),
        Template("Не хватает данных",PKO,"Płatność kartą *4321, sklep: Żabka")
    )
}
