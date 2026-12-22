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
import dev.finscope.core.Field
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers

@Composable fun ImportPage() {
    val ui=nav
    val model=vm
    val b=book
    val draft by model.draft.collectAsStateWithLifecycle()
    val result by model.report.collectAsStateWithLifecycle()
    val open=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if(files.isNotEmpty()) model.preview(files)
    }
    val batch=draft?.takeIf { it.dataset==b.dataset }
    val report=result
    ScrollPage("Импорт выписок",actions={ ActionIcon(Icons.Outlined.History,"История импорта") { ui.go(Page.IMPORT_LOG) } }) {
        if(b.demo) NoticeBox("Открыт деморежим","Для личных выписок сначала выйдите из демонстрационного режима.")
        if(report!=null) {
            CardBox {
                DotIcon(Icons.Outlined.TaskAlt); Gap(9)
                Head(if(report.added+report.matched>0)"Импорт завершён" else "Новых операций нет")
                Gap(8)
                Metric("Добавлено","${report.added}")
                Metric("Сверено","${report.matched}")
                Metric("Дубли","${report.duplicates}")
                Metric("Строки с ошибками","${report.missing}")
                report.reports.filter { it.errors.isNotBlank() }.forEach { Hint(it.errors,color=c.amber) }
                Gap(10)
                MainButton("К операциям",Modifier.fillMaxWidth()) { ui.history(Filter()) }
                Link("Закрыть отчёт") { model.report.value=null }
            }
        }
        if (batch==null) {
            CardBox {
                DotIcon(Icons.Outlined.UploadFile,size=46)
                Gap(12); Head("История из банка",size=21); Gap(8)
                Txt("Выберите один или несколько файлов. Проверьте столбцы и назначьте счёт для каждого документа перед сохранением.",color=c.quiet)
                Gap(10); Hint("CSV · XLSX · XML · MT940 · PDF с текстом"); Gap(18)
                MainButton("Выбрать файлы",Modifier.fillMaxWidth(),Icons.Outlined.FolderOpen) { open.launch(arrayOf("*/*")) }
                Gap(10)
                MainButton("Добавить счёт",Modifier.fillMaxWidth(),Icons.Outlined.Add,secondary=true) { ui.show { AccountEditor() } }
            }
            NoticeBox("Беларусбанк","Проверен один макет PDF с отдельными датами и суммами. Сверьте обороты и остаток. Другие формы остаются экспериментальными.",c.blue)
            NoticeBox("PKO Bank Polski · экспериментально","В iPKO выберите историю в CSV или отчёт JPK_WB в XML, если он доступен для счёта. Проверьте валюту, знаки и блокировки.",c.blue)
            Hint("Можно открыть документ и через «Поделиться». Выписку с паролем или скан лучше заменить текстовым документом. Лимиты на сеанс — 64 файла, до 24 МБ каждый и 36 МБ суммарно.")
            MainButton("История и отмена импорта",Modifier.fillMaxWidth(),secondary=true) { ui.go(Page.IMPORT_LOG) }
        } else {
            val chosen=batch.files.filter { it.selected }
            val count=chosen.sumOf { it.parsed?.transactions?.size ?: 0 }
            val valid=chosen.isNotEmpty() && chosen.all { it.account!=null && it.parsed?.transactions?.isNotEmpty()==true }
            Row(verticalAlignment=Alignment.CenterVertically) {
                Head("Предпросмотр",Modifier.weight(1f))
                Link("Очистить") { model.draft.value=null }
            }
            Hint("Счёт и валюта списания должны совпадать с выпиской. До сохранения можно изменить распознанные колонки.")
            batch.files.forEachIndexed { i,input -> key(i,input.input.title) { DraftCard(i,input) } }
            if (!valid) NoticeBox("Выберите счёт для каждого файла с операциями","Исправьте колонки или снимите выбор с неподходящих файлов.")
            MainButton("Импортировать · $count",Modifier.fillMaxWidth(),Icons.Outlined.Check,enabled=valid) {
                val errors=chosen.sumOf { it.parsed?.problems?.size ?: 0 }
                if(errors>0) ui.show { Confirm("Есть предупреждения","Часть строк требует проверки. Сохранить только распознанные движения?","Сохранить",false) {
                    model.importFiles()
                } } else model.importFiles()
            }
            Hint("Одна отмена вернёт состояние до всего этого сеанса. Дубли будут пропущены при сверке.")
        }
    }
}

