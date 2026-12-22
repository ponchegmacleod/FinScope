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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream

fun FinanceVm.analyse(series: Boolean=false)=action(if(series) "Ищем регулярные платежи" else "Обновляем аналитику") {
    repo.change(checkpoint=false,refresh=true) { it.data }
    notify(if(series) "Активных серий · ${current.forecast.active.size}" else "Аналитика пересчитана")
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Composable fun LabDatabase() {
    val b=book
    val model=vm
    val ui=nav
    val store=remember(model) { LabShelf(model.vault) }
    var revision by remember { mutableIntStateOf(0) }
    val shelf by produceState<Shelf?>(null,b,revision) {
        value=withContext(Dispatchers.IO) { runCatching { store.list(b) }.getOrNull() }
    }
    val generator by produceState<dev.finscope.labkit.GenConfig?>(null,b,revision) {
        value=withContext(Dispatchers.IO) { runCatching { store.config(b) }.getOrNull() }
    }
    fun reload() { ui.close(); revision++ }
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if(uri!=null) model.action("Экспортируем JSON") {
            val ledger=current.data
            docs.write(uri) { json.encodeToStream(ledger,it) }
            notify("Тестовая база сохранена")
        }
    }
    val read=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) {
            var next: Ledger?=null
            model.action("Проверяем JSON",done={
                val data=next ?: return@action
                ui.show {
                    Confirm("Заменить текущий набор?",
                        "В файле ${data.accounts.size} сч. и ${data.transactions.size} опер. Предыдущее состояние можно вернуть отменой.",
                        "Импортировать",false) {
                        model.action("Импортируем набор",done=::reload) {
                            repo.replace(data)
                            draft.value=null;report.value=null
                            notify("Тестовые данные загружены")
                        }
                    }
                }
            }) {
                val bytes=docs.content(uri)
                next=try { bytes.inputStream().use { json.decodeFromStream<Ledger>(it).validate() } }
                    catch(_: Exception) { throw UserMessage("Неверная структура JSON или некорректные данные. Текущий набор сохранён") }
            }
        }
    }
    fun create(snapshot: Boolean) {
        ui.show {
            var name by remember { mutableStateOf("") }
            Sheet(if(snapshot) "Создать снимок" else "Новый набор") {
                Hint(if(snapshot) "Снимок останется неизменным при работе с данными."
                    else "Создастся независимая копия текущего набора. Её можно открыть и изменить отдельно.")
                Gap()
                FieldBox("Название",name,limit=64) { name=it }
                Gap()
                MainButton("Создать",Modifier.fillMaxWidth(),enabled=name.isNotBlank()) {
                    model.action("Сохраняем состояние",done=::reload) { store.make(current,name,snapshot) }
                }
            }
        }
    }
    fun activate(item: LabFile) {
        fun applyData() {
            model.action("Загружаем данные",done=::reload) {
                store.activate(repo,item)
                draft.value=null;report.value=null
                notify(if(item.snapshot) "Снимок восстановлен" else "Открыт набор «${item.name}»")
            }
        }
        if(item.snapshot) ui.show {
            Confirm("Восстановить снимок?","Данные снимка «${item.name}» заменят активный набор. Снимок сохранится.",
                "Восстановить",false,::applyData)
        } else applyData()
    }
    ScrollPage("Тестовая база",actions={
        ActionIcon(Icons.AutoMirrored.Outlined.Undo,"Отменить действие",color=c.amber) { model.undo() }
    }) {
        CardBox {
            Tag("Активный набор",color=c.amber); Gap()
            Head(shelf?.let { s -> s.files.find { it.id==s.selected }?.name } ?: "Загрузка…")
            Gap(6)
            Hint("Счета · ${b.data.accounts.size}   Операции · ${b.data.transactions.size}   ${b.today.formatted()}")
            Gap()
            MainButton("Создать снимок",Modifier.fillMaxWidth(),Icons.Outlined.AddAPhoto) { create(true) }
            Gap(9)
            MainButton("Отменить последнее действие",Modifier.fillMaxWidth(),Icons.AutoMirrored.Outlined.Undo,secondary=true) { model.undo() }
        }
        for(snapshot in listOf(false,true)) {
            val rows=shelf?.files.orEmpty().filter { it.snapshot==snapshot }
            Section(if(snapshot) "Снимки" else "Наборы","Создать") { create(snapshot) }
            CardBox {
                if(rows.isEmpty()) Hint(if(snapshot) "Сохраните снимок перед экспериментом." else "Нет доступных наборов.")
                rows.forEach { item ->
                    val active=item.id==shelf?.selected
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        ItemRow(item.name,subtitle=if(active) "Открыт сейчас" else "${item.day.formatted()} · ${item.count} опер.",
                            icon=if(active) Icons.Outlined.CheckCircle else if(snapshot) Icons.Outlined.Restore else Icons.Outlined.Storage,
                            tint=if(active) c.mint else c.quiet,modifier=Modifier.weight(1f),
                            onClick=if(active) null else ({ activate(item) }))
                        if(!active) ActionIcon(Icons.Outlined.DeleteOutline,"Удалить ${item.name}",color=c.quiet) {
                            ui.show {
                                Confirm("Удалить «${item.name}»?","Удаление этой копии необратимо. Активные данные сохранятся.") {
                                    model.action("Удаляем копию",done=::reload) { store.remove(current,item) }
                                }
                            }
                        }
                    }
                }
                if(!snapshot) Hint("Нажмите на набор, чтобы открыть его. Перед переключением текущий набор сохраняется автоматически.")
            }
        }
        Section("Перенос данных")
        CardBox {
            ItemRow("Экспорт в JSON",subtitle="Открытый файл без шифрования",icon=Icons.Outlined.FileUpload,chevron=true) {
                ui.show {
                    Confirm("Сохранить открытый JSON?","Файл содержит операции, счета и настройки. Используйте его только для тестовых данных.",
                        "Продолжить",false) { export.launch("FinScope-LAB-${b.today.date()}.json") }
                }
            }
            ItemRow("Импорт из JSON",subtitle="Проверить и заменить активный набор",icon=Icons.Outlined.FileDownload,chevron=true) {
                read.launch(arrayOf("application/json","text/plain","application/octet-stream"))
            }
        }
        Section("Перерасчёт")
        CardBox {
            ItemRow("Перегенерировать историю",subtitle=generator?.let { "${it.scene.title} · seed ${it.seed}" },icon=Icons.Outlined.Casino,chevron=true) {
                val cfg=generator
                if(cfg==null) ui.extra="generator" else ui.show {
                    Confirm("Создать историю заново?","Используем последние параметры генератора. Можно будет отменить этот шаг.",
                        "Создать",false) { model.generate(cfg,::reload) }
                }
            }
            ItemRow("Пересчитать аналитику",subtitle="Сравнение до и после в инспекторе",icon=Icons.Outlined.QueryStats,chevron=true) {
                model.analyse()
            }
            ItemRow("Пересчитать категории",subtitle="Сохранить ручные исправления",icon=Icons.Outlined.Category,chevron=true) {
                model.edit(label="Назначаем категории",done={model.notify("Категории обновлены")}) { it.data.recategorized() }
            }
            ItemRow("Найти регулярные платежи",subtitle="Повторить поиск с учётом ручных правил",icon=Icons.Outlined.Autorenew,chevron=true) {
                model.analyse(true)
            }
        }
        Section("Сброс")
        CardBox {
            ItemRow("Сбросить настройки",subtitle="Вернуть исходные параметры LAB",icon=Icons.Outlined.SettingsBackupRestore,chevron=true) {
                ui.show {
                    Confirm("Сбросить настройки?",
                        "Сбросятся параметры текущего набора, выбор банковских приложений и обновление курсов. PIN и защита экрана сохранятся.",
                        "Сбросить") {
                        model.action("Сбрасываем настройки") {
                            repo.change { it.data.copy(settings=UserSettings()) }
                            vault.rates(true); vault.selectApps(emptySet()); vault.mark(emptySet())
                            notify("Настройки сброшены")
                        }
                    }
                }
            }
            ItemRow("Очистить тестовую базу",subtitle="Только активный набор",icon=Icons.Outlined.DeleteSweep,tint=c.red,chevron=true) {
                ui.show {
                    Confirm("Очистить базу?","Счета, операции и настройки этого набора будут удалены. Снимки и другие наборы сохранятся.",
                        "Очистить") {
                        model.action("Очищаем набор",done=::reload) {
                            repo.replace(Ledger())
                            draft.value=null;report.value=null
                            notify("База очищена")
                        }
                    }
                }
            }
        }
    }
}
