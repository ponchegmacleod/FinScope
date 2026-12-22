package dev.finscope.labkit

import dev.finscope.core.*
import java.io.File
import java.time.LocalDate
import java.util.zip.GZIPOutputStream

fun main(args: Array<String>) {
    val root=File(args[0])
    val fixtures=File(root,"samples").apply { mkdirs() }
    val today=LocalDate.of(2026,12,21).day()
    val demo=Generator.generate(Scenario.OWNER.config(today),demo=true)
    val file=File(root,"app/src/main/assets/demo.packed")
    file.parentFile.mkdirs()
    GZIPOutputStream(file.outputStream()).bufferedWriter().use { it.write(json.encodeToString(demo)) }
    val a=AnalyticsEngine(demo,today)
    val f=ForecastEngine(a)
    println("Demo ${demo.transactions.size} total ${a.portfolio.total} accounts ${a.portfolio.accounts.map { it.balance }}")
    println("Month ${a.month.income} - ${a.month.spent} avg ${a.month.average} available ${f.budget.free} daily ${f.budget.daily}")
    println("Forecast ${f.series.map { it.payment.name }}; ${evaluateHiddenMonth(demo,today.month().minusMonths(1))}")
    for (account in demo.accounts.take(2)) {
        fun sample(rows: List<Transaction>,format: Format=Format.CSV, suffix: String="", defects: Set<Defect> = emptySet()) {
            val result=StatementLab.generate(rows,account,format,defects=defects)
            File(fixtures,suffix+result.name).writeBytes(result.data)
        }
        val slice=demo.transactions.filter { it.accountId==account.id && it.day>=today-90 }
        for (f1 in Format.entries) sample(slice,f1)
        sample(slice.take(slice.size/2),suffix="overlap-")
        sample(slice.take(15),suffix="issues-",defects=Defect.entries.toSet())
    }
    File(fixtures,"incorrect.xlsx").writeBytes("PK\u0003\u0004broken".toByteArray())
    File(fixtures,"custom-columns.csv").writeText("When;Shop or service;Change;Code\n20.12.2026;Żabka;-10,99;PLN\n21.12.2026;Orlen;-150,55;PLN\n")
}
