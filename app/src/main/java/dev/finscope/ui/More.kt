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


private data class Entry(val title: String,val page: Page,val icon: ImageVector)

@Composable fun MorePage() {
    val ui=nav
    val b=book
    val model=vm
    ScrollPage("Ещё",back=false) {
        Edition.extension?.Entry()
        val sections=listOf(
            "Деньги и счета" to listOf(
                Entry("Банки и счета",Page.ACCOUNTS,Icons.Outlined.AccountBalanceWallet),
                Entry("Импорт выписок",Page.IMPORT,Icons.Outlined.FileDownload),
                Entry("История импорта",Page.IMPORT_LOG,Icons.Outlined.History),
                Entry("Свои переводы",Page.TRANSFERS,Icons.Outlined.SwapHoriz),
                Entry("Курсы валют",Page.RATES,Icons.Outlined.CurrencyExchange)),
            "Планирование" to listOf(
                Entry("Бюджеты",Page.BUDGETS,Icons.Outlined.Speed),
                Entry("Накопления",Page.GOALS,Icons.Outlined.Savings),
                Entry("Регулярные платежи",Page.PAYMENTS,Icons.Outlined.EventRepeat),
                Entry("Дневной бюджет",Page.PLAN,Icons.Outlined.Today),
                Entry("Финансовый отчёт",Page.REPORT,Icons.Outlined.Assessment)),
            "Управление" to listOf(
                Entry("Категории",Page.CATEGORIES,Icons.Outlined.Category),
                Entry("Правила и продавцы",Page.RULES,Icons.Outlined.AutoFixHigh),
                Entry("Уведомления",Page.NOTIFICATIONS,Icons.Outlined.NotificationsNone),
                Entry("Копии и экспорт",Page.BACKUP,Icons.Outlined.Backup),
                Entry("Безопасность",Page.SECURITY,Icons.Outlined.Shield),
                Entry("Настройки",Page.OPTIONS,Icons.Outlined.Settings))
        )
        for ((i,group) in sections.withIndex()) {
            Head(group.first)
            CardBox(pad=13) {
                for ((j,item) in group.second.withIndex()) {
                    if(j!=0) Hair()
                    val label=when(item.page) {
                        Page.ACCOUNTS -> b.data.accounts.size.toString()
                        Page.IMPORT_LOG -> b.data.sessions.size.toString()
                        Page.RATES -> b.code
                        else -> null
                    }
                    ItemRow(item.title,icon=item.icon,tint=when(i){0->c.mint;1->c.blue;else->tone(0xFFBAA0FF)},
                        value=label,valueColor=c.quiet,chevron=true) { ui.go(item.page) }
                }
            }
        }
        CardBox(tap={ model.switch(!b.demo) }) {
            ItemRow(if(b.demo) "Выйти из демо" else "Демонстрационный режим",subtitle="Отдельная база с вымышленной историей",
                icon=Icons.Outlined.PlayCircleOutline,tint=c.amber,chevron=true)
        }
        Hint("FinScope · ${BuildConfig.VERSION_NAME}",Modifier.align(Alignment.CenterHorizontally))
    }
}
@Composable fun OptionsPage() {
    val model=vm
    val b=book
    val ui=nav
    val s=b.data.settings
    val device by model.device.collectAsStateWithLifecycle()
    ScrollPage("Настройки") {
        CardBox {
            Head("Оформление"); Gap(9)
            Chips(listOf("dark","light"),s.theme,{ if(it=="dark") "Тёмная" else "Светлая" }) { choice -> model.setting { it.copy(theme=choice) } }
            Gap(12)
            Toggle("Скрыть суммы",s.hideAmounts,"В том числе в графиках и рекомендациях") { flag ->
                model.setting { it.copy(hideAmounts=flag) }
            }
        }
        CardBox {
            ItemRow("Расчёт бюджета",subtitle="Период, резерв, дата зарплаты",icon=Icons.Outlined.Calculate,chevron=true) { ui.show { PlanSettings() } }
            if(!Edition.lab) Toggle("Автоматически обновлять курсы",device?.autoRates==true,
                "Запрашиваются справочники, коды валют и даты. История операций не передаётся.") { active ->
                model.action { vault.rates(active); if(active && !current.demo) refresh(true) }
            }
            ItemRow("Уведомления",subtitle="Сбор операций и напоминания",icon=Icons.Outlined.NotificationsNone,chevron=true) { ui.go(Page.NOTIFICATIONS) }
            ItemRow("Приватность и блокировка",icon=Icons.Outlined.Lock,chevron=true) { ui.go(Page.SECURITY) }
        }
        CardBox {
            Head("О FinScope")
            if(!BuildConfig.DEBUG) {
                val updates=vm.updates
                Link("Проверить обновления") { updates.checkForUpdate(manual=true) }
            }
            Gap(8)
            Txt("Версия ${BuildConfig.VERSION_NAME}",size=14)
            Gap(6)
            Hint("Личный учёт на устройстве. Курсы НБРБ, NBP и ЕЦБ справочные. Расчёты зависят от полноты данных. Для сверки используйте выписки.")
            Gap(12)
            Hint("Прямое подключение к счетам Беларусбанка и PKO не настроено. Учёт через уведомления доступен только с разрешения.")
            Gap(10)
            Link("Показать демо") { model.switch(true) }
        }
    }
}

