package ir.peygir.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.*

data class DayReview(val tasks: List<Resolution>, val meetings: List<Meeting>, val recordings: List<Recording>)
object ReviewDays {
    fun forDay(data: Snapshot, day: Long, byReminders: Boolean, zone: ZoneId = ZoneId.systemDefault()): DayReview {
        val taskIds=if(byReminders) data.reminders.filter { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate().toEpochDay()==day }.map {it.taskId}.toSet() else emptySet()
        return DayReview(
            data.tasks.filter {if(byReminders) it.id in taskIds else it.due==day}.sortedWith(compareBy<Resolution>{it.status==Status.DONE}.thenByDescending{it.priority.ordinal}.thenBy{it.id}),
            emptyList(),
            emptyList()
        )
    }
}

@Composable internal fun TodayScreen(
    data: Snapshot, today: Long, now: LocalTime, selected: Long, select: (Long)->Unit,
    edit: (Resolution)->Unit, status: (Long,Status)->Unit, openMeeting: (Long)->Unit,
    followup: ()->Unit, overdue: ()->Unit, add: (Long)->Unit, addMeeting: ()->Unit,
    startInReview: Boolean = false,
) {
    val context=LocalContext.current
    val role=OrgAccess.role(context)
    var review by rememberSaveable {mutableStateOf(startInReview || selected!=today)}
    if(review) {
        Column(Modifier.fillMaxSize()) {
            TextButton(onClick={review=false}) {Text("بازگشت به امروز")}
            Box(Modifier.weight(1f)) {
                DailyReviewScreen(data,today,selected,select,edit,status,openMeeting,{},overdue,add)
            }
        }
        return
    }

    val minute=now.hour*60+now.minute
    val next=remember(data.meetings,today,minute) {
        data.meetings.filter{it.date>today || it.date==today && (it.start ?: -1)>=minute}
            .minWithOrNull(MeetingSchedule.order)
    }
    val approvals=remember(data.tasks,role) {
        if(role=="manager") data.tasks.filter{it.status!=Status.DONE && (it.status==Status.REVIEW || Presentation.pendingExtension(it))}
        else emptyList()
    }
    val urgent=remember(data.tasks,today,role,approvals) {
        data.tasks.filter{it.status!=Status.DONE && it.due<=today && it !in approvals}
            .sortedWith(Presentation.order(today,role))
    }
    LazyColumn(
        Modifier.fillMaxSize().testTag("today_screen"),
        contentPadding=PaddingValues(16.dp,8.dp,16.dp,24.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().testTag("section_swipe_3"),verticalAlignment=Alignment.CenterVertically) {
                Text("امروز",Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall)
                Text(Solar.label(LocalDate.ofEpochDay(today)),style=MaterialTheme.typography.bodyMedium)
            }
        }
        item {
            Text("جلسهٔ بعدی",style=MaterialTheme.typography.titleMedium)
            if(next!=null) {
                Spacer(Modifier.height(8.dp))
                MeetingCalendarCard(next,data,emptyList(),role=="deputy",openMeeting,null)
            } else Text("جلسه‌ای در برنامهٔ پیش رو نیست",style=MaterialTheme.typography.bodyMedium)
            if(role!="deputy") TextButton(onClick=addMeeting) {Text("جلسهٔ جدید")}
        }
        if(approvals.isNotEmpty()) {
            item {Text("منتظر تصمیم شما",style=MaterialTheme.typography.titleMedium)}
            items(approvals.take(1),key={it.id}) {task->TaskCard(task,null,today,{edit(task)}){status(task.id,it)}}
            item {TextButton(onClick=followup) {Text("همهٔ موارد در پیگیری")}}
        }
        item {
            Text("مصوبات نیازمند اقدام",style=MaterialTheme.typography.titleMedium)
            if(urgent.isEmpty()) Text("مصوبهٔ معوق یا سررسید امروز ندارید",style=MaterialTheme.typography.bodyMedium)
            if(role!="deputy") FilledTonalButton(onClick={add(today)}) {Text("مصوبهٔ جدید")}
        }
        items(urgent.take(2),key={it.id}) {task->TaskCard(task,null,today,{edit(task)}){status(task.id,it)}}
        if(urgent.size>2) item {TextButton(onClick=followup) {Text("مشاهدهٔ پیگیری‌ها")}}
        item {OutlinedButton(onClick={select(today);review=true}) {Text("مرور سررسیدهای روزانه")}}
    }
}

