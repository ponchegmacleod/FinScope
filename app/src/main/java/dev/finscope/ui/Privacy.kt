package dev.finscope.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.*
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


import android.app.NotificationManager
import android.net.Uri
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.io.ByteArrayOutputStream

private fun Context.activity(): MainActivity?=when(this) {
    is MainActivity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
@Composable fun SecurityPage() {
    val model=vm
    val ui=nav
    val activity=LocalContext.current.activity()
    val device by model.device.collectAsStateWithLifecycle()
    val s=device ?: return
    ScrollPage("Безопасность") {
        CardBox {
            Head("Вход в приложение")
            Gap(10)
            ItemRow("PIN приложения",subtitle=if(s.pin) "Включён · изменить" else "Задать свой PIN",icon=Icons.Outlined.Pin,chevron=true) {
                ui.show { PinEditor(s.pin,false) }
            }
            if (s.pin) {
                Hair()
                Toggle("Биометрия",s.bio,"Используйте отпечаток или другой сильный способ, доступный в Android.") { yes ->
                    if(yes && activity?.canUseBio()!=true) model.notify("Сильная биометрия не настроена или недоступна на устройстве")
                    else model.action { vault.protection(s.block,s.delay,yes) }
                }
                Select("Автоблокировка при выходе",listOf(0,15,30,60,120,300,900),s.delay,{
                    when { it==0 -> "Сразу"; it<60 -> "Через $it с"; else -> "Через ${it/60} мин" }
                }) { seconds -> model.action { vault.protection(s.block,seconds,s.bio) } }
                Gap(8)
                MainButton("Заблокировать сейчас",Modifier.fillMaxWidth(),Icons.Outlined.Lock,secondary=true) { model.locked.value=true }
                Link("Отключить PIN и биометрию",color=c.red) { ui.show { PinEditor(true,true) } }
            } else Hint("Для входа по биометрии сначала задайте PIN FinScope. Не используйте код от банка или карты.")
        }
        CardBox {
            Head("Конфиденциальность"); Gap(6)
            Toggle("Запретить снимки экрана",s.block,"В недавних приложениях включена защита содержимого.") { value ->
                model.action { vault.protection(value,s.delay,s.bio) }
            }
            Hair()
            ItemRow("Резервная копия",subtitle="С отдельным паролем",icon=Icons.Outlined.EnhancedEncryption,chevron=true) { ui.go(Page.BACKUP) }
            Gap(5)
            Hint("На устройстве используется зашифрованная база. Ключ защищён Android Keystore. При удалении приложения без своей копии восстановление невозможно.")
        }
        MainButton("Удалить все данные",Modifier.fillMaxWidth(),Icons.Outlined.DeleteForever,danger=true) {
            ui.show { EraseConfirmation(s.pin) }
        }
        Hint("Очистка всех баз, деморежима, настроек и локальных снимков этого приложения. Файлы, которые вы сохранили отдельно, останутся у вас.")
    }
}

@Composable private fun EraseConfirmation(pinEnabled: Boolean) {
    val model=vm
    val ui=nav
    var word by remember { mutableStateOf("") }
    val pinField=remember { TextFieldState() }
    val pin=pinField.text.toString()
    Sheet("Стереть данные?",privateSheet=true) {
        NoticeBox("Восстановить можно только из сохранённой копии","Для подтверждения напишите УДАЛИТЬ",c.red)
        Gap(8)
        FieldBox("Подтверждение",word) { word=it }
        if(pinEnabled) SecretBox("PIN приложения",pinField)
        Gap(16)
        MainButton("Стереть безвозвратно",Modifier.fillMaxWidth(),danger=true,
            enabled=word.trim().uppercase(ru)=="УДАЛИТЬ" && (!pinEnabled || pin.length>=6)) {
            model.action("Проверяем",done={ ui.go(Page.HOME,true);model.erase() }) {
                if(pinEnabled) ensure(vault.verify(pin.toCharArray()),"Неверный PIN или временная блокировка")
            }
        }
        Link("Отмена") { ui.close() }
    }
}

@Composable private fun PinEditor(existing: Boolean,remove: Boolean) {
    val model=vm
    val ui=nav
    val oldField=remember { TextFieldState() }
    val old=oldField.text.toString()
    val firstField=remember { TextFieldState() }
    val first=firstField.text.toString()
    val secondField=remember { TextFieldState() }
    val second=secondField.text.toString()
    Sheet(if(remove)"Отключить PIN" else "Защита PIN-кодом",privateSheet=true) {
        Hint("PIN FinScope используется только для входа в это приложение. Не указывайте данные банковских карт.")
        Gap(12)
        if (existing) SecretBox("Действующий PIN приложения",oldField)
        if(!remove) {
            SecretBox("Новый PIN · 6–12 цифр",firstField)
            SecretBox("Повторите PIN",secondField)
            if(second.isNotEmpty() && first!=second) Hint("Цифры не совпадают",color=c.amber)
        }
        Gap(14)
        MainButton(if(remove)"Отключить" else "Сохранить PIN",Modifier.fillMaxWidth(),danger=remove,
            enabled=(!existing || old.length>=6) && (remove || first.length>=6 && first==second)) {
            model.action("Сохраняем защиту",ui::close) {
                if (existing) ensure(vault.verify(old.toCharArray()),"Неверный PIN или временная блокировка")
                vault.setPin(if(remove) null else first.toCharArray())
                notify(if(remove) "PIN отключён" else "PIN установлен")
            }
        }
    }
}
@Composable fun BackupPage() {
    val model=vm
    val ui=nav
    val b=book
    val backup=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if(uri!=null) ui.show { ArchivePassword(uri,false) }
    }
    val restore=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) ui.show { ArchivePassword(uri,true) }
    }
    val csv=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if(uri!=null) model.action("Экспортируем") {
            docs.write(uri) { current.data.writeCsv(it) }
            notify("CSV сохранён")
        }
    }
    ScrollPage("Копии и экспорт") {
        CardBox {
            DotIcon(Icons.Outlined.Shield,c.mint,48)
            Gap(13);Head("Зашифрованная копия")
            Gap(9)
            Txt("Счета, карты, история, бюджеты, шаблоны, настройки расчёта и курсы. PIN и системные разрешения в копию не входят.",color=c.quiet)
            Gap(10)
            Hint("В копию попадает только открытая сейчас база. Для восстановления нужен пароль, который вы зададите при создании.")
            Gap(17)
            MainButton("Сохранить копию",Modifier.fillMaxWidth(),Icons.Outlined.Save) { backup.launch("FinScope-${b.today.date()}.finscope") }
            Gap(9)
            MainButton("Восстановить",Modifier.fillMaxWidth(),Icons.Outlined.Restore,secondary=true) { restore.launch(arrayOf("*/*")) }
        }
        CardBox {
            Head("Экспорт операций в CSV"); Gap(7)
            Hint("Таблица содержит суммы и сведения об операциях в открытом виде. Для переноса всех данных используйте копию.")
            Gap(15)
            MainButton("Экспортировать CSV",Modifier.fillMaxWidth(),Icons.Outlined.FileUpload,secondary=true) {
                ui.show { Confirm("CSV без шифрования","Выберите приватное место хранения. Файл будет доступен любому, у кого есть к нему доступ.","Выбрать место",false) {
                    csv.launch("FinScope-${b.today.date()}.csv")
                } }
            }
        }
    }
}
@Composable private fun ArchivePassword(uri: Uri,restore: Boolean) {
    val model=vm
    val ui=nav
    val passwordField=remember { TextFieldState() }
    val password=passwordField.text.toString()
    val againField=remember { TextFieldState() }
    val again=againField.text.toString()
    var error by remember { mutableStateOf("") }
    LaunchedEffect(password) { error="" }
    Sheet(if(restore) "Открыть копию" else "Пароль копии",privateSheet=true) {
        Hint(if(restore) "Укажите пароль резервной копии. Перед заменой базы можно будет проверить количество записей." else
            "Минимум 10 символов. Сохраните пароль в безопасном месте отдельно от файла. FinScope его не запоминает.")
        Gap(9)
        SecretBox("Пароль копии",passwordField,numeric=false)
        if(!restore) SecretBox("Повторите пароль",againField,numeric=false)
        Gap(12)
        if(error.isNotBlank()) { Hint(error,color=c.red); Gap(9) }
        MainButton(if(restore)"Проверить копию" else "Зашифровать и сохранить",Modifier.fillMaxWidth(),
            enabled=password.length>=10 && (restore || again==password)) {
            val chars=password.toCharArray()
            var loaded: Ledger?=null
            var failure=false
            model.action(if(restore)"Проверяем файл" else "Шифруем копию",done={
                when {
                    failure -> error=if(restore)"Неверный пароль или файл повреждён. Текущая база не изменена." else "Ошибка записи. Проверьте доступ и свободное место."
                    restore && loaded!=null -> {
                        val l=loaded!!
                        ui.show { Confirm("Заменить текущую базу?",
                            "В копии счетов · ${l.accounts.size}, операций · ${l.transactions.size}. Текущие записи будут заменены.",
                            "Восстановить") {
                            model.action("Восстанавливаем",done={ ui.go(Page.HOME,true) }) {
                                repo.replace(l)
                                draft.value=null;report.value=null
                                notify("Копия восстановлена")
                            }
                        } }
                    }
                    else -> { ui.close();model.notify("Зашифрованная копия сохранена") }
                }
            }) {
                try {
                    if(restore) loaded=SecureArchive.open(docs.content(uri),chars)
                    else {
                        val bytes=SecureArchive.seal(current.data,chars)
                        docs.write(uri) { it.write(bytes) }
                    }
                } catch (_:Exception) { failure=true }
                finally { chars.fill('\u0000') }
            }
        }
    }
}
