package ir.peygir.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.LayoutDirection
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal fun meetingSearch(meeting: Meeting,users: List<CompanyUser>,query: String): Boolean {
    return SearchText.matches(SearchText.meeting(meeting,users.associateBy{it.id}),SearchText.tokens(query))
}
@Composable internal fun MeetingCalendarScreen(data: Snapshot,open: (Long)->Unit,add: (Long)->Unit,delete: ((Long)->Unit)?=null,initialDay: Long=LocalDate.now().toEpochDay(),initialMode: String?=null,createAt: ((Long,Int)->Unit)?=null,active: Boolean=true,focusVersion: Int=0,clock: ()->java.time.LocalDateTime = {java.time.LocalDateTime.now()}) {
    val c=LocalContext.current;val deputy=OrgAccess.deputy(c)
    val users by Organization.members.collectAsState()
    val min=remember {WidgetDays.min};val max=remember {WidgetDays.max}
    val options=rememberUserOptions()
    var mode by rememberSaveable {mutableStateOf(initialMode ?: options.calendar)}
    var day by rememberSaveable {mutableLongStateOf(initialDay.coerceIn(min,max))}
    var navigation by remember {mutableIntStateOf(0)}
    var query by rememberSaveable {mutableStateOf("")};var searchOpen by rememberSaveable {mutableStateOf(false)};var picker by remember {mutableStateOf(false)}
    val byDay=remember(data.meetings){data.meetings.groupBy{it.date}}
    val date=LocalDate.ofEpochDay(day)
    val daily=mode!="MONTH"
    val monthCellHeight=with(LocalDensity.current){22.sp.toDp()+18.sp.toDp()+12.dp}.coerceAtLeast(60.dp)
    fun go(value: Long) {day=value.coerceIn(min,max);navigation++}
    val creator=createAt?.takeUnless{deputy}
    fun pickStart(epoch: Long) {
        if(creator==null || epoch !in min..max) return
        go(epoch)
        val dialog=android.app.TimePickerDialog(c,{_,hour,minute->
            val start=hour*60+minute
            if(start>=1439) android.widget.Toast.makeText(c,"شروع باید پیش از ۲۳:۵۹ باشد تا پایان جلسه در همین روز تعیین شود.",android.widget.Toast.LENGTH_LONG).show()
            else creator(epoch,start)
        },9,0,true)
        dialog.setTitle("شروع جلسه - ${Solar.label(LocalDate.ofEpochDay(epoch))}")
        dialog.show()
    }
    fun move(delta: Int) {go(if(daily) day+delta*(if(mode=="WEEK") 7 else 1) else (if(delta>0) Solar.nextMonth(date) else Solar.previousMonth(date)).toEpochDay())}
    Column(Modifier.fillMaxSize().testTag("meeting_calendar")) {
        Row(Modifier.fillMaxWidth().padding(horizontal=12.dp).testTag("section_swipe_2"),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                listOf("MONTH" to "ماهانه","WEEK" to "هفتگی").forEach{(key,label)->
                    FilterChip(mode==key,{mode=key},label={Text(label,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.labelMedium)},modifier=Modifier.weight(1f).testTag("meeting_mode_$key"))
                }
            }
            IconButton(onClick={mode="DAY"},modifier=Modifier.testTag("meeting_mode_DAY").semantics{selected=mode=="DAY"}) {
                Surface(shape=RoundedCornerShape(14.dp),color=if(mode=="DAY") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                    Box(Modifier.size(40.dp),contentAlignment=Alignment.Center){Icon(Icons.Outlined.CalendarToday,"نمایش روزانه",tint=if(mode=="DAY") MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)}
                }
            }
            IconButton(onClick={searchOpen=true},modifier=Modifier.testTag("meeting_search_button")){Icon(Icons.Outlined.Search,"جست‌وجوی جلسات")}
            if(!deputy) IconButton(onClick={add(day)},modifier=Modifier.testTag("meeting_new")){Icon(Icons.Outlined.Add,"ثبت جلسه")}
        }
        run {
            // Like daily review, the header stays still and only the day's meeting list turns.
            if(daily) {
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick={move(-1)},enabled=day>min){Icon(Icons.AutoMirrored.Outlined.ArrowBack,if(mode=="WEEK") "هفتهٔ قبل" else "روز قبل")}
                    TextButton(onClick={picker=true},modifier=Modifier.weight(1f)){Text(Solar.label(date),fontWeight=FontWeight.Bold);Spacer(Modifier.width(4.dp));Icon(Icons.Outlined.ExpandMore,null,Modifier.size(18.dp))}
                    IconButton(onClick={move(1)},enabled=day<max){Icon(Icons.AutoMirrored.Outlined.ArrowForward,if(mode=="WEEK") "هفتهٔ بعد" else "روز بعد")}
                    IconButton(onClick={go(LocalDate.now().toEpochDay())},enabled=day!=LocalDate.now().toEpochDay()){Icon(Icons.Outlined.Today,"رفتن به امروز")}
                }
                HorizontalDivider(Modifier.padding(horizontal=16.dp))
            }
            if(daily) {
                if(mode=="DAY") {
                    val agenda=remember(data.meetings,day){data.meetings.filter{it.date==day}.sortedWith(MeetingSchedule.order)}
                    var showAgenda by rememberSaveable {mutableStateOf(false)}
                    if(agenda.size>2) {
                        TextButton(onClick={showAgenda=true},modifier=Modifier.align(Alignment.End).heightIn(min=32.dp).padding(horizontal=8.dp),contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)) {
                            CountLabel("جلسات این روز",agenda.size,style=MaterialTheme.typography.labelSmall)
                        }
                    }
                    if(showAgenda) AlertDialog(
                        onDismissRequest={showAgenda=false},
                        title={Text("جلسات این روز")},
                        text={LazyColumn(Modifier.heightIn(max=400.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            items(agenda,key={it.id}) {meeting->
                                MeetingCalendarCard(meeting,data,users,deputy,{id->showAgenda=false;open(id)},null,showDate=false)
                            }
                        }},
                        confirmButton={TextButton(onClick={showAgenda=false}) {Text("بستن")}},
                    )
                }
                key(mode) {MeetingTimePages(data,mode,day,navigation,{day=it},::go,open,creator,::pickStart,active,focusVersion,clock)}
            } else {
                val pageDay=day
                val pageDate=LocalDate.ofEpochDay(pageDay);val pageMonth=Solar.monthStart(pageDate)
                val shown=remember(byDay,pageDay) {byDay[pageDay].orEmpty().sortedWith(MeetingSchedule.order)}
                val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
                val turnMonth by rememberUpdatedState<(Int)->Unit> { delta ->
                    val target=if(delta>0) Solar.nextMonth(pageMonth) else Solar.previousMonth(pageMonth)
                    if(target.toEpochDay() in min..max) go(target.toEpochDay())
                }
                LazyColumn(Modifier.fillMaxSize().testTag("meeting_month_list").pointerInput(rtl) {
                    var drag=0f
                    detectHorizontalDragGestures(
                        onDragStart={drag=0f},
                        onDragEnd={
                            if(kotlin.math.abs(drag)>=48.dp.toPx()) turnMonth(if((drag>0)==rtl) 1 else -1)
                        },
                    ) {_,distance->drag+=distance}
                },contentPadding=PaddingValues(16.dp,6.dp,16.dp,24.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    item {Surface(shape=RoundedCornerShape(20.dp),color=MaterialTheme.colorScheme.surfaceContainerLow) {Column(Modifier.padding(8.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            IconButton(onClick={move(-1)},enabled=pageMonth.toEpochDay()>min){Icon(Icons.AutoMirrored.Outlined.ArrowBack,"بازهٔ قبل")}
                            TextButton(onClick={picker=true},modifier=Modifier.weight(1f)){Text(Solar.parts(pageMonth).let{"${Solar.months[it.month-1]} ${it.year.fa()}"},textAlign=TextAlign.Center)}
                            IconButton(onClick={move(1)},enabled=Solar.nextMonth(pageMonth).toEpochDay()<=max){Icon(Icons.AutoMirrored.Outlined.ArrowForward,"بازهٔ بعد")}
                            TextButton(onClick={go(LocalDate.now().toEpochDay())}){Text("امروز")}
                        }
                        Row {listOf("ش","ی","د","س","چ","پ","ج").forEach{Text(it,Modifier.weight(1f),textAlign=TextAlign.Center,style=MaterialTheme.typography.labelSmall)}}
                        val leading=(pageMonth.dayOfWeek.value+1)%7;val length=ChronoUnit.DAYS.between(pageMonth,Solar.nextMonth(pageMonth)).toInt()
                        repeat((leading+length+6)/7) {r->Row {repeat(7) {col->val d=r*7+col-leading
                            Box(Modifier.weight(1f).height(monthCellHeight)) {if(d in 0 until length) {
                                val epoch=pageMonth.plusDays(d.toLong()).toEpochDay()
                                val meetings=byDay[epoch].orEmpty()
                                val count=meetings.size;val cancelled=meetings.count{it.cancelled};val chosen=pageDay==epoch
                                val cellColor=when {chosen->MaterialTheme.colorScheme.primary;count>0->MaterialTheme.colorScheme.primaryContainer;else->MaterialTheme.colorScheme.surfaceContainerLow}
                                val ink=when {chosen->MaterialTheme.colorScheme.onPrimary;count>0->MaterialTheme.colorScheme.onPrimaryContainer;else->MaterialTheme.colorScheme.onSurface}
                                Surface(onClick={if(count==0 && creator!=null) pickStart(epoch) else go(epoch)},enabled=epoch in min..max,shape=RoundedCornerShape(12.dp),color=cellColor,contentColor=ink,modifier=Modifier.fillMaxSize().padding(1.dp).testTag("meeting_day_$epoch").semantics {
                                    selected=chosen
                                    contentDescription="${Solar.label(LocalDate.ofEpochDay(epoch))}، ${count.fa()} جلسه" +
                                        if(cancelled>0) "، ${cancelled.fa()} لغوشده" else ""
                                }) {
                                    Column(Modifier.padding(vertical=2.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                                        Text((d+1).fa(),style=MaterialTheme.typography.bodyMedium.copy(lineHeight=22.sp),fontWeight=if(chosen || count>0) FontWeight.Bold else FontWeight.Normal)
                                        MeetingDayMarker(count,epoch,if(meetings.any{it.reserved}) androidx.compose.ui.graphics.Color(0xFFAD8000) else ink,cancelled>0)
                                    }
                                }
                            }}
                        }}}
                    }}}
                    item {Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){Text(Solar.label(pageDate),Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.onSurfaceVariant);CountLabel("جلسات",shown.size)}}
                    if(shown.isEmpty()) item {MeetingCalendarEmpty(deputy,{if(creator!=null) pickStart(pageDay) else add(pageDay)})}
                    items(shown,key={it.id}) {MeetingCalendarCard(it,data,users,deputy,open,delete,showDate=false)}
                }
            }
        }
    }
    if(searchOpen) MeetingSearchDialog(data,users,deputy,query,{query=it},{searchOpen=false},{id->searchOpen=false;open(id)},delete?.let{remove->{id->searchOpen=false;remove(id)}})
    if(picker) SolarPicker(date,{picker=false}){go(it.toEpochDay());picker=false}
}

