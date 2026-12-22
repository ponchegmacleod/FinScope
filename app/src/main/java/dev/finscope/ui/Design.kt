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


import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.navigation.NavHostController

val ru=Locale.forLanguageTag("ru-RU")
fun Long.dateLabel(year: Boolean=false)=date().format(DateTimeFormatter.ofPattern(if(year) "d MMM yyyy" else "d MMM",ru)).replace(".","")
fun YearMonth.label(full: Boolean=true)=atDay(1).format(DateTimeFormatter.ofPattern(if(full) "LLLL yyyy" else "LLL",ru))
    .replace(".","").replaceFirstChar { it.uppercase() }
fun Long.formatted()=date().format(DateTimeFormatter.ofPattern("dd.MM.yyyy",ru))
fun Int.timeLabel()=if(this<0) "" else LocalTime.of(this/60,this%60).format(DateTimeFormatter.ofPattern("HH:mm"))
fun LocalDate.end()=YearMonth.from(this).last()
fun Long.dayTitle(day: Long)=when(this) { day -> "Сегодня"; day-1 -> "Вчера"; day+1 -> "Завтра"; else -> dateLabel(month().year!=day.month().year) }

@Immutable data class Palette(
    val dark: Boolean=true,val back: Color=Color(0xFF0B0F17),val panel: Color=Color(0xFF141B27),
    val raised: Color=Color(0xFF1B2433),val ink: Color=Color(0xFFF4F7FA),val quiet: Color=Color(0xFF98A5B8),
    val mint: Color=Color(0xFF65E6B4),val green: Color=Color(0xFF46D69B),val red: Color=Color(0xFFFF737A),
    val amber: Color=Color(0xFFF5B955),val blue: Color=Color(0xFF91B7FF),val onMint: Color=Color(0xFF0C291F),
    val line: Color=Color(0xFF293444)
)
val dayPalette=Palette(false, Color(0xFFF0F4F6), Color.White,Color(0xFFEBF0F5),Color(0xFF162338),Color(0xFF536476),
    Color(0xFF007756),Color(0xFF007A55),Color(0xFFBA384B),Color(0xFF935800),Color(0xFF3666B1),Color.White,Color(0xFFDCE3EA))
val LocalPalette=staticCompositionLocalOf { Palette() }
val c: Palette @Composable get()=LocalPalette.current
val LocalBook=compositionLocalOf<Book> { error("Book") }
val LocalVm=staticCompositionLocalOf<FinanceVm> { error("FinanceVm") }
val LocalUi=staticCompositionLocalOf<Navigation> { error("Navigation") }
val book: Book @Composable get()=LocalBook.current
val vm: FinanceVm @Composable get()=LocalVm.current
val nav: Navigation @Composable get()=LocalUi.current
val tile=RoundedCornerShape(22.dp)
val rounded=RoundedCornerShape(16.dp)
val smallShape=RoundedCornerShape(12.dp)

enum class Page { HOME, HISTORY, ANALYTICS, FORECAST, MORE, ACCOUNTS, IMPORT, IMPORT_LOG, NOTIFICATIONS,
    CATEGORIES, RULES, RATES, BUDGETS, GOALS, BACKUP, SECURITY, OPTIONS, REPORT, PAYMENTS, CALENDAR, TRANSFERS,
    PURCHASE, PLAN, EXTENSION }
data class Filter(val search: String="",val bankId: String?=null,val accountId: String?=null,val categoryId: String?=null,
    val code: String?=null,val kind: Kind?=null,val start: Long?=null,val end: Long?=null,
    val ids: Set<String>?=null,val pending: Boolean=false,val title: String="")
data class Detail(val name: String,val formula: String="",val result: String="",val range: LongRange?=null,
    val ids: Set<String>?=null,val note: String="",val confidence: Int?=null,val accountId: String?=null,
    val plan: SpendingPlan?=null,val lines: List<Pair<String,String>> = emptyList(),
    val balance: Boolean=false,val payments: List<Due>?=null,val categoryId: String?=null,
    val items: List<Transaction>?=null,val seriesId: String?=null)

interface Extensions {
    @Composable fun Button()
    @Composable fun Entry()
    @Composable fun Screen()
    @Composable fun Inspector(detail: Detail)
}

