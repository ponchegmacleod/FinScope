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


import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable fun RemindersPage() {
    val context=LocalContext.current
    val b=book
    val ui=nav
    val model=vm
    val s=b.data.settings
    val prefs by model.device.collectAsStateWithLifecycle()
    var listener by remember { mutableStateOf(false) }
    var allowed by remember { mutableStateOf(false) }
    var section by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        listener=context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
        allowed=NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed=it }
    ScrollPage("Уведомления") {
        Chips(listOf(0,1),section,{ if(it==0)"От банков" else "Напоминания" }) { section=it }
        if(section==0) {
            if(b.demo) NoticeBox("В деморежиме учёт от банков приостановлен")
            CardBox {
                DotIcon(Icons.Outlined.NotificationsActive,c.blue,47); Gap(11)
                Head("Автоматический учёт")
                Gap(8)
                Txt("После вашего согласия Android даст доступ к уведомлениям. FinScope читает текст только у отмеченных ниже приложений.",color=c.quiet)
                Gap(8)
                Hint("Поступления и списания сразу участвуют в расчётах как предварительные. Для подтверждения импортируйте выписку. Уведомления могут приходить с задержкой, без текста или с пропусками.")
                Gap(8)
                Hint("Для точного сопоставления добавьте счёт и последние четыре цифры карты. Служебные сообщения и коды подтверждения пропускаются.")
            }
            CardBox {
                Head("Банковские приложения")
                val selected=prefs?.packages.orEmpty()
                for ((pkg,bank) in knownBankApps) {
                    val title=when(pkg) {
                        "pl.pkobp.iko" -> "PKO Bank Polski · IKO"
                        "com.mobicon.mbank2.belarusbank" -> "М-Банкинг Беларусбанк"
                        else -> "Беларусбанк"
                    }
                    val hasAccount=b.data.accounts.any { it.bankId==bank }
                    Toggle(title,pkg in selected,if(hasAccount) pkg else "Сначала добавьте счёт банка",
                        enabled=!b.demo && (hasAccount || pkg in selected)) { yes ->
                        if (!yes) model.action { vault.selectApps(selected-pkg) }
                        else ui.show { Confirm("Разрешить учёт?", "Читать доступные оповещения приложения «$title» и локально сохранять распознанные операции?",
                            "Разрешить",false) { model.action { vault.selectApps(selected+pkg) } } }
                    }
                }
                Link("Банки и карты") { ui.go(Page.ACCOUNTS) }
                Hair(); Gap(8)
                Tag(when { !listener -> "Нет доступа Android";selected.isEmpty() || b.demo -> "Учёт отключён"; else -> "Доступ включён" },
                    color=if(listener && selected.isNotEmpty() && !b.demo)c.green else c.amber)
                Gap(14)
                MainButton("Настройки доступа Android",Modifier.fillMaxWidth(),Icons.Outlined.Settings,secondary=listener,
                    enabled=listener || selected.isNotEmpty() && !b.demo) {
                    runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                        .onFailure { model.notify("Откройте настройки Android и найдите доступ к уведомлениям") }
                }
            }
            if (b.analysis.portfolio.pending>0)
                NoticeBox("Ожидают сверки · ${b.analysis.portfolio.pending}","Показать все предварительные операции",c.amber) {
                    ui.history(Filter(pending=true))
                }
            Section("Правила распознавания","Создать") { ui.show { NoticeEditor() } }
            if (b.data.noticeRules.isEmpty()) Hint("Если из текста неясно направление, задайте фразу для поступления или списания. Никогда не вводите в правила пароли или коды.")
            else CardBox {
                for(rule in b.data.noticeRules) ItemRow(rule.marker,subtitle=b.data.bank(rule.bankId)?.name,
                    icon=Icons.Outlined.FilterAlt,value=if(rule.ignore)"Пропуск" else if(rule.income)"Доход" else "Расход") {
                    ui.show { NoticeEditor(rule) }
                }
            }
        } else {
            if(!allowed) CardBox {
                Head("Разрешение Android")
                Gap(8); Hint("Чтобы получать напоминания, разрешите приложению показывать уведомления.")
                Gap(12)
                MainButton("Разрешить уведомления",Modifier.fillMaxWidth()) {
                    if(Build.VERSION.SDK_INT>=33) request.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
                }
                Link("Перейти в настройки Android") {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
                }
            }
            CardBox {
                for(kind in AlertKind.entries) {
                    Toggle(kind.title,s.enabled(kind)) { yes ->
                        val flags=AlertKind.entries.filter { if(it==kind) yes else s.enabled(it) }
                        model.setting { it.copy(alerts=flags.joinToString(",") { value -> value.name }) }
                    }
                    if(kind==AlertKind.DUE && s.enabled(kind)) {
                        Chips(listOf(1,3,7),s.reminderDays,{ when(it){1->"За день";3->"За 3 дня";else->"За 7 дней"} }) { value ->
                            model.setting { it.copy(reminderDays=value) }
                        }
                        Gap(10)
                    }
                    if(kind!=AlertKind.STATEMENT) Hair()
                }
            }
            CardBox {
                Toggle("Суммы на экране блокировки",s.showLockAmounts,"Если выключено, показывается только приглашение открыть приложение.") {
                    yes -> model.setting { it.copy(showLockAmounts=yes) }
                }
                Hint("Напоминания рассчитываются на устройстве. Точное время доставки зависит от энергосбережения Android.")
            }
        }
    }
}

@Composable fun NoticeEditor(original: NoticeRule?=null) {
    val model=vm
    val ui=nav
    val b=book
    var bankId by remember { mutableStateOf(original?.bankId ?: PKO) }
    var text by remember { mutableStateOf(original?.marker.orEmpty()) }
    var merchant by remember { mutableStateOf(original?.merchant.orEmpty()) }
    var code by remember { mutableStateOf(original?.currency.orEmpty()) }
    var kind by remember { mutableIntStateOf(if(original?.ignore==true) 2 else if(original?.income==true) 1 else 0) }
    Sheet("Распознавание") {
        Select("Банк",listOf(PKO,BB),bankId,{ b.data.bank(it)?.name ?: if(it==PKO)"PKO Bank Polski" else "Беларусбанк" }) { bankId=it }
        FieldBox("Текст содержит",text) { text=it }
        Gap(8)
        Chips(listOf(0,1,2),kind,{ listOf("Расход","Доход","Пропуск")[it] }) { kind=it }
        if(kind!=2) {
            Gap(6)
            FieldBox("Имя продавца, если нужно",merchant) { merchant=it }
            Select("Если валюта пропущена",listOf("")+isoCodes,code,{ it.ifBlank { "Не подставлять" } }) { code=it }
        }
        Gap(12)
        MainButton("Сохранить",Modifier.fillMaxWidth(),enabled=text.isNotBlank()) {
            val item=NoticeRule(original?.id ?: uid(),bankId,clean(text),kind==1,clean(merchant),code,kind==2)
            model.edit(ui::close) { it.data.copy(noticeRules=it.data.noticeRules.put(item,NoticeRule::id)) }
        }
        if(original!=null) Link("Удалить правило",color=c.red) {
            model.edit(ui::close) { info -> info.data.copy(noticeRules=info.data.noticeRules.filterNot { it.id==original.id }) }
        }
    }
}
