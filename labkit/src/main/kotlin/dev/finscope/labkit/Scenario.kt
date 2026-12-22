package dev.finscope.labkit

import dev.finscope.core.*
import java.time.*
import java.util.Random
import kotlin.math.*
import kotlinx.serialization.Serializable

enum class Scenario(val title: String, val hint: String) {
    LIFE("Обычная жизнь","Зарплата, аренда, продукты и машина"),
    PAYDAY("До зарплаты","К концу месяца остаётся минимум"),
    DEBT("Финансовая яма","Расходы выше поступлений"),
    TWO("Два банка","Доход в Польше и расходы в двух странах"),
    FX("Мультивалютность","Покупки в EUR, USD, GBP и CZK"),
    SUBSCRIPTIONS("Много подписок","Двенадцать сервисов с разными датами"),
    SHOCK("Внезапный крупный расход","Непредвиденный ремонт автомобиля"),
    LOSS("Потеря дохода","Последние три месяца без зарплаты"),
    INFLATION("Рост расходов","Дорожают ЖКХ, продукты и топливо"),
    VOLATILITY("Изменение курсов","Скачки курса злотого к другим валютам"),
    DUPLICATE("Дублирование данных","Одна покупка из уведомления, затем выписка с ней"),
    EMPTY("Пустое приложение","Без счетов и операций"),
    IDEAL("Идеальный месяц","Доход существенно превышает расходы"),
    STRESS("Большой объём данных","50 100 операций за два года"),
    OWNER("Польша и Беларусь","PKO, Беларусбанк, семья, авто и валютные покупки");

    fun config(end: Long, seed: Long = 7241L): GenConfig {
        val c = GenConfig(end.date().minusYears(1).day()+1, end, seed=seed, scene=this)
        return when (this) {
            LIFE -> c.copy(banks=1,accounts=1,cards=1,currencies=listOf("PLN"),transfers=0,subscriptions=1)
            PAYDAY -> c.copy(salary=663000,opening=12000,paydays=listOf(1),large=0)
            DEBT -> c.copy(salary=405000,daily=15200,opening=150000)
            TWO -> c.copy(accounts=2,cards=2,currencies=listOf("PLN","BYN"))
            FX -> c.copy(accounts=2,cards=2,currencies=listOf("PLN","BYN","EUR","USD","GBP","CZK"),randomPurchase=40)
            SUBSCRIPTIONS -> c.copy(subscriptions=12,salary=870000)
            LOSS -> c.copy(salary=700000,opening=220000)
            INFLATION -> c.copy(daily=13300)
            SHOCK -> c.copy(large=0)
            VOLATILITY -> c.copy(opening=850000)
            DUPLICATE -> c.copy(count=500)
            EMPTY -> c.copy(count=0,accounts=0,cards=0)
            IDEAL -> c.copy(salary=1600000,daily=7600,large=0)
            STRESS -> c.copy(start=end.date().minusYears(2).day()+1,count=50100,fees=false,randomPurchase=4,large=0)
            OWNER -> c
        }
    }
}

@Serializable
data class GenConfig(
    val start: Long, val end: Long, val count: Int=1810, val seed: Long=7241, val scene: Scenario=Scenario.OWNER,
    val banks: Int=2, val accounts: Int=3, val cards: Int=3,
    val opening: Long=320000, val salary: Long=746000, val paydays: List<Int> = listOf(10),
    val required: Long=298000, val daily: Long=12300, val randomPurchase: Int=16, val large: Int=1,
    val currencies: List<String> = listOf("PLN","BYN","EUR","USD"), val transfers: Int=2,
    val subscriptions: Int=3, val loans: Int=1, val refunds: Int=7, val fees: Boolean=true
) {
    fun check() {
        require(start<=end && end-start<=36525 && start.date().year in 1900..2200 && end.date().year<=2200) { "Проверьте период, максимум 100 лет" }
        require(count in 0..250_000) { "Допустимо до 250 000 операций" }
        require(accounts in 1..100 && cards in 0..300 && banks in 1..30) { "Проверьте число счетов, карт и банков" }
        require(currencies.isNotEmpty() && currencies.size<=24 && currencies.all(::isCurrency)) { "Нужны коды валют ISO 4217" }
        require(paydays.isNotEmpty() && paydays.size<=31 && paydays.all { it in 1..31 }) { "Укажите даты зарплаты от 1 до 31" }
        require(subscriptions in 0..100 && loans in 0..50 && transfers in 0..100 && refunds in 0..125000) { "Слишком много повторяющихся операций" }
        require(randomPurchase in 0..100 && large in 0..100) { "Вероятность указывается в процентах" }
        require(listOf(salary,required,daily).all { it in 0..99999999999L } && opening in -99999999999L..99999999999L) { "Проверьте суммы генератора" }
    }
}