@Stable class Navigation(val controller: NavHostController) {
    var dialog by mutableStateOf<(@Composable ()->Unit)?>(null)
    var filters by mutableStateOf(Filter())
    var period by mutableStateOf<YearMonth?>(null)
    var returnToImport by mutableStateOf(false)
    var extra by mutableStateOf("main")
    val expectedIncome=mutableStateOf(false)
    fun show(content: @Composable ()->Unit) { dialog=content }
    fun close() { dialog=null }
    fun go(page: Page,tab: Boolean=false) {
        close()
        if (page==Page.EXTENSION) extra="main"
        if(tab && page!=Page.FORECAST) expectedIncome.value=false
        controller.navigate(page.name) {
            if(tab) popUpTo(Page.HOME.name)
            launchSingleTop=true
        }
    }
    fun history(filter: Filter) { filters=filter; go(Page.HISTORY) }
    fun back() {
        if(dialog!=null) close()
        else if(controller.currentDestination?.route==Page.EXTENSION.name && extra!="main") extra="main"
        else controller.popBackStack()
    }
    fun inspect(info: Detail,alternative: (()->Unit)?=null) {
        if (Edition.lab) show { Edition.extension?.Inspector(info) } else alternative?.invoke()
    }
}
@Composable fun FinTheme(dark: Boolean,content: @Composable ()->Unit) {
    val p=if (dark) Palette() else dayPalette
    val scheme=(if(dark) darkColorScheme() else lightColorScheme()).copy(
        primary=p.mint,onPrimary=p.onMint,secondary=p.blue,background=p.back,onBackground=p.ink,
        surface=p.panel,onSurface=p.ink,surfaceVariant=p.raised,onSurfaceVariant=p.quiet,
        surfaceContainer=p.panel,surfaceContainerHigh=p.raised,surfaceContainerHighest=p.raised,outline=p.quiet,
        outlineVariant=p.line,error=p.red,primaryContainer=p.raised,onPrimaryContainer=p.mint,
        secondaryContainer=p.raised,onSecondaryContainer=p.ink
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme=scheme,content=content)
    }
}

