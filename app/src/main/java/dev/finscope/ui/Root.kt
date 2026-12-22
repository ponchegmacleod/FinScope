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


import androidx.activity.compose.BackHandler
import androidx.navigation.compose.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private data class Tab(val page: Page,val title: String,val icon: ImageVector)
private val tabs=listOf(Tab(Page.HOME,"Главная",Icons.Outlined.Home),Tab(Page.HISTORY,"Операции",Icons.Outlined.SwapVert),
    Tab(Page.ANALYTICS,"Аналитика",Icons.Outlined.PieChartOutline),Tab(Page.FORECAST,"Прогноз",Icons.Outlined.Insights),
    Tab(Page.MORE,"Ещё",Icons.Outlined.GridView))

@Composable fun Logo(size: Int=32) {
    val p=c
    Canvas(Modifier.size(size.dp)) {
        fun path(vararg points: Pair<Float,Float>,color: Color) {
            val shape=Path()
            points.forEachIndexed { index,(u,v) ->
                val x=u*this.size.width/50
                val y=v*this.size.height/50
                if(index==0) shape.moveTo(x,y) else shape.lineTo(x,y)
            }
            shape.close()
            drawPath(shape,color)
        }
        path(2f to 14f,3f to 8f,6f to 4f,11f to 2f,49f to 2f,38f to 14f,14f to 14f,14f to 40f,2f to 49f,color=p.mint)
        path(19f to 19f,36f to 19f,26f to 30f,19f to 30f,color=p.ink)
        path(19f to 41f,46f to 15f,46f to 31f,30f to 47f,19f to 47f,color=p.green)
    }
}

