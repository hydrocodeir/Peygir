package ir.peygir.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.LocalDateTime

@Composable private fun calendarTitleStyle(weekly: Boolean)=MaterialTheme.typography.bodyLarge.copy(fontSize=if(weekly) 11.sp else 15.sp,lineHeight=if(weekly) 16.sp else 22.sp,fontWeight=FontWeight.Medium)
@Composable private fun calendarLocationStyle()=MaterialTheme.typography.bodySmall.copy(fontSize=11.sp,lineHeight=14.sp)
@Composable private fun calendarLineHeight(style: TextStyle): androidx.compose.ui.unit.Dp {
    val measure=rememberTextMeasurer()
    val height=measure.measure("آب؛ نمونهٔ جلسه",style=style,maxLines=1,softWrap=false).size.height
    return with(LocalDensity.current){height.toDp()}
}

@Composable private fun CalendarMeetingHeadline(m: Meeting,style: TextStyle,maxLines: Int,showLocation: Boolean,modifier: Modifier=Modifier) {
    val location=m.location.trim()
    Column(modifier.fillMaxWidth()) {
        Text(m.calendarTitle,Modifier.fillMaxWidth().testTag("meeting_title_${m.id}"),style=style,maxLines=maxLines,overflow=TextOverflow.Ellipsis)
        if(showLocation && location.isNotEmpty())
            Text(location,Modifier.fillMaxWidth().testTag("meeting_location_${m.id}"),style=calendarLocationStyle(),maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

data class MeetingPlacement(val meeting: Meeting,val lane: Int,val lanes: Int,val start: Int=meeting.start!!,val end: Int=meeting.end!!)
internal data class DenseMeetingGroup(val meetings: List<Meeting>,val start: Int=meetings.minOf{it.start!!},val end: Int=meetings.maxOf{it.end!!})
object MeetingTimeline {
    fun initialHour(minute: Int)=((minute.coerceIn(0,1439)/60f)-0.5f).coerceAtLeast(0f)
    fun weekStart(day: Long)=day-((LocalDate.ofEpochDay(day).dayOfWeek.value+1)%7)
    fun minuteAt(y: Float,height: Float): Int {
        require(height>0 && height.isFinite() && y.isFinite())
        return ((y.coerceIn(0f,height)/height*96).toInt().coerceIn(0,95))*15
    }
    /** Allocate lanes using readable display bounds; default bounds preserve exact event durations. */
    fun place(meetings: List<Meeting>,minimumMinutes: Int=0,locationMinimumMinutes: Int=minimumMinutes): List<MeetingPlacement> {
        require(minimumMinutes in 0..1440 && locationMinimumMinutes in minimumMinutes..1440)
        fun minimum(m: Meeting)=if(m.location.isNotBlank()) locationMinimumMinutes else minimumMinutes
        fun start(m: Meeting)=minOf(m.start!!,1440-minimum(m))
        fun end(m: Meeting)=maxOf(m.end!!,start(m)+minimum(m))
        val ordered=meetings.filter{it.start!=null && it.end!=null && it.end>it.start}
            .sortedWith(compareBy<Meeting>(::start).then(MeetingSchedule.order))
        val result=mutableListOf<MeetingPlacement>();var cluster=mutableListOf<Meeting>();var until=-1
        fun flush() {
            val ends=mutableListOf<Int>();val assigned=cluster.map {meeting->
                val lane=ends.indexOfFirst{it<=start(meeting)}.let{if(it<0) ends.size else it}
                if(lane==ends.size) ends.add(end(meeting)) else ends[lane]=end(meeting)
                meeting to lane
            }
            assigned.forEach{(m,lane)->result+=MeetingPlacement(m,lane,ends.size,start(m),end(m))};cluster=mutableListOf()
        }
        ordered.forEach {m->if(cluster.isNotEmpty() && start(m)>=until) flush();if(cluster.isEmpty()) until=end(m) else until=maxOf(until,end(m));cluster+=m}
        if(cluster.isNotEmpty()) flush()
        return result
    }
    /** Collapse only dense connected overlap groups; every meeting remains in the day list. */
    internal fun denseGroups(placements: List<MeetingPlacement>,limit: Int): List<DenseMeetingGroup> {
        val result=mutableListOf<DenseMeetingGroup>();val group=mutableListOf<MeetingPlacement>();var until=-1
        fun flush() {if(group.any{it.lanes>limit}) result+=DenseMeetingGroup(group.map{it.meeting},group.minOf{it.start},group.maxOf{it.end});group.clear()}
        placements.forEach {p->
            if(group.isNotEmpty() && p.start>=until) flush()
            until=if(group.isEmpty()) p.end else maxOf(until,p.end)
            group+=p
        }
        flush();return result
    }
}

@Composable internal fun MeetingTimePages(data: Snapshot,mode: String,selectedDay: Long,navigation: Int,onPage: (Long)->Unit,choose: (Long)->Unit,open: (Long)->Unit,create: ((Long,Int)->Unit)?=null,pickTime: ((Long)->Unit)?=null,active: Boolean=true,focusVersion: Int=0,clock: ()->LocalDateTime = {LocalDateTime.now()}) {
    val weekly=mode=="WEEK";val step=if(weekly) 7 else 1
    val first=if(weekly) MeetingTimeline.weekStart(WidgetDays.min) else WidgetDays.min
    val pager=rememberPagerState(initialPage=((selectedDay-first)/step).toInt(),pageCount={((WidgetDays.max-first)/step+1).toInt()})
    val latestDay by rememberUpdatedState(selectedDay)
    val byDay=remember(data.meetings){data.meetings.groupBy{it.date}}
    LaunchedEffect(navigation) {val target=((selectedDay-first)/step).toInt();if(target!=pager.currentPage) pager.animateScrollToPage(target)}
    LaunchedEffect(pager.settledPage) {
        val anchor=first+pager.settledPage*step
        val offset=if(weekly) latestDay-MeetingTimeline.weekStart(latestDay) else 0
        val next=(anchor+offset).coerceIn(WidgetDays.min,WidgetDays.max)
        if(next!=latestDay) onPage(next)
    }
    val density=LocalDensity.current
    val lineHeight=calendarLineHeight(calendarTitleStyle(weekly))
    val locationLine=if(weekly) 0.dp else calendarLineHeight(calendarLocationStyle())
    val minimumHeight=lineHeight+6.dp
    val anchorDay=if(weekly) MeetingTimeline.weekStart(selectedDay) else selectedDay
    val shortest=remember(byDay,anchorDay,step){(0 until step).flatMap{byDay[anchorDay+it].orEmpty()}.mapNotNull{m->if(m.start!=null && m.end!=null && m.end>m.start) m.end-m.start else null}.minOrNull()}
    // Expand only when a short event or enlarged text needs it. Keep actual clock positions proportional.
    val hourHeight=maxOf(if(weekly) 48.dp else 56.dp,if(shortest==null) 0.dp else minimumHeight*(60f/shortest.coerceAtLeast(15)))
    val minimumMinutes=kotlin.math.ceil(minimumHeight.value/hourHeight.value*60).toInt()
    val locationMinimumMinutes=kotlin.math.ceil((minimumHeight+locationLine).value/hourHeight.value*60).toInt()
    val gutter=with(LocalDensity.current){38.sp.toDp()}.coerceIn(38.dp,72.dp)
    val dayBadge=with(LocalDensity.current){32.sp.toDp()}.coerceIn(32.dp,44.dp)
    val options=rememberUserOptions()
    val initialMinute=remember {clock().let{it.hour*60+it.minute}}
    val scroll=rememberScrollState(with(LocalDensity.current){(hourHeight*options.focusHour(initialMinute)).roundToPx()})
    LaunchedEffect(active,focusVersion,mode,options.focus,options.workStart,hourHeight) {if(active) scroll.scrollTo(with(density){(hourHeight*options.focusHour(clock().let{it.hour*60+it.minute})).roundToPx()})}
    Box(Modifier.fillMaxSize().testTag("meeting_day_page_$selectedDay")) {
        HorizontalPager(pager,modifier=Modifier.fillMaxSize().testTag("meeting_days_pager"),key={first+it*step}) {index->
            val anchor=first+index*step;val days=(0 until step).map{anchor+it}
            Column(Modifier.fillMaxSize().testTag(if(weekly) "meeting_week_page_$anchor" else "meeting_timeline_day_$anchor")) {
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.width(gutter))
                    days.forEach {day->
                        val date=LocalDate.ofEpochDay(day);val chosen=day==selectedDay
                        Surface(onClick={choose(day)},enabled=day in WidgetDays.min..WidgetDays.max,modifier=(if(weekly) Modifier.weight(1f) else Modifier.width(dayBadge+20.dp)).testTag("meeting_week_day_$day").semantics{selected=chosen;contentDescription=Solar.label(date)},color=MaterialTheme.colorScheme.surface) {
                            Column(horizontalAlignment=Alignment.CenterHorizontally,modifier=Modifier.padding(vertical=3.dp)) {
                                Text(listOf("ش","ی","د","س","چ","پ","ج")[(date.dayOfWeek.value+1)%7],style=MaterialTheme.typography.labelSmall)
                                Surface(shape=CircleShape,color=if(chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                                    Box(Modifier.size(dayBadge),contentAlignment=Alignment.Center) {Text(Solar.parts(date).day.fa(),style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold)}
                                }
                            }
                        }
                    }
                }
                val untimed=days.flatMap{byDay[it].orEmpty()}.filter{it.start==null || it.end==null}
                if(untimed.isNotEmpty()) UntimedMeetings(days,untimed,open,gutter)
                HorizontalDivider()
                Row(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).testTag("meeting_timeline_scroll")) {
                    Box(Modifier.width(gutter).height(hourHeight*24)) {
                        repeat(24) {hour->Text("${hour.fa().padStart(2,'۰')}:۰۰",Modifier.fillMaxWidth().offset(y=hourHeight*hour).padding(end=4.dp),fontSize=11.sp,lineHeight=16.sp,maxLines=1,textAlign=TextAlign.End,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                    }
                    days.forEach {day->
                        val meetings=remember(byDay,day,minimumMinutes,locationMinimumMinutes) {
                            MeetingTimeline.place(byDay[day].orEmpty(),minimumMinutes,locationMinimumMinutes)
                        }
                        DayTimeColumn(day,meetings,weekly,hourHeight,lineHeight,locationLine,open,Modifier.weight(1f),create?.takeIf{day in WidgetDays.min..WidgetDays.max},pickTime)
                    }
                }
            }
        }
    }
}

@Composable private fun UntimedMeetings(days: List<Long>,meetings: List<Meeting>,open: (Long)->Unit,gutter: androidx.compose.ui.unit.Dp) {
    var show by remember {mutableStateOf<Long?>(null)}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Text("بدون\nساعت",Modifier.width(gutter),fontSize=9.sp,lineHeight=13.sp,textAlign=TextAlign.Center)
        days.forEach {day->val records=meetings.filter{it.date==day}
            Box(Modifier.weight(1f).heightIn(min=38.dp).padding(1.dp)) {
                if(records.isNotEmpty()) {
                    val scheme=MaterialTheme.colorScheme
                    val (background,ink)=(records.firstOrNull{it.cancelled} ?: records.first()).calendarColors(scheme.secondaryContainer,scheme.onSecondaryContainer)
                    Surface(onClick={if(records.size==1) open(records.first().id) else show=day},shape=RoundedCornerShape(6.dp),color=background,contentColor=ink) {
                        if(records.size==1) {
                            val meeting=records.first()
                            if(days.size==1) CalendarMeetingHeadline(meeting,calendarTitleStyle(false),1,true,Modifier.padding(4.dp))
                            else Text(meeting.calendarTitle,Modifier.padding(4.dp),maxLines=2,overflow=TextOverflow.Ellipsis,fontSize=10.sp,lineHeight=14.sp)
                        }
                        else Box(Modifier.padding(4.dp),contentAlignment=Alignment.Center){CountBadge(records.size,"جلسات بدون ساعت")}
                    }
                }
            }
        }
    }
    show?.let {day->AlertDialog(onDismissRequest={show=null},title={Text(Solar.label(LocalDate.ofEpochDay(day)))},text={Column {meetings.filter{it.date==day}.forEach{m->TextButton(onClick={show=null;open(m.id)}){Text(m.calendarTitle)}}}},confirmButton={TextButton(onClick={show=null}){Text("بستن")}})}
}

@Composable private fun DayTimeColumn(day: Long,meetings: List<MeetingPlacement>,weekly: Boolean,hourHeight: androidx.compose.ui.unit.Dp,titleLine: androidx.compose.ui.unit.Dp,locationLine: androidx.compose.ui.unit.Dp,open: (Long)->Unit,modifier: Modifier,create: ((Long,Int)->Unit)?,pickTime: ((Long)->Unit)?) {
    val scheme=MaterialTheme.colorScheme
    val titleStyle=calendarTitleStyle(weekly)
    val expanded=rememberUserOptions().cards=="full"
    var now by remember {mutableStateOf(LocalDateTime.now())}
    val latestCreate by rememberUpdatedState(create)
    val dense=remember(meetings,weekly){MeetingTimeline.denseGroups(meetings,if(weekly) 2 else 3)}
    val hidden=remember(dense){dense.flatMap{it.meetings}.map{it.id}.toSet()}
    var show by remember(day){mutableStateOf<DenseMeetingGroup?>(null)}
    LaunchedEffect(Unit) {while(true) {now=LocalDateTime.now();delay(60_000)}}
    BoxWithConstraints(modifier.height(hourHeight*24).background(scheme.surfaceContainerLowest).testTag("meeting_time_column_$day")) {
        val width=maxWidth
        // Only the background handles empty-space taps. Existing meeting cards keep their own action.
        val emptyTap=if(create==null) Modifier else Modifier.pointerInput(day) {
            detectTapGestures(onTap={point->latestCreate?.invoke(day,MeetingTimeline.minuteAt(point.y,size.height.toFloat()))})
        }.semantics {
            contentDescription="زمان خالی ${Solar.label(LocalDate.ofEpochDay(day))}"
            onClick("انتخاب ساعت و ثبت جلسه") {pickTime?.invoke(day);true}
        }
        Canvas(Modifier.fillMaxSize().then(emptyTap).testTag("meeting_empty_time_$day")) {
            repeat(25){i->val y=size.height*i/24f;drawLine(scheme.outlineVariant.copy(alpha=.6f),Offset(0f,y),Offset(size.width,y))}
            drawLine(scheme.outlineVariant.copy(alpha=.6f),Offset.Zero,Offset(0f,size.height))
        }
        meetings.filter{it.meeting.id !in hidden}.forEach {placement->
            val m=placement.meeting;val start=placement.start;val end=placement.end
            val column=width/placement.lanes;val height=hourHeight*((end-start)/60f)
            val palette=listOf(scheme.primaryContainer to scheme.onPrimaryContainer,scheme.secondaryContainer to scheme.onSecondaryContainer,scheme.tertiaryContainer to scheme.onTertiaryContainer)
            val (background,textColor)=palette[(m.id%palette.size).toInt().coerceAtLeast(0)]
            val (color,ink)=m.calendarColors(background,textColor)
            val description=listOf(m.calendarTitle,Solar.label(LocalDate.ofEpochDay(day)),m.clockLabel(),m.location.trim().takeUnless{weekly}.orEmpty()).filter{it.isNotEmpty()}.joinToString("، ")
            Surface(onClick={open(m.id)},shape=RoundedCornerShape(if(weekly) 5.dp else 10.dp),color=color,contentColor=ink,
                modifier=Modifier.offset(x=column*placement.lane,y=hourHeight*(start/60f)).width(column).height(height).padding(1.dp).testTag("meeting_card_${m.id}").semantics{contentDescription=description}) {
                val locationHeight=if(m.location.isNotBlank()) locationLine else 0.dp
                val titleSpace=height-locationHeight
                val compact=titleSpace<titleLine*2+16.dp
                Column(Modifier.fillMaxSize().padding(horizontal=if(weekly) 3.dp else 8.dp,vertical=if(compact) 1.dp else 6.dp),verticalArrangement=if(compact) Arrangement.Center else Arrangement.Top) {
                    val titleLines=if(compact) 1 else ((titleSpace.value-14)/titleLine.value).toInt().coerceIn(1,if(weekly) 6 else 3)
                    CalendarMeetingHeadline(m,titleStyle,titleLines,showLocation=!weekly)
                    if(expanded && height>160.dp) {
                        if(weekly && m.location.isNotBlank()) Text(m.location,fontSize=10.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                        if(m.notes.isNotBlank()) Text(m.notes,fontSize=if(weekly) 10.sp else 12.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                }
            }
        }
        dense.forEach {group->
            val groupHeight=hourHeight*((group.end-group.start)/60f)
            val hasCancelled=group.meetings.any{it.cancelled}
            Surface(onClick={show=group},shape=RoundedCornerShape(8.dp),
                color=if(hasCancelled) scheme.errorContainer else scheme.secondaryContainer,
                contentColor=if(hasCancelled) scheme.onErrorContainer else scheme.onSecondaryContainer,
                modifier=Modifier.offset(y=hourHeight*(group.start/60f)).fillMaxWidth().height(groupHeight).padding(1.dp).testTag("meeting_dense_${day}_${group.meetings.first().id}").semantics{contentDescription="${group.meetings.size.fa()} جلسهٔ هم‌پوشان - برای مشاهده لمس کنید"}) {
                Column(Modifier.padding(if(weekly) 3.dp else 8.dp),verticalArrangement=Arrangement.Center,horizontalAlignment=if(weekly) Alignment.CenterHorizontally else Alignment.Start) {
                    if(weekly) CountBadge(group.meetings.size,"جلسات هم‌پوشان") else CountLabel("جلسات هم‌پوشان",group.meetings.size)
                    if(!weekly && groupHeight>80.dp) Text("مشاهده و انتخاب جلسه",style=MaterialTheme.typography.labelSmall)
                }
            }
        }
        if(now.toLocalDate().toEpochDay()==day) Box(Modifier.fillMaxWidth().height(2.dp).offset(y=hourHeight*((now.hour*60+now.minute)/60f)).background(scheme.error))
    }
    show?.let {group->AlertDialog(onDismissRequest={show=null},title={Text(Solar.label(LocalDate.ofEpochDay(day)))},text={
        LazyColumn(Modifier.heightIn(max=420.dp).testTag("dense_meeting_list"),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            items(group.meetings,key={it.id}) {m->OutlinedCard(onClick={show=null;open(m.id)},modifier=Modifier.fillMaxWidth().testTag("dense_meeting_${m.id}")) {
                Column(Modifier.padding(12.dp)) {
                    Text(m.calendarTitle,style=MaterialTheme.typography.titleSmall,color=if(m.cancelled) scheme.error else LocalContentColor.current)
                    if(!weekly && m.location.isNotBlank())
                        Text(m.location.trim(),style=calendarLocationStyle(),maxLines=1,overflow=TextOverflow.Ellipsis)
                    val detail=if(weekly && m.location.isNotBlank()) "${m.clockLabel()} · ${m.location.trim()}" else m.clockLabel()
                    Text(detail,style=MaterialTheme.typography.bodySmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }}
        }
    },confirmButton={TextButton(onClick={show=null}){Text("بستن")}})}
}