private val subscriptionNames = listOf("Spotify","Netflix","Google One","Apple Music","YouTube Premium","iCloud",
    "Storytel","Canal+","Disney+","Tidal","Max","Dropbox")
private val plnShops = listOf("Biedronka","Lidl","Żabka","Auchan","Kaufland","Carrefour")
private val bynShops = listOf("Евроопт","Гиппо","Корона","Санта","Green Market")
private val categorySamples = listOf("food","food","cafe","food","family","fuel","transit","food","cafe","pharmacy","taxi","food","fuel","car")
private val testPrice = mapOf("EUR" to 43000,"BYN" to 12100,"USD" to 40500,"GBP" to 50800,"RUB" to 410,
    "CZK" to 1700,"CNY" to 5500,"UAH" to 980,"TRY" to 1120,"CHF" to 46000,"JPY" to 270)
private val mccCodes = mapOf("food" to "5411","fuel" to "5541","cafe" to "5812","taxi" to "4121","transit" to "4111",
    "pharmacy" to "5912","rent" to "6513","car" to "7538","phone" to "4814","utilities" to "4900","family" to "5945")

object Generator {
    fun rates(start: Long,end: Long, codes: List<String>, scene: Scenario,seed: Long): List<ExchangeRate> {
        val rng = Random(seed xor 7763L)
        val targets=(codes+displayCurrencies).distinct().filter { it!="PLN" }
        val step=maxOf(1L,(end-start)*targets.size/70000L)
        return buildList {
            for (day in start..end step step) for (code in targets) {
                val reference=(testPrice[code] ?: 10000).toLong()
                val mult=if (scene==Scenario.VOLATILITY) listOf(74L,130L,109L,94L)[Math.floorMod(day/20,4L).toInt()] else 100L
                val price=reference.portion(mult*(990+rng.nextInt(21)),100000L).coerceAtLeast(1)
                add(ExchangeRate(code,"PLN",day,price.toBigDecimal().movePointLeft(4).toPlainString(),source="Тест"))
            }
        }
    }