fun iconOf(key: String) = when(key) {
    "basket" -> Icons.Outlined.ShoppingCart
    "cafe" -> Icons.Outlined.Restaurant
    "home" -> Icons.Outlined.Home
    "bolt" -> Icons.Outlined.Bolt
    "fuel" -> Icons.Outlined.LocalGasStation
    "car" -> Icons.Outlined.DirectionsCar
    "bus" -> Icons.Outlined.DirectionsBus
    "taxi" -> Icons.Outlined.LocalTaxi
    "shirt" -> Icons.Outlined.Checkroom
    "heart" -> Icons.Outlined.FavoriteBorder
    "health" -> Icons.Outlined.LocalPharmacy
    "phone" -> Icons.Outlined.Smartphone
    "repeat" -> Icons.Outlined.Repeat
    "movie" -> Icons.Outlined.Movie
    "bag" -> Icons.Outlined.ShoppingBag
    "flight" -> Icons.Outlined.Flight
    "shield" -> Icons.Outlined.Shield
    "credit" -> Icons.Outlined.CreditCard
    "bank" -> Icons.Outlined.AccountBalance
    "percent" -> Icons.Outlined.Percent
    "people" -> Icons.Outlined.People
    "gift" -> Icons.Outlined.CardGiftcard
    "glass" -> Icons.Outlined.LocalBar
    "brief" -> Icons.Outlined.WorkOutline
    "income" -> Icons.Outlined.SouthWest
    "back" -> Icons.Outlined.Replay
    "swap" -> Icons.Outlined.SwapHoriz
    else -> Icons.Outlined.MoreHoriz
}
@Composable fun tone(argb: Long): Color {
    val value=Color(argb)
    return if(c.dark) value else lerp(value,Color.Black,0.35f)
}
fun Modifier.tappable(tap: (()->Unit)?): Modifier = if(tap!=null) clickable(onClick=tap) else this
@Composable fun Txt(text: String,modifier: Modifier=Modifier,size: Int=15,color: Color=c.ink,weight: FontWeight=FontWeight.Normal,
                    lines: Int=Int.MAX_VALUE,align: TextAlign?=null) {
    Text(text,modifier,color=color,fontSize=size.sp,lineHeight=(size+if(size>=18) 5 else 4).sp,fontWeight=weight,
        maxLines=lines,overflow=TextOverflow.Ellipsis,textAlign=align,letterSpacing=(if(size>22) -0.5 else 0.0).sp)
}
@Composable fun Hint(text: String,modifier: Modifier=Modifier,color: Color=c.quiet)=Txt(text,modifier,13,color)
@Composable fun Head(text: String,modifier: Modifier=Modifier,size: Int=18)=Txt(text,modifier,size,c.ink,FontWeight.SemiBold)
@Composable fun Gap(height: Int=12) { Spacer(Modifier.height(height.dp)) }
@Composable fun Hair() { Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line.copy(alpha=0.68f))) }
@Composable fun GlyphIcon(icon: ImageVector,desc: String?=null,color: Color=c.quiet,size: Int=22) {
    Icon(icon,desc,Modifier.size(size.dp),tint=color)
}
@Composable fun DotIcon(icon: ImageVector,color: Color=c.mint,size: Int=42) {
    Box(Modifier.size(size.dp).background(color.copy(alpha=if(c.dark) 0.13f else 0.10f),CircleShape),contentAlignment=Alignment.Center) {
        GlyphIcon(icon,null,color,size/2+1)
    }
}
@Composable fun ActionIcon(icon: ImageVector,label: String,modifier: Modifier=Modifier,color: Color=c.ink,filled: Boolean=false,click: ()->Unit) {
    IconButton(onClick=click,modifier=modifier.sizeIn(minWidth=44.dp,minHeight=44.dp)) {
        Box(Modifier.size(39.dp).then(if(filled) Modifier.background(c.raised,CircleShape) else Modifier),contentAlignment=Alignment.Center) {
            GlyphIcon(icon,label,color)
        }
    }
}
@Composable fun MainButton(text: String,modifier: Modifier=Modifier,icon: ImageVector?=null,secondary: Boolean=false,
                           danger: Boolean=false,enabled: Boolean=true,onClick: ()->Unit) {
    val fg=when { !enabled -> c.quiet; danger -> c.red; secondary -> c.ink; else -> c.onMint }
    val bg=when { !enabled -> c.raised; danger -> c.red.copy(alpha=0.12f); secondary -> c.raised; else -> c.mint }
    Row(modifier.clip(rounded).background(bg).clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .heightIn(min=50.dp).padding(horizontal=15.dp,vertical=10.dp),
        horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
        if(icon!=null) { GlyphIcon(icon,null,fg,21); Spacer(Modifier.width(8.dp)) }
        Txt(text,size=15,color=fg,weight=FontWeight.SemiBold,align=TextAlign.Center)
    }
}
@Composable fun Tag(text: String,modifier: Modifier=Modifier,color: Color=c.mint) {
    Txt(text,modifier.background(color.copy(alpha=0.11f),CircleShape).padding(horizontal=10.dp,vertical=5.dp),12,color,FontWeight.SemiBold,1)
}
@Composable fun Link(text: String,modifier: Modifier=Modifier,color: Color=c.mint,tap: ()->Unit) {
    Txt(text,modifier.clip(smallShape).clickable(role=Role.Button,onClick=tap).heightIn(min=40.dp).wrapContentHeight()
        .padding(horizontal=4.dp,vertical=4.dp),14,color,FontWeight.SemiBold,align=TextAlign.Center)
}