@Composable fun FinScopeRoot(model: FinanceVm,activity: MainActivity) {
    val data by model.books.collectAsStateWithLifecycle()
    val prefs by model.device.collectAsStateWithLifecycle()
    val locked by model.locked.collectAsStateWithLifecycle()
    val fatal by model.fatal.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val dark=data?.data?.settings?.theme!="light"
    val protect=locked || prefs?.block!=false || data==null
    val notices=remember { SnackbarHostState() }
    SideEffect { activity.appearance(dark,protect) }
    LaunchedEffect(model) {
        model.messages.collectLatest { message -> notices.showSnackbar(message,duration=SnackbarDuration.Short) }
    }
    FinTheme(dark) {
        CompositionLocalProvider(LocalVm provides model) {
            Box(Modifier.fillMaxSize().background(c.back).statusBarsPadding().navigationBarsPadding().imePadding(),
                contentAlignment=Alignment.TopCenter) {
                val b=data
                when {
                    fatal -> Failed()
                    prefs==null || !locked && b==null -> Loading()
                    locked -> Locked(activity,prefs!!)
                    b!=null -> key(b.dataset) {
                        CompositionLocalProvider(LocalBook provides b) {
                            Box(Modifier.widthIn(max=760.dp).fillMaxSize()) { MainNavigation() }
                            if (!BuildConfig.DEBUG) UpdatePrompt(model.updates)
                        }
                    }
                }
                var loading by remember { mutableStateOf(false) }
                LaunchedEffect(busy) {
                    loading=false
                    if(busy!=null) { delay(330); loading=true }
                }
                if(loading && busy!=null) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha=0.36f)).clickable(
                        interactionSource=null,indication=null) {},contentAlignment=Alignment.Center) {
                        Row(Modifier.background(c.panel,tile).padding(20.dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                            CircularProgressIndicator(Modifier.size(25.dp),color=c.mint,strokeWidth=3.dp)
                            Txt(busy.orEmpty(),weight=FontWeight.Medium)
                        }
                    }
                }
                SnackbarHost(notices,Modifier.align(Alignment.BottomCenter).padding(bottom=74.dp,start=6.dp,end=6.dp))
            }
        }
    }
}
@Composable private fun Failed() {
    val model=vm
    var reset by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(26.dp),
        verticalArrangement=Arrangement.Center) {
        Logo(48); Gap(22); Head("Не удалось открыть хранилище",size=24); Gap(12)
        Txt("Проверьте свободное место и разблокировку устройства. Приложение не заменяет недоступную базу пустой.",color=c.quiet)
        Gap(24); MainButton("Повторить",Modifier.fillMaxWidth()) { model.load() }
        Gap(10)
        if (reset) {
            NoticeBox("Будут удалены все данные приложения","Действие необратимо. Восстановление возможно только из своей резервной копии.",c.red)
            Gap(12)
            MainButton("Удалить данные без восстановления",Modifier.fillMaxWidth(),danger=true) { model.erase() }
            Link("Отмена") { reset=false }
        } else Link("Сбросить хранилище",color=c.red) { reset=true }
    }
}
@Composable private fun Loading() {
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
        Logo(56); Gap(16); Head("FinScope",size=27); Gap(20)
        LinearProgressIndicator(Modifier.width(110.dp).height(3.dp),color=c.mint,trackColor=c.raised)
    }
}
@Composable private fun Locked(activity: MainActivity,config: DeviceSettings) {
    val model=vm
    val pinField=remember { TextFieldState() }
    val pin=pinField.text.toString()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(config.pauseUntil) {
        now=System.currentTimeMillis()
        while(now<config.pauseUntil) { delay(750); now=System.currentTimeMillis() }
    }
    val wait=(config.pauseUntil-now+999)/1000
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.Center,
        horizontalAlignment=Alignment.CenterHorizontally) {
        Logo(50); Gap(20); Head("Вход в FinScope",size=25); Gap(12)
        Hint("Введите PIN приложения")
        Gap(16)
        SecretBox("PIN",pinField)
        Gap(16)
        MainButton(if(wait>0) "Повтор через $wait с" else "Открыть",Modifier.fillMaxWidth(),enabled=pin.length>=6 && wait<=0) {
            model.attempt(pin); pinField.clearText()
        }
        if(config.bio) { Gap(10); MainButton("Биометрия",Modifier.fillMaxWidth(),Icons.Outlined.Fingerprint,secondary=true,
            onClick=activity::promptBiometric) }
    }
}
@Composable private fun BottomBar(active: Page) {
    val ui=nav
    Column(Modifier.fillMaxWidth().background(c.panel)) {
        Hair()
        Row(Modifier.fillMaxWidth().padding(horizontal=3.dp,vertical=6.dp)) {
            for ((page,title,icon) in tabs) {
                val selected=active==page
                val tint=if(selected) c.mint else c.quiet
                Column(Modifier.weight(1f).clip(rounded).semantics { this.selected=selected }
                    .clickable(role=Role.Tab) {
                        if(page==Page.HISTORY && active!=Page.HISTORY) ui.filters=Filter()
                        if(page==Page.ANALYTICS) ui.period=null
                        ui.go(page,true)
                    }.padding(vertical=2.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.width(46.dp).height(31.dp).background(if(selected) tint.copy(alpha=0.12f) else Color.Transparent,CircleShape),
                        contentAlignment=Alignment.Center) { GlyphIcon(icon,null,tint,23) }
                    Gap(2)
                    Txt(title,size=11,color=tint,weight=if(selected) FontWeight.SemiBold else FontWeight.Medium,lines=1)
                }
            }
        }
    }
}
@Composable private fun MainNavigation() {
    val controller=rememberNavController()
    val ui=remember(controller) { Navigation(controller) }
    val entry by controller.currentBackStackEntryAsState()
    val active=entry?.destination?.route?.let { route -> Page.entries.find { it.name==route } } ?: Page.HOME
    val b=book
    val model=vm
    val incoming by model.incoming.collectAsStateWithLifecycle()
    val syncing by model.repo.syncing.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    LaunchedEffect(incoming,busy) {
        if (incoming.isNotEmpty() && busy==null) {
            val list=incoming
            model.incoming.value=emptyList()
            ui.go(Page.IMPORT)
            model.preview(list)
        }
    }
    CompositionLocalProvider(LocalUi provides ui) {
        Column(Modifier.fillMaxSize()) {
            if(b.demo) {
                Row(Modifier.fillMaxWidth().background(c.amber.copy(alpha=0.13f)).clickable { model.switch(false) }
                    .padding(horizontal=19.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
                    Txt("Демонстрационные данные",Modifier.weight(1f),13,c.amber,FontWeight.SemiBold)
                    Txt("Выйти",size=13,color=c.amber,weight=FontWeight.SemiBold)
                }
            }
            if(syncing) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp),color=c.mint)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                NavHost(controller,Page.HOME.name,Modifier.fillMaxSize(),enterTransition={ fadeIn(tween(190)) },
                    exitTransition={ fadeOut(tween(120)) }) {
                    for ((page,draw) in pages) composable(page.name) { draw() }
                    Edition.extension?.let { tools -> composable(Page.EXTENSION.name) { tools.Screen() } }
                }
                if(active!=Page.EXTENSION && active!=Page.HOME) Edition.extension?.let { tools ->
                    Box(Modifier.align(Alignment.BottomEnd).padding(end=17.dp,bottom=15.dp)) { tools.Button() }
                }
            }
            if(tabs.any { it.page==active }) BottomBar(active)
        }
        if (ui.dialog!=null) {
            BackHandler { ui.close() }
            ui.dialog?.invoke()
        }
    }
}
private val pages: Map<Page,@Composable ()->Unit> = mapOf(
    Page.HOME to { Home() },
    Page.RATES to { RatesPage() },
    Page.NOTIFICATIONS to { RemindersPage() },
    Page.SECURITY to { SecurityPage() },
    Page.BACKUP to { BackupPage() },
    Page.MORE to { MorePage() },
    Page.OPTIONS to { OptionsPage() },
    Page.CATEGORIES to { CategoriesPage() },
    Page.RULES to { RulesPage() },
    Page.BUDGETS to { BudgetsPage() },
    Page.GOALS to { GoalsPage() },
    Page.IMPORT to { ImportPage() },
    Page.IMPORT_LOG to { ImportLogPage() },
    Page.ACCOUNTS to { AccountsPage() },
    Page.ANALYTICS to { AnalyticsPage() },
    Page.REPORT to { ReportPage() },
    Page.PLAN to { PlanPage() },
    Page.CALENDAR to { CalendarPage() },
    Page.FORECAST to { ForecastPage() },
    Page.PURCHASE to { PurchasePage() },
    Page.PAYMENTS to { Payments() },
    Page.TRANSFERS to { Transfers() },
    Page.HISTORY to { History() },
)