@Composable fun DailyReviewScreen(data: Snapshot, today: Long, selected: Long, select: (Long)->Unit, edit: (Resolution)->Unit, status: (Long,Status)->Unit, openMeeting: (Long)->Unit, openRecording: (Recording)->Unit, overdue: ()->Unit, add: (Long)->Unit) {
    val min=remember {Solar.toDate(1200,1,1)!!.toEpochDay()}
    val max=remember {Solar.toDate(1600,12,29)!!.toEpochDay()}
    val pager=rememberPagerState(initialPage=(selected.coerceIn(min,max)-min).toInt(),pageCount={(max-min+1).toInt()})
    val scope=rememberCoroutineScope()
    var picker by rememberSaveable {mutableStateOf(false)}
    var reminders by rememberSaveable {mutableStateOf(false)}
    val meetings=remember(data.meetings){data.meetings.associateBy{it.id}}
    val day=min+pager.currentPage
    fun go(value: Long) {scope.launch {pager.animateScrollToPage((value.coerceIn(min,max)-min).toInt())}}
    LaunchedEffect(day) {select(day)}
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal=8.dp).testTag("section_swipe_3"),verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick={go(day-1)},enabled=day>min) {Icon(Icons.AutoMirrored.Outlined.ArrowBack,"روز قبل")}
            TextButton(onClick={picker=true},modifier=Modifier.weight(1f)) {Text(Solar.label(LocalDate.ofEpochDay(day)),fontWeight=FontWeight.Bold);Spacer(Modifier.width(4.dp));Icon(Icons.Outlined.ExpandMore,null,Modifier.size(18.dp))}
            IconButton(onClick={go(day+1)},enabled=day<max) {Icon(Icons.AutoMirrored.Outlined.ArrowForward,"روز بعد")}
            TextButton(onClick={go(today)},enabled=day!=today) {Text("امروز")}
            if(!OrgAccess.deputy(LocalContext.current)) IconButton(onClick={add(day)}){Icon(Icons.Outlined.Add,"ثبت مصوبه برای این روز")}
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            val start=LocalDate.ofEpochDay(day).minusDays(((LocalDate.ofEpochDay(day).dayOfWeek.value+1)%7).toLong())
            repeat(7) {i->
                val date=start.plusDays(i.toLong())
                val chosen=date.toEpochDay()==day
                Surface(onClick={go(date.toEpochDay())},modifier=Modifier.weight(1f),shape=RoundedCornerShape(14.dp),color=if(chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(vertical=6.dp),horizontalAlignment=Alignment.CenterHorizontally) {Text(listOf("ش","ی","د","س","چ","پ","ج")[i],style=MaterialTheme.typography.labelSmall);Text(Solar.parts(date).day.fa(),style=MaterialTheme.typography.titleSmall,fontWeight=if(chosen) FontWeight.Bold else FontWeight.Normal)}
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically) {
            FilterChip(!reminders,{reminders=false},label={Text("سررسیدها")})
            Spacer(Modifier.width(8.dp))
            FilterChip(reminders,{reminders=true},label={Text("یادآوری‌ها")})
            Spacer(Modifier.weight(1f))
            Text("ورق بزنید",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(Modifier.padding(horizontal=16.dp))
        HorizontalPager(pager,modifier=Modifier.weight(1f).testTag("daily_pager"),key={min+it}) {index->
            val at=min+index
            val review=remember(data,at,reminders) {ReviewDays.forDay(data,at,reminders)}
            LazyColumn(Modifier.fillMaxSize().testTag("review_day_$at"),contentPadding=PaddingValues(16.dp,12.dp,16.dp,24.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                item {CountLabel("مصوبات",review.tasks.size,style=MaterialTheme.typography.labelSmall)}
                if(at==today) {
                    val count=data.tasks.count{it.status!=Status.DONE && it.due<today}
                    if(count>0) item {TextButton(onClick=overdue,contentPadding=PaddingValues(horizontal=0.dp)) {Icon(Icons.Outlined.History,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp));CountLabel("مصوبات معوق روزهای قبل",count,color=MaterialTheme.colorScheme.error)}}
                }
                items(review.tasks,key={"task_${it.id}"}) {t->
                    Column {
                        TaskCard(t,meetings[t.meetingId]?.title,today,{edit(t)}){status(t.id,it)}
                        if(reminders) {
                            val times=data.reminders.filter{it.taskId==t.id && Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()==at}
                            Text(times.joinToString(" - "){Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalTime().toString().fa()+if(it.delivered) " ✓" else ""},Modifier.padding(start=16.dp,top=2.dp),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if(review.tasks.isEmpty() && review.meetings.isEmpty() && review.recordings.isEmpty()) item {Column(Modifier.fillMaxWidth().padding(vertical=28.dp),horizontalAlignment=Alignment.CenterHorizontally) {Text(if(reminders) "یادآوری‌ای برای این روز ندارید." else "این صفحه هنوز خالی است.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant);if(!OrgAccess.deputy(LocalContext.current)) TextButton(onClick={add(at)}){Text("ثبت مصوبه برای این روز")}}}
            }
        }
    }
    if(picker) SolarPicker(LocalDate.ofEpochDay(day),{picker=false}) {picker=false;go(it.toEpochDay())}
}