@Composable fun CardBox(modifier: Modifier=Modifier,bg: Color=c.panel,pad: Int=17,tap: (()->Unit)?=null,
                        content: @Composable ColumnScope.()->Unit) {
    Column(modifier.fillMaxWidth().clip(tile).background(bg).tappable(tap).padding(pad.dp),content=content)
}
@Composable fun Section(title: String,option: String?=null,tap: (()->Unit)?=null) {
    Row(Modifier.fillMaxWidth().heightIn(min=44.dp),verticalAlignment=Alignment.CenterVertically) {
        Head(title,Modifier.weight(1f))
        if(option!=null && tap!=null) Link(option,tap=tap)
    }
}
@Composable fun ItemRow(title: String,modifier: Modifier=Modifier,subtitle: String?=null,icon: ImageVector?=null,tint: Color=c.mint,
                        value: String?=null,valueColor: Color=c.ink,chevron: Boolean=false,
                        onClick: (()->Unit)?=null) {
    Row(modifier.fillMaxWidth().clip(smallShape).tappable(onClick).heightIn(min=50.dp).padding(vertical=9.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)) {
        if(icon!=null) DotIcon(icon,tint,39)
        Column(Modifier.weight(1f)) {
            Txt(title,size=15,weight=FontWeight.Medium)
            if(!subtitle.isNullOrEmpty()) { Gap(2); Hint(subtitle) }
        }
        if(value!=null) Txt(value,Modifier.widthIn(max=161.dp),15,valueColor,FontWeight.SemiBold,align=TextAlign.End)
        if(chevron) GlyphIcon(Icons.Outlined.ChevronRight,null,c.quiet,19)
    }
}
@Composable fun NoticeBox(title: String,description: String="",color: Color=c.amber,icon: ImageVector=Icons.Outlined.Info,
                          tap: (()->Unit)?=null) {
    Row(Modifier.fillMaxWidth().clip(rounded).background(color.copy(alpha=0.09f)).tappable(tap).padding(14.dp),
        horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        GlyphIcon(icon,null,color,20)
        Column(Modifier.weight(1f)) {
            Txt(title,size=14,color=color,weight=FontWeight.SemiBold)
            if(description.isNotBlank()) { Gap(4); Hint(description,color=c.ink) }
        }
        if(tap!=null) GlyphIcon(Icons.Outlined.ChevronRight,null,color,18)
    }
}
@Composable fun Blank(title: String,body: String,icon: ImageVector=Icons.Outlined.Inbox,
                      action: String?=null,onClick: (()->Unit)?=null) {
    CardBox {
        DotIcon(icon,size=48); Gap(14); Head(title); Gap(6); Hint(body)
        if(action!=null && onClick!=null) { Gap(16); MainButton(action,Modifier.fillMaxWidth(),onClick=onClick) }
    }
}

@Composable fun Figure(text: String,modifier: Modifier=Modifier,size: Int=24,color: Color=c.ink,
                       min: Int=14,align: TextAlign=TextAlign.Start,animated: Boolean=true) {
    val render: @Composable (String)->Unit = { value ->
        BasicText(value,style=TextStyle(color=color,fontWeight=FontWeight.SemiBold,textAlign=align,letterSpacing=(-0.4).sp,
            fontFeatureSettings="tnum"),autoSize=TextAutoSize.StepBased(min.sp,maxOf(size,min+1).sp,1.sp),
            maxLines=1,overflow=TextOverflow.Ellipsis)
    }
    if(!animated || "••" in text) Box(modifier) { render(text) } else
        AnimatedContent(text,modifier=modifier,transitionSpec={
            (fadeIn(tween(190))+slideInVertically(tween(200)) { it/7 }) togetherWith fadeOut(tween(90))
        },label="Сумма") { render(it) }
}

@Composable fun Metric(name: String,value: String,modifier: Modifier=Modifier,emphasis: Boolean=false,tint: Color=c.ink,
                       note: String?=null,detail: Detail?=null,onClick: (()->Unit)?=null) {
    val ui=nav
    val tap: (()->Unit)?=if (Edition.lab && detail!=null) ({ ui.inspect(detail.copy(name=name,result=value)) }) else onClick
    Row(modifier.fillMaxWidth().clip(smallShape).tappable(tap).heightIn(min=if(tap==null) 33.dp else 44.dp)
        .padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Txt(name,size=if(emphasis) 16 else 14,color=if(emphasis) c.ink else c.quiet,weight=if(emphasis) FontWeight.SemiBold else FontWeight.Normal)
            if (note!=null) Hint(note)
        }
        Txt(value,Modifier.widthIn(max=175.dp),if(emphasis) 17 else 15,tint,FontWeight.SemiBold,align=TextAlign.End)
    }
}