    fun generate(c: GenConfig, demo: Boolean=false): Ledger {
        if (c.count==0) return Ledger(settings=UserSettings(labSeed=c.seed))
        c.check()
        val random=Random(c.seed)
        fun <T> List<T>.choice(): T = get(random.nextInt(size))
        val days=c.end-c.start+1
        val scene=c.scene
        val banks=(0 until c.banks).map { i ->
            standardBanks().take(2).getOrNull(i) ?: Bank("b$i","Банк ${i+1}")
        }
        val codes=c.currencies.distinct()
        val base=codes.first()
        val rates=rates(c.start,c.end,codes,scene,c.seed)
        val fx=Rates(UserSettings(),rates)
        fun convert(n: Long,code: String,day: Long) = requireNotNull(fx.convert(n,"PLN",code,day))
        val accounts=List(c.accounts) { i ->
            val code=codes[i%codes.size]
            val name=when (i) { 0 -> "Основной"; 1 -> "Повседневный"; 2 -> "Валютный"; else -> "Счёт ${i+1}" }
            Account("a$i",banks[i % banks.size].id,name,code,convert(c.opening,code,c.start),
                openedDay=c.start-1)
        }
        val primary=accounts.first()
        val cards=List(c.cards) { i ->
            Card("card$i",accounts[i % accounts.size].id,when (i) { 0 -> "4321"; 1 -> "1234"; else -> (5100+i).toString() },
                if (i%2==0) "Visa" else "Mastercard")
        }
        val tails=cards.groupBy { it.accountId }
        val txs=ArrayList<Transaction>(c.count)
        val links=mutableListOf<TransferLink>()
        val recurring=mutableListOf<RecurringPayment>()
        val prefix="s${c.seed.toString(36)}-"
        fun add(a: Account,day: Long,name: String,value: Long,cat: String,
                kind: Kind=if (value>0) Kind.INCOME else Kind.EXPENSE, minute: Int=430+random.nextInt(870),
                original: Long=value,code: String=a.currency,related: String?=null, notice: Boolean=false): Transaction {
            val id=prefix+txs.size.toString(36)
            val actual=if (value==0L) (if (kind==Kind.INCOME || kind==Kind.REFUND) 1L else -1L) else value
            val t=Transaction(id,a.id,day,minute,name,actual,a.currency,cat,kind,
                if (notice) Source.NOTICE else if (demo) Source.DEMO else Source.TEST, pending=notice,
                originalAmount=if (a.currency==code) actual else original,originalCurrency=code,
                rate=if (code!=a.currency) absoluteRate(original,code,actual,a.currency) else null,
                rateDay=if (code!=a.currency) day else null,rateSource=if (code!=a.currency) "Банк" else null,
                mcc=mccCodes[cat].orEmpty(),cardLast4=tails[a.id]?.choice()?.last4.orEmpty(),
                externalId=if (notice) null else id,relatedId=related,noticeId=if (notice) "event-$id" else null)
            txs += t
            return t
        }
        if (scene==Scenario.DUPLICATE) add(primary,c.end,"Biedronka",-4290,"food",minute=841,notice=true)
        if (scene==Scenario.SHOCK) add(primary,maxOf(c.start,c.end-1),"Ремонт автомобиля",-convert(570000,base,c.end),"car")
        val nMonths=java.time.temporal.ChronoUnit.MONTHS.between(c.start.month(),c.end.month())
        val paydays=c.paydays.distinct().sorted()
        val plannedRent=c.required.portion(if (c.loans>0) 61 else 79,100)
        val plannedLoan=if (c.loans==0) 0 else c.required.portion(18,100)
        fun growth(value: Long,day: Long) = if (scene==Scenario.INFLATION) value.portion(75+60*(day-c.start)/days,100) else value
        fun regular(name: String,amount: Long,cat: String,d: Int,month: YearMonth,confirmed: Boolean=false) {
            if (amount==0L || txs.size>=c.count) return
            val whenDue=month.atDay(d.coerceIn(1,month.lengthOfMonth())).day()
            if (whenDue !in c.start..c.end) return
            val tx=add(primary,whenDue,name,-convert(amount,base,whenDue).coerceAtLeast(1),cat,minute=545)
            if (confirmed && recurring.none { it.name==name } && c.count>50)
                recurring+=RecurringPayment("fixed-$name",name,primary.id,abs(tx.amount!!),base,whenDue,categoryId=cat,
                    reason="Обязательство подтверждено в сценарии")
        }
        for (m in 0L..nMonths) {
            if (txs.size>=c.count) break
            val month=c.start.month().plusMonths(m)
            val salaries=paydays.map { it.coerceAtMost(month.lengthOfMonth()) }.distinct()
            for ((p,d) in salaries.withIndex()) {
                val day=month.atDay(d).day()
                if (day !in c.start..c.end || c.salary==0L || txs.size>=c.count ||
                    scene==Scenario.LOSS && m>=nMonths-2) continue
                add(primary,day,if (p==0) "Зарплата" else "Аванс ${('А'.code+p).toChar()}",
                    convert(c.salary/salaries.size,base,day),"salary",minute=550)
            }
            regular("Аренда квартиры",plannedRent,"rent",12,month,true)
            regular("Электроэнергия и ЖКХ",growth((c.required-plannedRent-plannedLoan).portion(85,100)
                .portion(93L+random.nextInt(15),100),month.first()),"utilities",17,month)
            regular("Orange Polska",(c.required-plannedRent-plannedLoan).portion(15,100),"phone",26,month)
            repeat(c.loans) { i ->
                regular("Кредит · ${('А'.code+i).toChar()}",plannedLoan/c.loans,"credit",15+i%11,month,true)
            }
            repeat(c.subscriptions) { i ->
                regular(subscriptionNames.getOrNull(i) ?: "Сервис ${('А'.code+i).toChar()}",
                    (1799L+i%6*600)+(if (i==1 && m>=nMonths-1 && nMonths>=4) 700 else 0),
                    "subs",(4+7*i)%28+1,month)
            }
            if (c.transfers>0 && accounts.size>1) repeat(c.transfers) { i ->
                if (txs.size+2>c.count) return@repeat
                val d=month.atDay((10+i*8)%month.lengthOfMonth()+1).day()
                if (d !in c.start..c.end) return@repeat
                val to=accounts[(m*c.transfers.toLong()+i).rem(accounts.size-1).toInt()+1]
                val value=(c.daily*30L).coerceIn(30000L,800000L).portion(if (to.currency=="BYN") 38 else 9,100)
                    .portion(accounts.size-1L,c.transfers.toLong())
                val debit=convert(value,base,d).coerceAtLeast(1)
                val credit=convert(value,to.currency,d).coerceAtLeast(1)
                val label=if (to.bankId==primary.bankId && to.currency!=base) "Обмен валют" else "Перевод между своими счетами"
                val a=add(primary,d,label,-debit,"transfer",Kind.TRANSFER,1020)
                val b=add(to,d,label,credit,"transfer",Kind.TRANSFER,1023,debit,base)
                links+=TransferLink("link-${a.id}",a.id,b.id,true)
                if (c.fees && txs.size<c.count)
                    add(primary,d,"Банковская комиссия",-convert(550,base,d),"fees",Kind.FEE,1021,related=a.id)
            }
            if (c.fees && txs.size<c.count && month.atDay(22).day() in c.start..c.end)
                add(primary,month.atDay(22).day(),"Обслуживание карты",-convert(800,base,month.first().coerceAtLeast(c.start)),"fees",Kind.FEE)
        }
        val refundPairs=minOf(c.refunds,(c.count-txs.size)/2)
        repeat(refundPairs) { i ->
            val day=c.start+random.nextInt(days.toInt())
            val account=accounts.choice()
            val code=if (i%2==0) codes.last() else account.currency
            val original=convert(9000L+random.nextInt(13000),code,day).coerceAtLeast(1)
            val debit=fx.convert(original,code,account.currency,day)!!.coerceAtLeast(1)
            val after=minOf(c.end,day+2+random.nextInt(9))
            val credit=fx.convert(original,code,account.currency,after)!!.coerceAtLeast(1)
            val purchase=add(account,day,"Allegro",-debit,"online",minute=765,original=-original,code=code)
            add(account,after,purchase.merchant,credit,"refund",Kind.REFUND,910,original,code,purchase.id)
        }
        val left=c.count-txs.size
        val average=if (c.daily==0L) 1L else (c.daily*days/max(1,left)).coerceAtMost(max(1,c.daily))
        for (i in 0 until left) {
            val day=c.start+((i.toLong()+1)*days-1)/left
            val account=when {
                accounts.size==1 || random.nextInt(100)<64 -> primary
                accounts.size==2 || random.nextBoolean() -> accounts[1]
                else -> accounts.drop(1).choice()
            }
            val large=random.nextInt(100)<c.large
            val randomBuy=random.nextInt(100)<c.randomPurchase
            val cat=when { large -> listOf("car","online","travel").choice()
                randomBuy || c.daily==0L -> listOf("online","clothes","fun","gift").choice()
                else -> categorySamples.choice() }
            val name=when (cat) {
                "food" -> (if (account.currency=="BYN") bynShops else plnShops).choice()+" "+(1+random.nextInt(48))
                "family" -> "Семейные расходы"
                "fuel" -> if (account.currency=="BYN") "Белоруснефть" else listOf("Orlen","Shell","BP").choice()
                "transit" -> if (account.currency=="BYN") "Минсктранс" else "ZTM"
                "cafe" -> listOf("Кофейня","Costa Coffee","KFC","Ресторан").choice()
                "pharmacy" -> if (account.currency=="BYN") "Аптека" else "Rossmann"
                "taxi" -> listOf("Uber","Bolt").choice()
                "online" -> listOf("Allegro","Amazon","AliExpress").choice()
                "gift" -> "Подарки"
                "clothes" -> "Reserved"
                "fun" -> "Кинотеатр"
                "travel" -> "Билеты"
                else -> if (large) "Автосервис" else "Автомойка"
            }
            val percent=when {
                large -> 950
                cat=="fuel" -> 201
                cat in listOf("taxi","transit","cafe") -> 36
                cat=="family" -> 118
                else -> 80
            }
            val price=growth(average.portion(percent*(47L+random.nextInt(106)),10000),day).coerceAtLeast(1)
            val code=if (cat=="online" || scene==Scenario.FX && randomBuy) codes.choice() else account.currency
            val original=convert(price,code,day).coerceAtLeast(1)
            val charged=fx.convert(original,code,account.currency,day)!!.coerceAtLeast(1)
            add(account,day,name,-charged,cat,original=-original,code=code)
        }
        val byAccount=txs.groupBy { it.accountId }
        val initialized=if (scene==Scenario.PAYDAY) accounts.map { a ->
            val target=if(a==primary) convert(c.opening+c.daily*(c.end.month().last()-c.end),base,c.end) else 0L
            a.copy(opening=target-byAccount[a.id].orEmpty().sumOf { it.amount ?: 0L })
        } else accounts
        val data=Ledger(banks=banks,accounts=initialized,cards=cards,transactions=txs.sortedWith(transactionOrder),
            transfers=links,recurring=recurring,rates=rates,
            settings=UserSettings(payday=paydays.first(),reserve=if (scene==Scenario.PAYDAY) 0L else 70000L,labSeed=c.seed,
                rateUpdated=c.end, horizon=Horizon.PAYDAY),
            budgets=listOf(Budget("bf","food",140000,"PLN"), Budget("bc","cafe",33500,"PLN"),Budget("bo","online",49000,"PLN")),
            goals=listOf(SavingsGoal("holiday","Летний отпуск",820000,238000,"PLN",c.end+180)))
        check(data.transactions.size==c.count)
        return data
    }
}
