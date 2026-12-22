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


import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import dev.finscope.labkit.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class Trial(val file: GeneratedFile, val account: Account, val comparison: Compared?, val error: String)

@Composable fun StatementSimulator() {
    val b=book
    val ui=nav
    val model=vm
    val l=b.data
    var acc by remember(l.accounts) { mutableStateOf(l.accounts.firstOrNull()) }
    var start by remember { mutableLongStateOf(b.today-29) }
    var end by remember { mutableLongStateOf(b.today) }
    var format by remember { mutableStateOf(Format.CSV) }
    var sep by remember { mutableStateOf(';') }
    var issues by remember { mutableStateOf(setOf<Defect>()) }
    var trial by remember(acc,start,end,format,sep,issues) { mutableStateOf<Trial?>(null) }
    var pending by remember { mutableStateOf<GeneratedFile?>(null) }
    val writer=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val file=pending
        pending=null
        if(uri!=null && file!=null) model.action("Записываем образец") {
            docs.write(uri) { it.write(file.data) }
            notify("Выписка сохранена")
        }
    }
    ScrollPage("Симулятор выписок") {
        val account=acc
        if(account==null) {
            Blank("Нет счетов","Загрузите сценарий с операциями или создайте счёт.",Icons.Outlined.AccountBalance,
                "К сценариям") { ui.extra="scenes" }
            return@ScrollPage
        }
        CardBox {
            Head("Образец из истории"); Gap(6)
            Hint("Сверка проходит на пустой копии. Для добавления в LAB откройте предпросмотр и подтвердите импорт.")
            Gap()
            Select("Счёт",l.accounts,account,{ "${it.name} · ${it.currency}" }) { acc=it }
            Gap(10)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                DateButton("С",start,Modifier.weight(1f)) { start=it }
                DateButton("По",end,Modifier.weight(1f)) { end=it }
            }
            Gap(9)
            val count=remember(l.transactions,account.id,start,end) {
                l.transactions.count { it.accountId==account.id && it.day in start..end && it.amount!=null }
            }
            Hint(when {
                start>end -> "Начало периода позже его окончания"
                count>5000 -> "${count.rowsText()} · сократите период до 5 000 строк"
                count==0 -> "Нет операций с известной суммой за эти даты"
                else -> "С известной суммой · ${count.rowsText()}"
            },color=if(count in 1..5000) c.quiet else c.amber)
            Gap()
            Select("Формат",Format.entries,format,{ it.name }) { format=it }
            if(format==Format.CSV) {
                Gap()
                Select("Разделитель",listOf(';',',','\t','|'),sep,{
                    when(it) {';'->"Точка с запятой";','->"Запятая";'\t'->"Табуляция";else->"Вертикальная черта"}
                }) { sep=it }
            }
            if(format==Format.MT940 || format==Format.PDF) {
                Gap(8)
                Hint(if(format==Format.MT940) "В этом образце MT940 сравниваются дата, валюта и фактическое движение по счёту."
                    else "Текстовый PDF с тестовой таблицей. Имя продавца может быть сокращено или транслитерировано.")
            }
            Gap(14); Hair(); Gap()
            Head("Ошибки для проверки",size=16)
            Defect.entries.forEach { defect ->
                if(format!=Format.MT940 || defect!=Defect.OTHER) Toggle(defect.title,defect in issues) {
                    issues=if(it) issues+defect else issues-defect
                }
            }
            Gap(8)
            MainButton("Создать и сверить",Modifier.fillMaxWidth(),Icons.AutoMirrored.Outlined.FactCheck,enabled=count in 1..5000) {
                var out: Trial?=null
                model.action("Проверяем строки и повторный импорт",done={ trial=out }) {
                    val file=StatementLab.generate(l.transactions.filter { it.day in start..end },account,format,sep,issues)
                    out=try {
                        Trial(file,account,StatementLab.compare(file,l,account,b.today,docs.pdf),"")
                    } catch(_: Exception) {
                        Trial(file,account,null,"Парсер не смог восстановить файл. Предпросмотр покажет, можно ли сопоставить поля вручную.")
                    }
                }
            }
        }
        val test=trial ?: return@ScrollPage
        val file=test.file
        val parsed=test.comparison
        Gap()
        CardBox {
            Head("Результат проверки"); Gap(5)
            Hint("${file.name} · ${file.data.size} байт")
            Gap()
            if(parsed!=null) {
                val correct=remember(parsed) { parsed.checks.count { it.correct } }
                Metric("Совпало","$correct из ${parsed.checks.size}",emphasis=true,tint=if(correct==parsed.checks.size) c.mint else c.amber)
                Metric("Первый импорт","+${parsed.first.report.inserted}")
                Metric("Пропущено","${parsed.first.report.skipped}")
                Metric("При повторе","+${parsed.repeat.report.inserted}",tint=if(parsed.repeat.report.inserted==0) c.mint else c.red)
                parsed.overlap?.let {
                    Metric("Общие строки","${it.duplicates} из ${parsed.expectedOverlap}",
                        tint=if(it.duplicates==parsed.expectedOverlap) c.mint else c.amber,
                        note="При наложении двух периодов")
                    Metric("Новые строки","${it.report.inserted} из ${parsed.expectedNew}",
                        tint=if(it.report.inserted==parsed.expectedNew) c.mint else c.amber,
                        note="За пределами общей части периодов")
                } ?: Hint("Для проверки пересечений нужно хотя бы три строки.")
                parsed.parsed.problems.take(5).forEach { Hint(it,color=c.amber) }
            } else Hint(test.error,color=c.amber)
            Gap()
            MainButton("Предпросмотр импорта",Modifier.fillMaxWidth(),Icons.Outlined.FileOpen) {
                model.action("Открываем файл",done={ ui.go(Page.IMPORT) }) {
                    val info=current
                    report.value=null
                    draft.value=Batch(info.dataset,listOf(docs.parse(info,SourceFile(file.name,file.data),test.account.id)))
                }
            }
            Gap(8)
            MainButton("Сохранить файл",Modifier.fillMaxWidth(),Icons.Outlined.SaveAlt,secondary=true) {
                pending=file
                writer.launch(file.name)
            }
        }
        if(parsed!=null) CheckList(parsed.checks)
    }
}