@Composable private fun DraftCard(i: Int,input: FileDraft) {
    val model=vm
    val b=book
    val ui=nav
    val l=b.data
    val p=input.parsed
    val table=p?.table
    CardBox {
        Toggle(input.input.title,input.selected,table?.let { it.format+" · "+(it.bank?.let(l::bank)?.name ?: "Банк не определён") },enabled=p!=null) { flag ->
            model.draft.value=model.draft.value?.let { it.copy(files=it.files.toMutableList().apply { set(i,input.copy(selected=flag)) }) }
        }
        if(p==null || table==null) {
            Hint(input.problem,color=c.red)
            return@CardBox
        }
        if (!input.selected) return@CardBox
        Select("Счёт выписки",listOf(null)+l.accounts.map { it.id },input.account,
            { id -> id?.let { l.account(it) }?.let(b::accountLabel) ?: "Укажите счёт" }) { id ->
            if(id!=null) model.reparse(i,id,p.mapping)
        }
        Link("Создать счёт для выписки") {
            val code=table.accountCode ?: p.mapping[Field.CURRENCY]?.let { col -> table.rows.firstOrNull()?.getOrNull(col)?.let(::currencyCode) }
            ui.show { AccountEditor(bank=table.bank,suggested=code) { a -> model.reparse(i,a.id,p.mapping) } }
        }
        val acc=input.account?.let(l::account)
        if(table.bank!=null && acc!=null && table.bank!=acc.bankId) Hint("Выбран другой банк. Проверьте файл.",color=c.amber)
        val rows=p.transactions
        val code=acc?.currency ?: table.accountCode ?: rows.firstOrNull()?.currency ?: b.code
        if(rows.isNotEmpty()) {
            val totals=remember(rows) {
                val active=rows.filter { it.kind!=Kind.VOID }
                active.sumOf { (it.amount ?: 0L).coerceAtLeast(0L) } to active.sumOf { (it.amount ?: 0L).coerceAtMost(0L) }
            }
            val period=remember(rows) { "${rows.minOf { it.day }.dateLabel(true)} – ${rows.maxOf { it.day }.dateLabel(true)}" }
            Hint(period)
            Metric("Распознано","${rows.size}",detail=Detail("Строки","Число распознанных движений до сверки и исключения дублей",items=rows))
            if (acc!=null) {
                p.opening?.let { Metric("Начальный остаток",b.money(it,code)) }
                Metric("Зачисления",b.money(totals.first,code),tint=c.green,
                    detail=Detail("Зачисления","Положительные суммы в валюте счёта, кроме отмен",items=rows,
                        ids=if(Edition.lab) rows.filter { (it.amount ?: 0L)>0 }.mapTo(hashSetOf()) { it.id } else null))
                Metric("Списания",b.money(totals.second,code),tint=c.red,
                    detail=Detail("Списания","Отрицательные суммы в валюте счёта, кроме отмен",items=rows,
                        ids=if(Edition.lab) rows.filter { (it.amount ?: 0L)<0 }.mapTo(hashSetOf()) { it.id } else null))
                p.closing?.let { Metric("Конечный остаток",b.money(it,code)) }
                if(table.expectedExpense!=null && table.expectedIncome!=null && p.problems.isEmpty())
                    Tag("Обороты совпали с выпиской")
            }
            Gap(7)
            rows.take(3).forEach { PreviewLine(it) }
            if(rows.size>3) Link("Просмотреть все · ${rows.size}") { ui.show { PreviewPage(rows) } }
        }
        if(p.skipped>0 || p.problems.isNotEmpty()) {
            Gap(7)
            NoticeBox("Пропущено строк · ${p.skipped}",p.problems.take(4).joinToString("\n"))
            if(p.problems.size>4) Link("Открыть все замечания") { ui.show { Sheet("Замечания") { Hint(p.problems.joinToString("\n")) } } }
        }
        if(table.separator!=null) {
            val separators=listOf(';',',','\t','|')
            Hint("Разделитель"); Gap(5)
            Chips(separators,table.separator ?: ';',{ if(it=='\t') "Таб." else it.toString() }) { sep ->
                model.reparse(i,input.account,sep=sep,reopen=true)
            }
        }
        Link("Сопоставить колонки") { ui.show { Mapping(i,input) } }
    }
}
@Composable private fun PreviewLine(t: Transaction) {
    val b=book
    ItemRow(t.merchant,subtitle=t.day.dateLabel()+" · ${t.kind.title}"+if (t.originalCurrency!=t.currency) " · ${b.money(t.originalAmount,t.originalCurrency)}" else "",
        value=b.money(t.amount,t.currency),valueColor=if(t.approximate)c.amber else if ((t.amount ?: 0L)>0L)c.green else c.ink)
}
@Composable private fun PreviewPage(rows: List<Transaction>) {
    var page by remember { mutableIntStateOf(0) }
    val last=(rows.size-1)/30
    Sheet("Предпросмотр") {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            ActionIcon(Icons.Outlined.ChevronLeft,"Назад") { page=maxOf(0,page-1) }
            Hint("${page+1} / ${last+1}")
            ActionIcon(Icons.Outlined.ChevronRight,"Вперёд") { page=minOf(last,page+1) }
        }
        rows.subList(page*30,minOf(page*30+30,rows.size)).forEach { PreviewLine(it);Hair() }
    }
}
@Composable private fun Mapping(index: Int,row: FileDraft) {
    val b=book
    val ui=nav
    val model=vm
    val p=row.parsed ?: return
    val t=p.table
    var assignment by remember { mutableStateOf(p.mapping) }
    var name by remember { mutableStateOf(b.data.templates.find { it.header==t.signature }?.name ?: "${t.format} · ${t.header.size} столбцов") }
    var save by remember { mutableStateOf(false) }
    val valid=assignment.containsKey(Field.DATE) && listOf(Field.ORIGINAL,Field.AMOUNT,Field.INCOME,Field.OUTCOME).any { it in assignment }
    Sheet("Колонки выписки",privateSheet=true) {
        Hint("Нужны дата и сумма либо отдельные столбцы прихода и расхода. Используйте «Отдельную комиссию», только если она не включена в сумму.")
        Gap(8)
        Link("Распознать заново") { assignment=mapColumns(t.header) }
        for (f in Field.entries) {
            Select(f.label,listOf(null)+t.header.indices.toList(),assignment[f],{ column ->
                if(column==null) "Не используется" else {
                    val sample=if(b.hidden) "" else t.rows.firstOrNull()?.getOrNull(column)?.let { " · ${clean(it,28)}" }.orEmpty()
                    "${column+1}. ${clean(t.header.getOrNull(column).orEmpty(),55)}$sample"
                }
            }) { column ->
                assignment=if(column==null) assignment-f else assignment.filterValues { it!=column }+(f to column)
            }
        }
        Toggle("Сохранить как шаблон",save,"По названиям и порядку столбцов") { save=it }
        if(save) FieldBox("Название шаблона",name) { name=it }
        Gap(14)
        MainButton("Проверить",Modifier.fillMaxWidth(),enabled=valid && (!save || name.isNotBlank())) {
            if(save) {
                val template=ImportTemplate(name=clean(name),header=t.signature,mapping=json.encodeToString(assignment))
                model.edit({ ui.close();model.reparse(index,row.account,assignment) }) { info ->
                    info.data.copy(templates=info.data.templates.filterNot { it.header==template.header }+template)
                }
            } else { ui.close();model.reparse(index,row.account,assignment) }
        }
    }
}
@Composable fun ImportLogPage() {
    val b=book
    val ui=nav
    val model=vm
    val l=b.data
    Column(Modifier.fillMaxSize()) {
        Top("История импорта",true)
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=17.dp,end=17.dp,top=10.dp,bottom=82.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if (l.undo!=null) item {
                MainButton("Отменить последний импорт",Modifier.fillMaxWidth(),Icons.AutoMirrored.Outlined.Undo,danger=true) {
                    ui.show { Confirm("Отменить импорт?","Записи из всех файлов последнего сеанса и связанные изменения будут отменены.","Отменить импорт") {
                        model.edit({ model.report.value=null; model.notify("Последний импорт отменён") }) { Reconciler.undoLast(it.data) }
                    } }
                }
            }
            if(l.templates.isNotEmpty()) item {
                CardBox {
                    Head("Шаблоны")
                    l.templates.forEach { template ->
                        ItemRow(template.name,subtitle="Удалить сопоставление",icon=Icons.Outlined.TableView) {
                            ui.show { Confirm("Удалить шаблон?",template.name) {
                                model.edit { info -> info.data.copy(templates=info.data.templates.filterNot { it.id==template.id }) }
                            } }
                        }
                    }
                }
            }
            if(l.sessions.isEmpty()) item {
                Blank("Импортов ещё нет","После первого сохранения здесь появится отчёт.",action="Выбрать выписку") { ui.go(Page.IMPORT) }
            }
            items(l.sessions,key={it.id}) { session ->
                CardBox {
                    Hint("${session.day.formatted()} · ${l.account(session.accountId)?.name.orEmpty()}")
                    Gap(7); Head(session.files,size=16)
                    if(session.undone) { Gap(5); Tag("Отменено",color=c.amber) }
                    Gap(6); Metric("Добавлено","${session.inserted}"); Metric("Сверено","${session.matched}")
                    Metric("Пропущено и дублей","${session.skipped}")
                    if (session.errors.isNotBlank()) Hint(session.errors,color=c.amber)
                    if(!session.undone) Link("Показать операции") {
                        ui.history(Filter(ids=l.transactions.filter { it.sessionId==session.id }.mapTo(hashSetOf()) { it.id },title="Из выписки"))
                    }
                }
            }
        }
    }
}