@Composable fun CurrencyTabs(modifier: Modifier=Modifier,base: Color=c.raised) {
    val b=book
    val model=vm
    Row(modifier.background(base,CircleShape).padding(3.dp).selectableGroup()) {
        for(code in displayCurrencies) {
            val active=b.code==code
            val bg by animateColorAsState(if(active) c.mint else Color.Transparent,tween(160),label="Валюта")
            Box(Modifier.clip(CircleShape).background(bg).semantics { selected=active }
                .clickable(role=Role.Tab) { if(!active) model.chooseCurrency(code) }
                .heightIn(min=36.dp).widthIn(min=46.dp).padding(horizontal=8.dp,vertical=7.dp),contentAlignment=Alignment.Center) {
                Txt(code,size=13,color=if(active) c.onMint else c.quiet,weight=FontWeight.Bold)
            }
        }
    }
}
@Composable fun Chip(text: String,modifier: Modifier=Modifier,active: Boolean=false,click: ()->Unit) {
    val bg=if(active) c.mint.copy(alpha=0.16f) else c.raised
    Box(modifier.clip(CircleShape).background(bg).semantics { selected=active }.clickable(role=Role.Button,onClick=click)
        .heightIn(min=42.dp).padding(horizontal=15.dp,vertical=9.dp),contentAlignment=Alignment.Center) {
        Txt(text,size=14,color=if(active) c.mint else c.ink,weight=FontWeight.Medium)
    }
}
@Composable fun <T> Chips(items: List<T>,selected: T,option: (T)->String,choose: (T)->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(7.dp)) {
        items.forEach { item -> Chip(option(item),active=item==selected) { choose(item) } }
    }
}
@Composable fun Toggle(label: String,checked: Boolean,description: String?=null,enabled: Boolean=true,set: (Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().clip(smallShape).clickable(enabled=enabled,role=Role.Switch) { set(!checked) }
        .padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Txt(label,color=if(enabled)c.ink else c.quiet)
            if(description!=null) { Gap(3); Hint(description) }
        }
        Switch(checked,null,enabled=enabled)
    }
}
/** Kept in memory only. Do not save PINs or backup passwords in savedInstanceState. */
@Composable fun SecretBox(label: String,state: TextFieldState,numeric: Boolean=true) {
    val policy=remember(numeric) {
        InputTransformation {
            val value=asCharSequence()
            if(numeric && (length>12 || value.any { it !in '0'..'9' }) ||
                !numeric && (length>512 || value.any { it=='\n' || it=='\r' })) revertAllChanges()
        }
    }
    OutlinedSecureTextField(state,Modifier.fillMaxWidth().padding(vertical=4.dp),label={ Text(label) },
        inputTransformation=policy,textObfuscationMode=TextObfuscationMode.Hidden,shape=rounded,
        keyboardOptions=KeyboardOptions(keyboardType=if(numeric) KeyboardType.NumberPassword else KeyboardType.Password,
            autoCorrectEnabled=false),
        colors=OutlinedTextFieldDefaults.colors(unfocusedBorderColor=c.line,unfocusedLabelColor=c.quiet,
            focusedBorderColor=c.mint,focusedLabelColor=c.mint))
}
@Composable fun FieldBox(label: String,value: String,modifier: Modifier=Modifier,keyboard: KeyboardType=KeyboardType.Text,
                         placeholder: String="",error: Boolean=false,multi: Boolean=false,
                         limit: Int=150,onChange: (String)->Unit) {
    OutlinedTextField(value,{ onChange(it.take(limit)) },modifier.fillMaxWidth().padding(vertical=4.dp),label={ Text(label) },
        shape=rounded,keyboardOptions=KeyboardOptions(keyboardType=keyboard,autoCorrectEnabled=false),
        isError=error,singleLine=!multi,minLines=if(multi) 3 else 1,maxLines=if(multi) 7 else 1,
        placeholder=if (placeholder.isBlank()) null else ({ Text(placeholder) }),
        colors=OutlinedTextFieldDefaults.colors(unfocusedBorderColor=c.line,unfocusedLabelColor=c.quiet,
            focusedBorderColor=c.mint,focusedLabelColor=c.mint))
}
@Composable fun AmountBox(label: String,value: String,modifier: Modifier=Modifier,change: (String)->Unit) {
    FieldBox(label,value,modifier,KeyboardType.Decimal,"0,00",limit=28,onChange=change)
}
@Composable fun <T> Select(label: String,items: List<T>,current: T,option: (T)->String,choose: (T)->Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical=5.dp).clip(rounded).border(1.dp,c.line,rounded).clickable { open=true }
        .heightIn(min=58.dp).padding(horizontal=15.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Txt(label,size=12,color=c.quiet); Txt(option(current),weight=FontWeight.Medium,lines=2) }
        GlyphIcon(Icons.Outlined.ExpandMore)
    }
    if(open) Sheet(label,{ open=false }) {
        var search by remember { mutableStateOf("") }
        if (items.size>12) FieldBox("Поиск",search) { search=it }
        items.filter { search.isBlank() || option(it).contains(search,true) }.take(100).forEach { item ->
            ItemRow(option(item),icon=if (current==item) Icons.Outlined.Check else null) { choose(item); open=false }
            Hair()
        }
        if(items.isEmpty()) Hint("Нет доступных вариантов")
    }
}
@Composable fun DateButton(label: String,day: Long,modifier: Modifier=Modifier,choose: (Long)->Unit) {
    val ctx=LocalContext.current
    Row(modifier.clip(rounded).clickable {
        val date=day.date()
        android.app.DatePickerDialog(ctx,{ _,year,month,d -> choose(LocalDate.of(year,month+1,d).day()) },
            date.year,date.monthValue-1,date.dayOfMonth).apply {
            datePicker.minDate=LocalDate.of(1900,1,1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            datePicker.maxDate=LocalDate.of(2199,12,31).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.show()
    }.heightIn(min=56.dp).padding(horizontal=7.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(9.dp)) {
        GlyphIcon(Icons.Outlined.CalendarToday,null,c.mint,19)
        Column { Hint(label); Txt(day.formatted(),weight=FontWeight.Medium) }
    }
}
@Composable fun Sheet(title: String,close: ()->Unit=nav::close,privateSheet: Boolean=false,
                      content: @Composable ColumnScope.()->Unit) {
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false,
        securePolicy=if(privateSheet) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit)) {
        Box(Modifier.fillMaxSize().imePadding().clickable(interactionSource=null,indication=null,onClick=close),
            contentAlignment=Alignment.BottomCenter) {
            Column(Modifier.widthIn(max=620.dp).fillMaxWidth().fillMaxHeight(0.94f).wrapContentHeight(Alignment.Bottom)
                .clip(RoundedCornerShape(topStart=26.dp,topEnd=26.dp)).background(c.panel)
                .clickable(interactionSource=null,indication=null) {}.padding(horizontal=19.dp).navigationBarsPadding()) {
                Gap(8)
                Box(Modifier.align(Alignment.CenterHorizontally).size(38.dp,4.dp).background(c.line,CircleShape))
                Row(Modifier.fillMaxWidth().padding(top=3.dp),verticalAlignment=Alignment.CenterVertically) {
                    Head(title,Modifier.weight(1f),20)
                    ActionIcon(Icons.Outlined.Close,"Закрыть",click=close)
                }
                Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).padding(top=6.dp,bottom=22.dp),
                    content=content)
            }
        }
    }
}
@Composable fun Confirm(title: String,body: String,action: String="Удалить",danger: Boolean=true,confirm: ()->Unit) {
    val ui=nav
    Sheet(title) {
        Txt(body,color=c.quiet); Gap(20)
        MainButton(action,Modifier.fillMaxWidth(),danger=danger) { ui.close(); confirm() }
        Gap(8)
        MainButton("Отмена",Modifier.fillMaxWidth(),secondary=true,onClick=ui::close)
    }
}
@Composable fun Top(title: String,back: Boolean=false,currency: Boolean=false,actions: @Composable RowScope.()->Unit={}) {
    val ui=nav
    Row(Modifier.fillMaxWidth().padding(start=if(back) 5.dp else 19.dp,end=12.dp,top=6.dp,bottom=5.dp),
        verticalAlignment=Alignment.CenterVertically) {
        if(back) ActionIcon(Icons.AutoMirrored.Outlined.ArrowBack,"Назад",click=ui::back)
        Head(title,Modifier.weight(1f),if(back) 22 else 26)
        actions()
    }
    if(currency) {
        Row(Modifier.fillMaxWidth().padding(start=19.dp,end=18.dp,bottom=8.dp),horizontalArrangement=Arrangement.SpaceBetween,
            verticalAlignment=Alignment.CenterVertically) {
            Hint("Валюта итогов",Modifier.weight(1f))
            CurrencyTabs()
        }
    }
}
@Composable fun ScrollPage(title: String,back: Boolean=true,currency: Boolean=false,actions: @Composable RowScope.()->Unit={},
                           content: @Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxSize()) {
        Top(title,back,currency,actions)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=17.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Spacer(Modifier.height(0.dp))
            content()
            Gap(if(Edition.lab) 78 else 22)
        }
    }
}