@Composable private fun CheckList(checks: List<InputCheck>) {
    val b=book
    var problems by remember(checks) { mutableStateOf(false) }
    val visible=remember(checks,problems) { if(problems) checks.filterNot { it.correct } else checks }
    var page by remember(visible) { mutableIntStateOf(0) }
    Section("Сверка операций")
    CardBox {
        Toggle("Только расхождения",problems) { problems=it }
        if(visible.isEmpty()) Hint("Все строки распознаны верно.")
        visible.drop(page*12).take(12).forEach { row ->
            val t=row.expected
            val a=row.actual
            Hair(); Gap(8)
            Txt("${t.day.dateLabel(true)} · ${t.merchant}",weight=FontWeight.Medium)
            Gap(3)
            Hint("Исходная сумма ${b.money(t.amount,t.currency)}")
            if(!row.correct && a!=null) {
                Hint("Импортировано ${a.day.formatted()} · ${a.merchant} · ${b.money(a.amount,a.currency)}")
                if(a.originalAmount!=null) Hint("Покупка ${b.money(a.originalAmount,a.originalCurrency)}")
            }
            Hint(row.message,color=if(row.correct) c.mint else c.amber); Gap(9)
        }
        if(visible.size>12) Pager(page,visible.size,12) { page=it }
    }
}

@Composable fun Pager(page: Int,count: Int,size: Int,choose: (Int)->Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
        ActionIcon(Icons.Outlined.ChevronLeft,"Назад",color=if(page==0) c.quiet else c.mint) { if(page>0) choose(page-1) }
        Hint("${page*size+1}–${minOf(count,(page+1)*size)} из $count")
        ActionIcon(Icons.Outlined.ChevronRight,"Дальше",color=if((page+1)*size<count) c.mint else c.quiet) {
            if((page+1)*size<count) choose(page+1)
        }
    }
}