@Composable private fun MeetingCalendarEmpty(deputy: Boolean,add: ()->Unit) {
    EmptyCard(Icons.Outlined.Event,"جلسه‌ای در این بازه نیست",if(deputy) "دعوت‌های شما پس از همگام‌سازی اینجا دیده می‌شوند." else "برنامهٔ جلسه را با زمان و شرکت‌کنندگان ثبت کنید.",if(deputy) null else "ثبت جلسه",add)
}

@Composable internal fun MeetingCalendarCard(m: Meeting,data: Snapshot,users: List<CompanyUser>,deputy: Boolean,open: (Long)->Unit,delete: ((Long)->Unit)?,showDate: Boolean=true) {
    val expanded=rememberUserOptions().cards=="full"
    val scheme=MaterialTheme.colorScheme
    val (background,ink)=m.calendarColors(scheme.surface,scheme.onSurface)
    OutlinedCard(onClick={open(m.id)},colors=CardDefaults.outlinedCardColors(containerColor=background,contentColor=ink),shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth().testTag("meeting_card_${m.id}")) {
        Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(m.calendarTitle,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
                val location=m.location.trim()
                if(showDate) Text("${Solar.label(LocalDate.ofEpochDay(m.date))} - ${m.clockLabel()}",style=MaterialTheme.typography.bodySmall)
                else Text(listOf(m.clockLabel(),location).filter{it.isNotEmpty()}.joinToString(" · "),style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                if(expanded) {
                    if(showDate && location.isNotEmpty()) Text(location,style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                    val names=(users.filter{it.id in m.attendees}.map{it.name}+m.guests).joinToString("، ")
                    if(names.isNotBlank()) Text(names,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(m.notes.isNotBlank()) Text(m.notes,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                    CountLabel("مصوبات",data.tasks.count{it.meetingId==m.id})
                }
            }
            if(!deputy && delete!=null) PageActions("گزینه‌های جلسهٔ ${m.title}",listOf(PageAction("حذف جلسهٔ ${m.title}",{delete(m.id)},destructive=true)))
        }
    }
}

@Composable private fun MeetingSearchDialog(data: Snapshot,users: List<CompanyUser>,deputy: Boolean,query: String,change: (String)->Unit,dismiss: ()->Unit,open: (Long)->Unit,delete: ((Long)->Unit)?) {
    val focus=remember {FocusRequester()}
    val people=remember(users){users.associateBy{it.id}}
    val index=remember(data.meetings,people){data.meetings.associate{it.id to SearchText.meeting(it,people)}}
    val shown=remember(data.meetings,index,query) {val tokens=SearchText.tokens(query);if(tokens.isEmpty()) emptyList() else data.meetings.filter{SearchText.matches(index.getValue(it.id),tokens)}.sortedWith(MeetingSchedule.order)}
    val list=rememberLazyListState()
    LaunchedEffect(query){list.scrollToItem(0)}
    Dialog(onDismissRequest=dismiss,properties=speechDialogProperties()) {
        KeyboardSpeechHost {
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.surface) {
            Column(Modifier.safeDrawingPadding().imePadding().testTag("meeting_search_modal")) {
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically) {
                    IconButton(onClick=dismiss){Icon(Icons.Outlined.Close,"بستن جست‌وجوی جلسات")}
                    Text("جست‌وجوی جلسات",style=MaterialTheme.typography.titleMedium)
                }
                VoiceTextField(query,change,voiceLabel="عنوان جلسه یا نام شرکت‌کننده",label={Text("عنوان جلسه یا نام شرکت‌کننده",maxLines=1)},leadingIcon={Icon(Icons.Outlined.Search,null)},trailingIcon={if(query.isNotEmpty()) IconButton(onClick={change("")}){Icon(Icons.Outlined.Close,"پاک کردن جست‌وجو")}},singleLine=true,modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp).focusRequester(focus).testTag("meeting_search_field"),shape=RoundedCornerShape(16.dp))
                if(query.isBlank()) Text("جست‌وجو در تمام تاریخ‌ها و جلسات قابل مشاهده",Modifier.padding(horizontal=16.dp,vertical=8.dp),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                else CountLabel("نتایج در همهٔ تاریخ‌ها",shown.size,Modifier.padding(horizontal=16.dp,vertical=8.dp),style=MaterialTheme.typography.labelSmall)
                LazyColumn(Modifier.weight(1f).testTag("meeting_search_results"),state=list,contentPadding=PaddingValues(12.dp,4.dp,12.dp,16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if(query.isNotBlank() && shown.isEmpty()) item {Text("جلسه‌ای پیدا نشد؛ عنوان یا نام شرکت‌کننده را تغییر دهید.",Modifier.padding(12.dp),style=MaterialTheme.typography.bodyMedium)}
                    items(shown,key={it.id}) {MeetingCalendarCard(it,data,users,deputy,open,delete)}
                }
            }
        }
        LaunchedEffect(Unit) {focus.requestFocus()}
        }
    }
}


/** Reserve the same space on empty days so date numerals remain aligned. */
internal val Meeting.calendarTitle get()=when {
    cancelled->"لغوشده: $title"
    reserved->"رزرو: $title"
    else->title
}

@Composable internal fun Meeting.calendarColors(background: androidx.compose.ui.graphics.Color,ink: androidx.compose.ui.graphics.Color) = when {
    cancelled->MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    reserved->ReservationColors.background to ReservationColors.ink
    else->background to ink
}

@Composable private fun MeetingDayMarker(count: Int,day: Long,color: androidx.compose.ui.graphics.Color,cancelled: Boolean) {
    val height=with(LocalDensity.current){18.sp.toDp()+4.dp}
    Box(Modifier.fillMaxWidth().height(height),contentAlignment=Alignment.Center) {
        if(count>0) CountBadge(count,"جلسات",Modifier.testTag("meeting_day_marker_$day"),
            containerColor=if(cancelled) MaterialTheme.colorScheme.errorContainer else color.copy(alpha=0.14f),
            contentColor=if(cancelled) MaterialTheme.colorScheme.onErrorContainer else color)
    }
}