@Composable fun CategoriesPage() {
    val b=book
    val ui=nav
    val categories=b.data.categories
    var search by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Top("Категории",true,actions={
            ActionIcon(Icons.Outlined.Add,"Добавить категорию",color=c.mint,filled=true) { ui.show { CategoryEditor() } }
        })
        Box(Modifier.padding(horizontal=17.dp)) { FieldBox("Поиск по категориям",search) { search=it } }
        val ordered=remember(categories,search) {
            val groups=categories.groupBy { it.parentId }
            groups[null].orEmpty().flatMap { cat -> listOf(cat)+groups[cat.id].orEmpty() }
                .filter { it.name.contains(search,true) }
        }
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=17.dp,end=17.dp,top=10.dp,bottom=80.dp)) {
            items(ordered,key={it.id}) { cat ->
                ItemRow(cat.name,subtitle=cat.parentId?.let { b.data.category(it).name },icon=iconOf(cat.icon),tint=tone(cat.color),
                    chevron=true,modifier=if(cat.parentId!=null) Modifier.padding(start=23.dp) else Modifier) { ui.show { CategoryEditor(cat) } }
                Hair()
            }
        }
    }
}
@Composable private fun CategoryEditor(item: Category?=null) {
    val b=book
    val model=vm
    val ui=nav
    val l=b.data
    var name by remember { mutableStateOf(item?.name.orEmpty()) }
    var parent by remember { mutableStateOf(item?.parentId) }
    var icon by remember { mutableStateOf(item?.icon ?: "basket") }
    var color by remember { mutableLongStateOf(item?.color ?: 0xFF65E6B4) }
    val builtIn=item!=null && standardCategories().any { it.id==item.id }
    val hasChildren=item!=null && l.categories.any { it.parentId==item.id }
    Sheet(if(item==null) "Новая категория" else "Категория") {
        DotIcon(iconOf(icon),tone(color),52); Gap(9)
        FieldBox("Название",name,limit=55) { name=it }
        if(!hasChildren && !builtIn) Select("Родитель",listOf(null)+l.categories.filter { it.parentId==null && it.id!=item?.id }.map { it.id },
            parent,{ id -> id?.let { l.category(it).name } ?: "Самостоятельная категория" }) { parent=it }
        Gap(8); Hint("Цвет"); Gap(8)
        ColorChoice(standardCategories().map { it.color }.distinct(),color) { color=it }
        Gap(13); Hint("Значок")
        for (row in standardCategories().distinctBy { it.icon }.chunked(6)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                for (cat in row) ActionIcon(iconOf(cat.icon),cat.name,color=if(cat.icon==icon) tone(color) else c.quiet,filled=icon==cat.icon) {
                    icon=cat.icon
                }
            }
        }
        Gap(15)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=name.isNotBlank()) {
            val value=Category(item?.id ?: uid(),clean(name),color,icon,parent)
            model.edit(ui::close) { it.data.copy(categories=it.data.categories.put(value,Category::id)) }
        }
        if(item!=null) {
            Link("Показать операции") { ui.history(Filter(categoryId=item.id)) }
            if(!builtIn && !hasChildren) Link("Удалить категорию",color=c.red) {
                ui.show { Confirm("Удалить категорию?","Операции останутся в «Прочих расходах». Лимит и правила этой категории будут сняты.") {
                    model.edit { info ->
                        val d=info.data
                        d.copy(categories=d.categories.filterNot { it.id==item.id },
                            transactions=d.transactions.map { if(it.categoryId==item.id) it.copy(categoryId="other") else it },
                            splits=d.splits.map { if(it.categoryId==item.id) it.copy(categoryId="other") else it },
                            recurring=d.recurring.map { if(it.categoryId==item.id) it.copy(categoryId="other") else it },
                            merchants=d.merchants.filterNot { it.categoryId==item.id },rules=d.rules.filterNot { it.categoryId==item.id },
                            budgets=d.budgets.filterNot { it.categoryId==item.id })
                    }
                } }
            }
        }
    }
}
@Composable fun RulesPage() {
    val ui=nav
    val b=book
    val model=vm
    val l=b.data
    var mode by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Top("Правила",true,actions={
            ActionIcon(Icons.Outlined.Refresh,"Повторить анализ") {
                ui.show { Confirm("Пересчитать категории?","Ручные исправления сохранятся. Для остальных записей применим актуальные правила.","Пересчитать",false) {
                    model.edit(label="Определяем категории") { it.data.recategorized() }
                } }
            }
            ActionIcon(Icons.Outlined.Add,"Добавить правило",color=c.mint,filled=true) { ui.show { RuleEditor(dictionary=mode==1) } }
        })
        Column(Modifier.padding(horizontal=17.dp)) {
            Chips(listOf(0,1),mode,{ if(it==0)"Мои правила" else "Продавцы · ${l.merchants.size}" }) { mode=it;search="" }
            Gap(6)
            FieldBox("Поиск",search) { search=it }
        }
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=17.dp,end=17.dp,top=10.dp,bottom=80.dp)) {
            if(mode==0) {
                item { Hint("Сначала применяем последнее подходящее правило, затем MCC и словарь продавцов. Для старых операций нажмите обновление.");Gap(10) }
                if(l.rules.isEmpty()) item {
                    Blank("Личных правил ещё нет","Исправьте категорию операции или задайте текст для поиска.",
                        Icons.Outlined.AutoFixHigh,"Новое правило") { ui.show { RuleEditor(false) } }
                }
                items(l.rules.asReversed().filter { it.contains.contains(search,true) || it.mcc.contains(search) },key={it.id}) { rule ->
                    val cat=l.category(rule.categoryId)
                    ItemRow(rule.contains.ifBlank { "Любой получатель" },subtitle=cat.name+if(rule.mcc.isBlank())"" else " · MCC ${rule.mcc}",
                        icon=iconOf(cat.icon),tint=tone(cat.color),chevron=true) { ui.show { RuleEditor(false,rule) } }
                    Hair()
                }
            } else {
                items(l.merchants.filter { it.pattern.contains(search,true) },key={it.id}) { item ->
                    val cat=l.category(item.categoryId)
                    ItemRow(item.pattern,subtitle=cat.name,icon=iconOf(cat.icon),tint=tone(cat.color),chevron=true) {
                        ui.show { RuleEditor(true,merchant=item) }
                    }
                    Hair()
                }
            }
        }
    }
}
@Composable private fun RuleEditor(dictionary: Boolean,rule: CategorizationRule?=null,merchant: Merchant?=null) {
    val b=book
    val model=vm
    val ui=nav
    var pattern by remember { mutableStateOf(rule?.contains ?: merchant?.pattern.orEmpty()) }
    var mcc by remember { mutableStateOf(rule?.mcc.orEmpty()) }
    var cat by remember { mutableStateOf(rule?.categoryId ?: merchant?.categoryId ?: "food") }
    Sheet(if(dictionary) "Продавец" else "Правило") {
        FieldBox(if(dictionary) "Слово или фраза" else "Название или описание содержит",pattern) { pattern=it }
        if(!dictionary) FieldBox("MCC, если важен",mcc,keyboard=KeyboardType.Number,limit=4) { mcc=it.filter(Char::isDigit) }
        Select("Категория",b.data.categories.map { it.id },cat,{ b.data.category(it).name }) { cat=it }
        Gap(15)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=(normalize(pattern).isNotBlank() || mcc.length==4) && (mcc.isBlank() || mcc.length==4)) {
            val word=clean(pattern)
            model.edit(ui::close) { info ->
                val data=info.data
                if(dictionary) data.copy(merchants=data.merchants.put(Merchant(merchant?.id ?: uid(),word,cat,word),Merchant::id))
                else data.copy(rules=data.rules.put(CategorizationRule(rule?.id ?: uid(),word,cat,mcc),CategorizationRule::id))
            }
        }
        if(rule!=null || merchant!=null) Link("Удалить",color=c.red) {
            ui.show { Confirm("Удалить правило?","Ранее присвоенные категории сохранятся.") {
                model.edit { info -> info.data.copy(rules=info.data.rules.filterNot { it.id==rule?.id },
                    merchants=info.data.merchants.filterNot { it.id==merchant?.id }) }
            } }
        }
    }
}
