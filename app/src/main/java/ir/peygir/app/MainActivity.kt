package ir.peygir.app

import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val accountRequest=mutableStateOf<String?>(null)
    private val request=mutableStateOf(0L)
    private val requestReport=mutableStateOf(false)
    private val meetingRequest=mutableStateOf(0L)
    private val sharedRequest=mutableStateOf<String?>(null)
    private val widgetRequest=mutableStateOf<WidgetLaunch?>(null)
    override fun attachBaseContext(base: Context) {
        val c=Configuration(base.resources.configuration).apply { setLocale(Locale("fa"));setLayoutDirection(Locale("fa")) }
        super.attachBaseContext(base.createConfigurationContext(c))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState);enableEdgeToEdge()
        accountRequest.value=accountForIntent(intent);request.value=intent.getLongExtra("task_id",0);widgetRequest.value=WidgetLaunch.from(intent);sharedRequest.value=intent.getStringExtra("shared_record");meetingRequest.value=intent.getLongExtra("meeting_id",0)
        requestReport.value=intent.getBooleanExtra("report_task",false)
        setContent {PeygirEntry {PeygirApp(requestAccount=accountRequest.value,requestTask=request.value,consume={accountRequest.value=null;request.value=0;widgetRequest.value=null;sharedRequest.value=null;meetingRequest.value=0;requestReport.value=false},widgetLaunch=widgetRequest.value,sharedRecord=sharedRequest.value,requestMeeting=meetingRequest.value,reportTask=requestReport.value)}}
    }
    private fun accountForIntent(intent: Intent): String? = if(intent.hasExtra(Accounts.EXTRA)) intent.getStringExtra(Accounts.EXTRA) else if(Accounts.list(this).size>1 && (intent.hasExtra("task_id") || intent.hasExtra("meeting_id") || intent.hasExtra("shared_record") || WidgetLaunch.from(intent)!=null)) "invalid" else null
    override fun onNewIntent(intent: Intent) {super.onNewIntent(intent);setIntent(intent);accountRequest.value=accountForIntent(intent);request.value=intent.getLongExtra("task_id",0);widgetRequest.value=WidgetLaunch.from(intent);sharedRequest.value=intent.getStringExtra("shared_record");meetingRequest.value=intent.getLongExtra("meeting_id",0);requestReport.value=intent.getBooleanExtra("report_task",false)}
    override fun onStart() {
        super.onStart()
        AppUpdater.onForeground(this)
    }
}

@Composable internal fun PeygirApp(requestTask: Long = 0, consume: () -> Unit = {}, widgetLaunch: WidgetLaunch? = null,sharedRecord: String?=null,requestMeeting: Long=0,initialSection: Int?=null,calendarClock: ()->java.time.LocalDateTime = {java.time.LocalDateTime.now()},requestAccount: String?=null,reportTask: Boolean=false) {
    val root=Accounts.root(LocalContext.current)
    val profileRevision by Accounts.revision.collectAsState()
    val active=remember(profileRevision){Accounts.active(root)}
    val invalid=requestAccount!=null && Accounts.profile(root,requestAccount)==null && !(requestAccount.isEmpty() && Accounts.list(root).isEmpty())
    LaunchedEffect(requestAccount,active) {if(!invalid && requestAccount!=null && requestAccount!=active) withContext(Dispatchers.IO){Accounts.select(root,requestAccount)}}
    if(invalid) PeygirTheme("system"){Surface(Modifier.fillMaxSize()){Column(Modifier.fillMaxSize().padding(24.dp),verticalArrangement=Arrangement.Center){Text("حساب مربوط به این اعلان یا ویجت در دسترس نیست. شرکت را از داخل پیگیر انتخاب کنید.");Button(onClick=consume){Text("بازکردن پیگیر")}}}}
    else if(requestAccount!=null && requestAccount!=active) PeygirTheme("system"){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()}}
    else key(active) {CompositionLocalProvider(LocalContext provides Accounts.context(root,active)) {PeygirCompanyApp(requestTask,consume,widgetLaunch,sharedRecord,requestMeeting,initialSection,calendarClock,reportTask)}}
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun PeygirCompanyApp(requestTask: Long = 0, consume: () -> Unit = {}, widgetLaunch: WidgetLaunch? = null,sharedRecord: String?=null,requestMeeting: Long=0,initialSection: Int?=null,calendarClock: ()->java.time.LocalDateTime = {java.time.LocalDateTime.now()},reportTask: Boolean=false) {
    val context=LocalContext.current
    val store=remember {Store.get(context)}
    val accountRevision by SharedSync.revision.collectAsState()
    val serverState by SharedSync.connection.state.collectAsState()
    val serverWorking by SharedSync.working.collectAsState()
    val sharedAccount=SharedCredentials(context).connected()
    var serverDetails by remember {mutableStateOf(false)}
    var companiesOpen by remember {mutableStateOf(false)}
    var calendarFocus by remember {mutableIntStateOf(0)}
    val deputy=OrgAccess.deputy(context)
    val role=OrgAccess.role(context)
    val prefs=remember {context.getSharedPreferences("settings",0)}
    val options=rememberUserOptions()
    var mode by rememberSaveable {mutableStateOf(prefs.getString("theme","system") ?: "system")}
    var dynamicColors by rememberSaveable {mutableStateOf(prefs.getBoolean("dynamic_colors",false))}
    var settingsRevision by remember {mutableIntStateOf(0)}
    var data by remember {mutableStateOf(Snapshot())}
    var loading by remember {mutableStateOf(true)}
    var loadError by remember {mutableStateOf(false)}
    var revision by remember {mutableIntStateOf(0)}
    var today by remember {mutableLongStateOf(LocalDate.now().toEpochDay())}
    var minuteNow by remember {mutableStateOf(calendarClock().toLocalTime().truncatedTo(ChronoUnit.MINUTES))}
    val pageOrder=listOf(3,2,1,0)
    val startSection=remember {initialSection ?: options.launchSection(prefs.getInt("last_section",3))}
    val pager=rememberPagerState(initialPage=pageOrder.indexOf(startSection).coerceAtLeast(0),pageCount={4})
    LaunchedEffect(pager.settledPage) {prefs.edit().putInt("last_section",pageOrder[pager.settledPage]).apply()}
    val page=pageOrder[pager.currentPage]
    var settingsOpen by rememberSaveable {mutableStateOf(false)}
    var settingsGroup by rememberSaveable {mutableStateOf("")}
    val sectionState=rememberSaveableStateHolder()
    val calendarState=rememberSaveableStateHolder()
    var filter by rememberSaveable {mutableStateOf("open")}
    var calendarDay by rememberSaveable {mutableLongStateOf(LocalDate.now().toEpochDay())}
    var calendarVersion by rememberSaveable {mutableIntStateOf(0)}
    var previousCalendarVersion by remember {mutableIntStateOf(calendarVersion)}
    LaunchedEffect(calendarVersion) {
        if(previousCalendarVersion!=calendarVersion) {
            calendarState.removeState(previousCalendarVersion)
            previousCalendarVersion=calendarVersion
        }
    }
    var calendarMode by rememberSaveable {mutableStateOf(options.calendar)}
    var previousCalendarPreference by remember {mutableStateOf(options.calendar)}
    LaunchedEffect(options.calendar) {if(previousCalendarPreference!=options.calendar) {calendarMode=options.calendar;calendarVersion++;previousCalendarPreference=options.calendar}}
    var selectedMeeting by rememberSaveable {mutableLongStateOf(0)}
    var meetingReturnPage by rememberSaveable {mutableIntStateOf(2)}
    var editTask by rememberSaveable {mutableStateOf<String?>(null)}
    var taskEditing by rememberSaveable {mutableStateOf(false)}
    var reportInitially by rememberSaveable {mutableStateOf(false)}
    var proposalSource by rememberSaveable {mutableStateOf("")}
    val drafts=remember {context.getSharedPreferences("drafts",0)}
    var savedProposals by rememberSaveable {mutableStateOf("")}
    var batchSource by rememberSaveable {mutableStateOf("")}
    var editorSession by rememberSaveable {mutableIntStateOf(0)}
    var draftSession by rememberSaveable {mutableStateOf(java.util.UUID.randomUUID().toString())}
    var draftsCleaned by remember {mutableStateOf(false)}
    var sourceRecording by rememberSaveable {mutableStateOf<Long?>(null)}
    var reviewRequestVersion by rememberSaveable {mutableIntStateOf(0)}
    var newMeetingDay by rememberSaveable {mutableLongStateOf(LocalDate.now().toEpochDay())}
    var newMeetingStart by rememberSaveable {mutableStateOf<Int?>(null)}
    var newMeetingTemplate by rememberSaveable {mutableStateOf<String?>(null)}
    var recordingForInput by rememberSaveable {mutableStateOf<Long?>(null)}
    var reviewDay by rememberSaveable {mutableLongStateOf(LocalDate.now().toEpochDay())}
    var editMeeting by rememberSaveable {mutableStateOf<Long?>(null)}
    var deletingMeeting by rememberSaveable {mutableStateOf<Long?>(null)}
    var busy by remember {mutableStateOf(false)}
    var editorFeedback by remember {mutableStateOf("")}
    val snackbar=remember {SnackbarHostState()}
    val scope=rememberCoroutineScope()
    fun navigate(index: Int) {
        settingsOpen=false
        val target=pageOrder.indexOf(index)
        // Change pages during the next layout, after editor and selection state has been applied.
        if(pager.currentPage!=target || pager.isScrollInProgress) pager.requestScrollToPage(target)
    }
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    fun message(text: String) {scope.launch {snackbar.showSnackbar(text)}}
    var saveSyncBaseline by rememberSaveable {mutableStateOf<Long?>(null)}
    LaunchedEffect(serverState.lastSuccess,accountRevision,saveSyncBaseline) {
        val baseline=saveSyncBaseline ?: return@LaunchedEffect
        if(serverState.lastSuccess>baseline && withContext(Dispatchers.IO){SharedStore(store).counts()}== (0 to 0)) {
            saveSyncBaseline=null
            message("همگام شد")
        }
    }
    fun action(success: String, finished: () -> Unit = {}, block: () -> Unit) {
        if(busy) return
        busy=true;editorFeedback=""
        scope.launch {
            try {
                data=withContext(Dispatchers.IO) {block();store.snapshot()}
                loadError=false
                finished();revision++
                val queued=sharedAccount && success.isNotBlank() &&
                    withContext(Dispatchers.IO){SharedStore(store).counts().first>0}
                if(queued) saveSyncBaseline=serverState.lastSuccess
                SharedSync.request(context)
                if(success.isNotBlank()) message(if(queued) "روی این گوشی ذخیره شد؛ در انتظار همگام‌سازی" else success)
                withContext(Dispatchers.IO) {runCatching {Reminders.process(context);ReviewWidget.updateAll(context)}}
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {val text=e.message?.takeIf { it.any { c -> c in 'آ'..'ی' } } ?: "ثبت تغییرات ناموفق بود؛ دوباره امتحان کنید.";editorFeedback=text;message(text)}
            finally {busy=false}
        }
    }
    LaunchedEffect(Unit) {drafts.edit().clear().apply()}
    LaunchedEffect(store) {store.externalChanges.collect {if(it>0) revision++}}
    LaunchedEffect(editTask,editMeeting,deletingMeeting) {editorFeedback=""}
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            revision++;calendarFocus++
            withContext(Dispatchers.IO) {runCatching {Reminders.process(context);ReviewWidget.updateAll(context)}}
            SharedJobs.schedule(context);ServerNetwork.observe(context)
            SharedSync.request(context)
            while(isActive) {
                today=LocalDate.now().toEpochDay()
                minuteNow=calendarClock().toLocalTime().truncatedTo(ChronoUnit.MINUTES)
                delay(5_000)
            }
        }
    }
    LaunchedEffect(revision) {
        try {
            val loaded=withContext(Dispatchers.IO) {if(!draftsCleaned) {store.discardDraftRecordings(except=if(editTask!=null) draftSession else null);draftsCleaned=true};Triple(store.snapshot(),Organization.users(store),Organization.contactNames(store))}
            if(store.isVisible()){data=loaded.first;store.publishPeople(loaded.second,loaded.third)}
            loadError=false;loading=false
        }
        catch(e:CancellationException) {throw e}
        catch(e:Exception) {loadError=true;loading=false;android.util.Log.e("Peygir","Snapshot load failed",e);message("خواندن اطلاعات ناموفق بود؛ دوباره تلاش کنید.")}
    }
    fun discardEditor() {store.discardDraftRecordings(draftSession);revision++;editTask=null;proposalSource="";sourceRecording=null;recordingForInput=null;batchSource="";savedProposals=""}
    fun beginSession() {store.discardDraftRecordings(draftSession);draftSession=java.util.UUID.randomUUID().toString();editorSession++;proposalSource="";batchSource="";savedProposals="";recordingForInput=null;sourceRecording=null}
    fun openTask(task: Resolution) {beginSession();reportInitially=false;taskEditing=false;editTask=task.encode()}
    fun newTask(meetingId: Long? = selectedMeeting.takeIf{page==2 && it>0}, due: Long = if(page==3) reviewDay else LocalDate.now().plusDays(1).toEpochDay(), recordingId: Long? = null) {if(deputy) return;beginSession();taskEditing=true;recordingForInput=recordingId;editTask=Resolution(meetingId=meetingId,due=due).encode()}
    fun newMeeting(day: Long = LocalDate.now().toEpochDay(),start: Int? = null) {
        if(deputy) return
        if(editTask!=null) discardEditor()
        meetingReturnPage=page
        newMeetingDay=day;newMeetingStart=start;newMeetingTemplate=null;editMeeting=0
    }
    fun openMeeting(id: Long, returnPage: Int = page) {
        meetingReturnPage=returnPage
        selectedMeeting=id
        navigate(2)
    }
    fun closeMeeting() {
        selectedMeeting=0
        if(meetingReturnPage!=2) navigate(meetingReturnPage)
    }
    fun copyMeeting(source: Meeting) {
        if(deputy) return
        val draft=MeetingCopies.draft(source)
        newMeetingTemplate=MeetingCopies.encode(draft);newMeetingDay=draft.date;newMeetingStart=draft.start;editMeeting=0;navigate(2)
    }
    LaunchedEffect(requestTask,requestMeeting,widgetLaunch,data.tasks,data.meetings,loading,reportTask) {
        if(requestMeeting>0 && !loading) {data.meetings.find{it.id==requestMeeting}?.let{openMeeting(it.id,2)};consume()}
        else if(requestTask>0 && !loading) {
            data.tasks.find{it.id==requestTask}?.let{openTask(it);reportInitially=reportTask}
            navigate(1);consume()
        } else if(widgetLaunch!=null && !loading) {
            val day=WidgetDays.clamp(widgetLaunch.day)
            when(widgetLaunch.kind) {
                WidgetLaunch.NEW_TASK -> {editMeeting=null;newTask(meetingId=null,due=day)}
                WidgetLaunch.NEW_MEETING -> newMeeting(day)
                WidgetLaunch.MEETINGS -> {if(editTask!=null) discardEditor();editMeeting=null;selectedMeeting=0;calendarDay=day;calendarMode="DAY";calendarVersion++;navigate(2)}
                WidgetLaunch.REVIEW -> {if(editTask!=null) discardEditor();editMeeting=null;reviewDay=day;reviewRequestVersion++;navigate(3)}
            }
            consume()
        }
    }
    LaunchedEffect(sharedRecord,data,loading) {
        if(sharedRecord!=null && !loading) {
            val match=withContext(Dispatchers.IO){SharedStore(store).remoteLocalId(sharedRecord)}
            if(match!=null) {if(match.first=="meeting") openMeeting(match.second,2) else data.tasks.find{it.id==match.second}?.let{openTask(it);navigate(1)};consume()}
            else SharedSync.request(context)
        }
    }
    if(serverDetails && sharedAccount) {
        var counts by remember {mutableStateOf(0 to 0)}
        var lastSaved by remember {mutableLongStateOf(0)}
        LaunchedEffect(revision,accountRevision,serverState.checking) {
            val result=withContext(Dispatchers.IO) {
                SharedStore(store).counts() to context.getSharedPreferences("shared_status",0).getLong("last",0)
            }
            counts=result.first;lastSaved=result.second
        }
        fun accountSettings() {
            serverDetails=false;settingsGroup="account";settingsOpen=true
        }
        AlertDialog(onDismissRequest={serverDetails=false},title={Text("همگام‌سازی این شرکت")},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(if(serverWorking) "در حال ارسال و دریافت…" else serverState.label,style=MaterialTheme.typography.titleSmall)
                if(serverWorking) LinearProgressIndicator(Modifier.fillMaxWidth())
                CountLabel("در انتظار ارسال",counts.first)
                if(counts.second>0) {
                    CountLabel("تغییر هم‌زمان نیازمند بررسی",counts.second,color=MaterialTheme.colorScheme.error)
                    TextButton(onClick=::accountSettings) {Text("بررسی تغییرهای هم‌زمان")}
                }
                val last=maxOf(serverState.lastSuccess,lastSaved)
                if(last>0) {
                    val at=java.time.Instant.ofEpochMilli(last).atZone(java.time.ZoneId.systemDefault())
                    Text("آخرین همگام‌سازی: ${Solar.label(at.toLocalDate())} - ${at.toLocalTime().withNano(0).withSecond(0).toString().fa()}",style=MaterialTheme.typography.bodySmall)
                }
                if(!serverState.connected && !serverState.loginRequired)
                    Text("با برگشت اتصال، ارسال خودکار ادامه پیدا می‌کند.",style=MaterialTheme.typography.bodySmall)
            }
        },confirmButton={TextButton(onClick={
            if(serverState.loginRequired) accountSettings() else {revision++;SharedSync.request(context)}
        },enabled=!serverWorking){Text(if(serverState.loginRequired) "ورود دوباره" else "همگام‌سازی اکنون")}},
            dismissButton={TextButton(onClick={serverDetails=false}){Text("بستن")}})
    }
    var lastPrincipal by remember {mutableStateOf(OrgAccess.company(context)+"|"+OrgAccess.id(context))}
    LaunchedEffect(accountRevision,data.tasks,data.meetings) {
        val principal=OrgAccess.company(context)+"|"+OrgAccess.id(context)
        if(principal!=lastPrincipal) {if(editTask!=null) discardEditor();editMeeting=null;deletingMeeting=null;newMeetingTemplate=null;newMeetingStart=null;selectedMeeting=0;lastPrincipal=principal}
        if(deputy && editTask!=null) {val id=decodeTask(editTask!!).id;if(id>0 && data.tasks.none{it.id==id}) discardEditor()}
        if(selectedMeeting>0 && data.meetings.none{it.id==selectedMeeting}) selectedMeeting=0
    }
    fun selectFilter(value: String) {filter=value;navigate(1);selectedMeeting=0}
    BackHandler(enabled=settingsOpen || page!=startSection || selectedMeeting>0) {
        when {settingsOpen -> settingsOpen=false;selectedMeeting>0 && page==2 -> closeMeeting();else -> navigate(startSection)}
    }
    PeygirTheme(mode=mode,dynamicColors=dynamicColors) {
        if(companiesOpen) CompanySwitcher({companiesOpen=false})
        Scaffold(
            topBar={TopAppBar(title={ServerTitle(Accounts.profile(context)?.label?.removePrefix("شرکت ") ?: if(settingsOpen) "تنظیمات" else if(selectedMeeting>0 && page==2) "جزئیات جلسه" else "پیگیر",serverState.takeIf{sharedAccount},compactTitle=Accounts.profile(context)!=null,switchCompany={companiesOpen=true}){serverDetails=true}},navigationIcon={if(settingsOpen || (selectedMeeting>0 && page==2)) IconButton(onClick={if(settingsOpen) settingsOpen=false else closeMeeting()}){Icon(Icons.AutoMirrored.Outlined.ArrowBack,"بازگشت")}},actions={if(!settingsOpen) {if(!deputy && page==0) {
                val awaiting=data.tasks.count{it.status==Status.REVIEW}
                if(role=="manager") {
                    if(awaiting>0) IconButton(onClick={selectFilter("review")},enabled=!loading && !busy){BadgedBox(badge={Badge{Text(if(awaiting>99) "۹۹+" else awaiting.fa())}}){Icon(Icons.Outlined.TaskAlt,"تأییدها")}}
                }
                FilledTonalButton(onClick={newTask()},enabled=!loading && !busy,contentPadding=PaddingValues(horizontal=12.dp)) {
                    Icon(Icons.Outlined.Add,null,Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp));Text("ثبت مصوبه",maxLines=1)
                }
            };ServerRefresh(serverWorking){revision++;SharedSync.request(context)};IconButton(onClick={settingsGroup="";settingsOpen=true}){Icon(Icons.Outlined.Settings,"تنظیمات")}}})},
            bottomBar={NavigationBar {listOf("امروز" to Icons.Outlined.CalendarMonth,"جلسات" to Icons.Outlined.Groups,"مصوبات" to Icons.Outlined.TaskAlt,"پیگیری" to Icons.Outlined.Checklist).forEachIndexed { i,(label,icon) -> NavigationBarItem(modifier=Modifier.testTag("main_tab_${pageOrder[i]}"),selected=!settingsOpen && page==pageOrder[i],onClick={navigate(pageOrder[i]);selectedMeeting=0},icon={val awaiting=if(role=="manager" && pageOrder[i]==0) data.tasks.count{it.status!=Status.DONE && (it.status==Status.REVIEW || Presentation.pendingExtension(it))} else 0
                Box(Modifier.size(32.dp),contentAlignment=Alignment.Center){Icon(icon,null,Modifier.size(24.dp));if(awaiting>0) Badge(containerColor=MaterialTheme.colorScheme.primary,modifier=Modifier.align(Alignment.TopEnd).testTag("approval_badge").semantics{contentDescription="${awaiting.fa()} مصوبه نیازمند تأیید"}){Text(if(awaiting>99) "۹۹+" else awaiting.fa())}}},label={Text(label,maxLines=1)})}}},
            snackbarHost={SnackbarHost(snackbar)}
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
            if(!settingsOpen && !loading) AppUpdateNotice(::message)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if(loading) CircularProgressIndicator(Modifier.align(Alignment.Center))
                else if(loadError) Column(Modifier.align(Alignment.Center),horizontalAlignment=Alignment.CenterHorizontally) {Text("اطلاعات خوانده نشد.");Button(onClick={revision++}){Text("تلاش دوباره")}}
                else if(settingsOpen) key(settingsRevision) {SettingsScreen(mode,{mode=it;prefs.edit().putString("theme",it).apply()},::message,dynamicColors,{dynamicColors=it;prefs.edit().putBoolean("dynamic_colors",it).apply()},{
                    mode=prefs.getString("theme","system") ?: "system";dynamicColors=prefs.getBoolean("dynamic_colors",false)
                    selectedMeeting=0;settingsRevision++;revision++
                },showTitle=false,initialGroup=settingsGroup)}
                else HorizontalPager(pager,Modifier.fillMaxSize().testTag("sections_pager"),key={pageOrder[it]}) { position ->
                    val section=pageOrder[position]
                    sectionState.SaveableStateProvider(section) {
                        Column(Modifier.fillMaxSize().testTag("section_$section")) {
                            Box(Modifier.weight(1f)) {
                                when(section) {
                                    0 -> DashboardScreen(data,today,::selectFilter,::openTask,{id,s -> action("وضعیت به‌روز شد") {store.status(id,s)}},{navigate(3)},{newTask()},addMeeting={newMeeting()})
                                    1 -> TaskListScreen(data,today,filter,{filter=it},::openTask,
                                        {id,s->action("وضعیت به‌روز شد"){store.status(id,s)}},
                                        add=if(deputy || loading || busy) null else ({newTask()}))
                                    2 -> if(selectedMeeting==0L) calendarState.SaveableStateProvider(calendarVersion) {
                                        MeetingCalendarScreen(data,{openMeeting(it,2)},{newMeeting(it)},if(deputy) null else ({deletingMeeting=it}),initialDay=calendarDay,initialMode=calendarMode,createAt={day,start->newMeeting(day,start)},active=page==2,focusVersion=calendarFocus,clock=calendarClock)
                                    } else MeetingDetail(
                                        data,selectedMeeting,today,::openTask,{id,s->action("وضعیت به‌روز شد"){store.status(id,s)}},
                                        {if(!deputy) editMeeting=selectedMeeting},{newTask(selectedMeeting)},
                                        if(deputy) null else ({deletingMeeting=selectedMeeting}),
                                        copy=if(deputy) null else ({data.meetings.find{it.id==selectedMeeting}?.let(::copyMeeting)}),
                                        reminderChange={lead->val id=selectedMeeting;action(""){store.syncDb{MeetingAlerts.save(it,id,lead)}}},
                                        cancellationChange=if(deputy) null else ({cancelled->
                                            val id=selectedMeeting
                                            action(if(cancelled) "جلسه لغو شد" else "جلسه دوباره فعال شد") {store.cancelMeeting(id,cancelled)}
                                        }),
                                    )
                                    3 -> key(reviewRequestVersion) {
                                        TodayScreen(data,today,minuteNow,reviewDay,{reviewDay=it},::openTask,
                                            {id,s->action("وضعیت به‌روز شد"){store.status(id,s)}},{openMeeting(it,3)},
                                            {navigate(0)},{selectFilter("late")},{newTask(due=it)},{newMeeting(today)},reviewRequestVersion>0)
                                    }
                                }
                            }
                        }
                    }
                }
                if(busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
            }
        }
        editTask?.let { encoded -> key(editorSession,encoded) {
            val encodedTask=decodeTask(encoded)
            val task=data.tasks.find{it.id==encodedTask.id} ?: encodedTask
            if(task.id>0 && (!taskEditing || deputy)) TaskSummary(task,data,busy,::discardEditor,
                status={next->action(if(next==Status.DONE) "انجام مصوبه ثبت شد" else "وضعیت به‌روز شد",if(next in listOf(Status.DONE,Status.REVIEW)) ::discardEditor else ({})){store.status(task.id,next)}},
                followUp={text,onSaved->action("نتیجهٔ پیگیری ثبت شد",onSaved){store.addFollowUp(task.id,text)}},feedback=editorFeedback,edit={taskEditing=true},
                delete={action("مصوبه حذف شد",::discardEditor){store.deleteTask(task.id);Accounts.cancelTask(context,task.id.toInt())}},
                reschedule={t,rs,kind,reason->action("تغییر موعد ثبت شد",::discardEditor){store.saveTask(t,rs,kind,reason);Accounts.cancelTask(context,t.id.toInt())}},
                openMeeting={id->discardEditor();openMeeting(id)},
                reviewChange={target,note->action(if(target==Status.REVIEW) "گزارش برای تأیید ثبت شد" else "مصوبه برای اصلاح برگشت",::discardEditor){store.reviewTask(task.id,target,note)}},
                startReporting=reportInitially)
            else TaskEditor(task,data.meetings,data.reminders.filter{it.taskId==task.id},busy,::discardEditor,{t,rs->action("مصوبه ثبت شد",{
                val captured=proposalSource.isNotBlank()
                if(captured) {savedProposals=(savedProposals.split(',')+proposalSource).filter{it.isNotBlank()}.distinct().takeLast(500).joinToString(",")}
                val remaining=if(captured && task.id==0L) Extractor.extract(batchSource).filterNot{it.key() in savedProposals.split(',')} else emptyList()
                proposalSource="";recordingForInput=null
                if(remaining.isNotEmpty()) {store.discardDraftRecordings(draftSession);draftSession=java.util.UUID.randomUUID().toString();editorSession++;editTask=Resolution(meetingId=t.meetingId,due=t.due).encode()} else discardEditor()
            }){store.saveTask(t,rs,draftSession=draftSession,consumedRecording=sourceRecording);if(task.id>0 && t.due!=task.due) Accounts.cancelTask(context,task.id.toInt())}},if(task.id>0) ({action("مصوبه حذف شد",::discardEditor){store.deleteTask(task.id);Accounts.cancelTask(context,task.id.toInt())}}) else null,recordings=data.recordings+data.draftRecordings.filter{it.draftSession==draftSession},accepted=savedProposals.split(',').toSet(),recordingId=recordingForInput,refresh={revision++},message=::message,proposalSelected={proposalSource=it},initialSource=batchSource,batchChanged={batchSource=it},history=data.history.filter{it.taskId==task.id},feedback=editorFeedback,draftSession=draftSession,recordingUsed={sourceRecording=it},allTasks=data.tasks,followUps=data.followUps.filter{it.taskId==task.id},onFollowUp={text,onSaved->action("نتیجهٔ پیگیری ثبت شد",onSaved){store.addFollowUp(task.id,text)}},reschedule={t,rs,kind,reason->action("تغییر موعد ثبت شد",::discardEditor){store.saveTask(t,rs,kind,reason,draftSession,sourceRecording);Accounts.cancelTask(context,t.id.toInt())}})
        } }
        editMeeting?.let { id -> key(id,newMeetingTemplate) {
            val template=if(id==0L) newMeetingTemplate?.let{runCatching{MeetingCopies.decode(it)}.getOrNull()} else null
            val original=data.meetings.find{it.id==id}
            if(id==0L || original!=null) {
                fun closeEditor() {editMeeting=null;newMeetingTemplate=null;newMeetingStart=null}
                fun saveMeeting(meeting: Meeting, scope: MeetingScope) {
                    var saved=0L
                    action("جلسه ثبت شد",{closeEditor();openMeeting(saved,meetingReturnPage)}) {
                        saved=store.saveMeetingSeries(meeting,scope,original)
                    }
                }
                MeetingEditor(
                    original ?: template ?: Meeting(date=newMeetingDay),busy,::closeEditor,
                    save={saveMeeting(it,MeetingScope.SINGLE)},delete=if(id>0) ({deletingMeeting=id}) else null,
                    feedback=editorFeedback,initialStart=if(id==0L) newMeetingStart else null,
                    allMeetings=data.meetings,copied=template!=null,saveScoped=::saveMeeting,
                )
            }
        } }
        deletingMeeting?.takeUnless{deputy}?.let { id -> key(id) {
            val meeting=data.meetings.find{it.id==id}
            if(meeting!=null) {
                var deletionScope by rememberSaveable {mutableStateOf(MeetingScope.SINGLE)}
                AlertDialog(
                    onDismissRequest={if(!busy) deletingMeeting=null},
                    title={Text("حذف جلسه؟")},
                    text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text("«${meeting.title}»")
                        if(meeting.series!=null) MeetingScopeOptions(deletionScope,{deletionScope=it},enabled=!busy)
                        Text("مصوبات، یادآوری‌ها و صداهای جلسات حذف‌شده به‌صورت مستقل حفظ می‌شوند.")
                        TextButton(onClick={
                            action(if(meeting.cancelled) "جلسه دوباره فعال شد" else "وضعیت جلسه به لغوشده تغییر کرد",{deletingMeeting=null}) {
                                store.cancelMeeting(id,!meeting.cancelled)
                            }
                        },enabled=!busy) {Text(if(meeting.cancelled) "فعال‌کردن دوبارهٔ همین جلسه" else "علامت‌گذاری همین جلسه به‌عنوان لغوشده")}
                        if(editorFeedback.isNotBlank()) Text(editorFeedback,color=MaterialTheme.colorScheme.error)
                    }},
                    confirmButton={TextButton(onClick={
                        action("حذف انجام شد",{
                            deletingMeeting=null
                            if(data.meetings.none{it.id==selectedMeeting}) selectedMeeting=0
                            if(editMeeting!=0L && data.meetings.none{it.id==editMeeting}) editMeeting=null
                        }) {store.deleteMeeting(id,deletionScope)}
                    },enabled=!busy) {Text(if(busy) "در حال حذف…" else "حذف",color=MaterialTheme.colorScheme.error)}},
                    dismissButton={TextButton(onClick={deletingMeeting=null},enabled=!busy){Text("انصراف")}},
                )
            }
        } }
    }
}

@Composable fun EmptyCard(icon: ImageVector, title: String, subtitle: String, action: String? = null, click: () -> Unit = {}) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=18.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(title,style=MaterialTheme.typography.titleMedium)
            Text(subtitle,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
            if(action!=null) FilledTonalButton(onClick=click) {Text(action)}
        }
    }
}

@Composable fun DashboardScreen(data: Snapshot,today: Long,filter: (String)->Unit,edit: (Resolution)->Unit,status: (Long,Status)->Unit,review: ()->Unit,add: ()->Unit,addMeeting: (()->Unit)?=null) {
    val role=OrgAccess.role(LocalContext.current);val deputy=role=="deputy"
    val open=data.tasks.filter{it.status!=Status.DONE}.sortedWith(Presentation.order(today,role))
    val pending=open.filter{it.status==Status.REVIEW}
    val actionable=open.filter{it.status!=Status.REVIEW}
    val groups=buildList {
        if(role=="manager" && pending.isNotEmpty()) add(Triple("منتظر تأیید شما",pending,"review"))
        if(role=="manager") add(Triple("درخواست‌های تمدید",open.filter(Presentation::pendingExtension),"extensions"))
        if(deputy) {add(Triple("امروز من",actionable.filter{it.due==today},"today"));add(Triple("معوق‌های من",actionable.filter{it.due<today},"late"))}
        else {add(Triple("معوق",actionable.filter{it.due<today},"late"));add(Triple("امروز",actionable.filter{it.due==today},"today"))}
        add(Triple("نزدیک سررسید",actionable.filter{it.due in today+1..today+3},"near"))
    }.filter{it.second.isNotEmpty()}
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(16.dp,4.dp,16.dp,24.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        item {Row(Modifier.testTag("section_swipe_0"),verticalAlignment=Alignment.CenterVertically) {Text("برای پیگیری",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold);if(role=="assistant" && addMeeting!=null) TextButton(onClick=addMeeting){Text("ثبت جلسه")};IconButton(onClick=review){Icon(Icons.Outlined.CalendarMonth,"مرور روزانه")}}}
        if(groups.isEmpty()) item {EmptyCard(Icons.Outlined.TaskAlt,if(open.isEmpty()) "مصوبه‌ای برای پیگیری ندارید." else "اقدام فوری ندارید.",if(deputy) "مصوبات واگذارشده اینجا دیده می‌شوند." else "مصوبات امروز و معوق در این بخش دیده می‌شوند.")}
        groups.forEach{(title,records,key)->
            item {TextButton(onClick={filter(key)},contentPadding=PaddingValues(0.dp)){CountLabel(title,records.size,style=MaterialTheme.typography.titleSmall,color=if(key=="late") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)}}
            items(records.take(8),key={it.id}){t->TaskCard(t,null,today,{edit(t)}){status(t.id,it)}}
            if(records.size>8) item{TextButton(onClick={filter(key)}){CountLabel("همهٔ موارد",records.size,color=LocalContentColor.current)}}
        }
        if(role!="manager" && pending.isNotEmpty()) item {TextButton(onClick={filter("review")}){CountLabel("در انتظار تأیید رئیس",pending.size,color=LocalContentColor.current)}}
        item {TextButton(onClick={filter("open")},modifier=Modifier.fillMaxWidth()){CountLabel("همهٔ مصوبات باز",open.size,color=LocalContentColor.current)}}
    }
}

@Composable fun TaskCard(t: Resolution,meeting: String?,today: Long,edit: ()->Unit,status: (Status)->Unit) {
    val context=LocalContext.current
    val role=OrgAccess.role(context)
    val expanded=rememberUserOptions().cards=="full"
    val late=t.due<today && t.status!=Status.DONE
    val date=Solar.parts(LocalDate.ofEpochDay(t.due)).let{"${it.day.fa()} ${Solar.months[it.month-1]}"}
    val reviewExtension=role=="manager" && t.status!=Status.DONE && Presentation.pendingExtension(t)
    val primary=Presentation.taskAction(role,t).takeUnless{reviewExtension}
    Surface(onClick=edit,modifier=Modifier.fillMaxWidth().testTag("task_card_${t.id}"),shape=RoundedCornerShape(16.dp),color=MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.padding(start=12.dp,end=4.dp,top=8.dp,bottom=8.dp),verticalAlignment=Alignment.Top) {
            Column(Modifier.weight(1f).padding(vertical=2.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(t.title,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis,textDecoration=if(t.status==Status.DONE) TextDecoration.LineThrough else null)
                Text(t.owner.ifBlank{"بدون مسئول"},style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                Text("سررسید: ${if(t.due==today) "امروز" else date}${if(late) " - معوق" else ""}",style=MaterialTheme.typography.bodySmall,color=if(late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                TaskState(t)
                if(t.priority==Priority.URGENT) Text("فوری",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.error)
                if(expanded) {
                    if(t.description.isNotBlank()) Text(t.description,style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(!meeting.isNullOrBlank()) Text("جلسه: $meeting",style=MaterialTheme.typography.labelSmall,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(t.priority!=Priority.NORMAL && t.priority!=Priority.URGENT) Text("اولویت: ${t.priority.label}",style=MaterialTheme.typography.labelSmall)
                }
                if(reviewExtension) FilledTonalButton(onClick=edit) {Text("بررسی تمدید")}
                else if(primary!=null) FilledTonalButton(onClick={
                    if(primary.second==Status.REVIEW || t.status==Status.REVIEW) edit() else status(primary.second)
                }) {Text(if(role=="manager" && t.status==Status.REVIEW) "بررسی گزارش" else primary.first)}
            }
            PageActions("وضعیت و گزینه‌های ${t.title}",buildList {
                OrgAccess.statuses(context,t).filter{it!=t.status && it!=primary?.second && it!=Status.REVIEW && t.status!=Status.REVIEW}.forEach{state->add(PageAction(state.label,{status(state)}))}
                add(PageAction("جزئیات",edit))
            })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun MeetingsScreen(data: Snapshot,open: (Long)->Unit,add: ()->Unit,delete: ((Long)->Unit)? = null) {
    LazyColumn(contentPadding=PaddingValues(16.dp,8.dp,16.dp,24.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        item {Row(verticalAlignment=Alignment.CenterVertically){Text("دفتر جلسات",Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold);TextButton(onClick=add){Icon(Icons.Outlined.Add,null,Modifier.size(18.dp));Text("جلسهٔ تازه")}}}
        if(data.meetings.isEmpty()) item {EmptyCard(Icons.Outlined.Groups,"اولین جلسه را بسازید","مصوبات و فایل‌های صوتی هر جلسه را کنار هم نگه دارید.","ثبت جلسه",add)}
        items(data.meetings,key={it.id}) {m->
            val tasks=data.tasks.filter{it.meetingId==m.id}
            OutlinedCard(onClick={open(m.id)},shape=RoundedCornerShape(24.dp)) {Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {Row(verticalAlignment=Alignment.CenterVertically) {Icon(Icons.Outlined.FolderOpen,null,tint=MaterialTheme.colorScheme.primary);Spacer(Modifier.width(10.dp));Text(m.title,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold);if(delete!=null) IconButton(onClick={delete(m.id)}){Icon(Icons.Outlined.DeleteOutline,"حذف جلسهٔ ${m.title}",tint=MaterialTheme.colorScheme.onSurfaceVariant)}};Text(Solar.label(LocalDate.ofEpochDay(m.date)),style=MaterialTheme.typography.bodySmall);if(m.notes.isNotBlank()) Text(m.notes,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall);FlowRow(horizontalArrangement=Arrangement.spacedBy(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){CountLabel("مصوبات",tasks.size);CountLabel("انجام‌شده",tasks.count{it.status==Status.DONE})}}}
        }
    }
}
@Composable fun MeetingDetail(data: Snapshot,id: Long,today: Long,edit: (Resolution)->Unit,status: (Long,Status)->Unit,editMeeting: ()->Unit,add: ()->Unit,delete: (() -> Unit)? = null,copy: (() -> Unit)? = null,reminderChange: ((Int?)->Unit)?=null,cancellationChange: ((Boolean)->Unit)?=null) {
    val context=LocalContext.current;val deputy=OrgAccess.deputy(context);val role=OrgAccess.role(context)
    val people by Organization.members.collectAsState()
    val m=data.meetings.find{it.id==id} ?: return
    val tasks=data.tasks.filter{it.meetingId==id}.sortedWith(Presentation.order(today,role))
    var more by rememberSaveable(id){mutableStateOf(false)}
    val names=people.filter{it.id in m.attendees}.map{it.name}+m.guests
    LazyColumn(contentPadding=PaddingValues(16.dp,8.dp,16.dp,24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item {Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.testTag("section_swipe_2"),verticalAlignment=Alignment.Top) {Text(m.title,Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold);PageActions("گزینه‌های جلسه",buildList {
                if(!deputy) add(PageAction("ویرایش جلسه",editMeeting,"meeting_edit"))
                if(!deputy && copy!=null) add(PageAction("کپی جلسه",copy,"meeting_copy"))
                if(!deputy && cancellationChange!=null)
                    add(PageAction(if(m.cancelled) "فعال‌کردن دوبارهٔ جلسه" else "علامت‌گذاری به‌عنوان لغوشده",{cancellationChange(!m.cancelled)},"meeting_cancel"))
                if(!deputy && delete!=null) add(PageAction("حذف جلسه",delete,"meeting_delete",true))
            })}
            Text("${Solar.label(LocalDate.ofEpochDay(m.date))} - ${m.clockLabel()}",style=MaterialTheme.typography.bodyMedium)
            Text("ثبت‌کنندهٔ جلسه: ${m.creator ?: "نامشخص (جلسهٔ قدیمی)"}",style=MaterialTheme.typography.bodyMedium,modifier=Modifier.testTag("meeting_creator"))
            if(names.isNotEmpty()) {
                CountLabel("شرکت‌کنندگان",names.size)
                Text(names.joinToString("، "),style=MaterialTheme.typography.bodyMedium,modifier=Modifier.fillMaxWidth().testTag("meeting_attendees"))
            }
            if(m.cancelled) Text("جلسه لغو شده",color=MaterialTheme.colorScheme.onErrorContainer,modifier=Modifier.background(MaterialTheme.colorScheme.errorContainer).padding(8.dp))
            else if(m.reserved) Text("جلسه رزرو است؛ برای ثبت مصوبه ابتدا رزرو را بردارید.",color=ReservationColors.ink,modifier=Modifier.background(ReservationColors.background).padding(8.dp))
            if(!deputy && !m.reserved) Button(onClick=add,modifier=Modifier.fillMaxWidth()){Icon(Icons.Outlined.Add,null);Spacer(Modifier.width(6.dp));Text("ثبت مصوبه")}
            MoreDetails(more,{more=!more},"meeting_detail_more")
            if(more) {
                if(reminderChange!=null) MeetingAlertPicker(m.alertMinutes,reminderChange)
                if(m.location.isNotBlank()) Text("محل: ${m.location}")
                if(m.notes.isNotBlank()) Text(m.notes)
                if(m.repeat!="NONE") Text("تکرار: ${MeetingRecurrence.labels[m.repeat] ?: m.repeat}",style=MaterialTheme.typography.bodySmall)
                val audio=data.recordings.count{it.meetingId==id}
                if(audio>0) {CountLabel("یادداشت‌های صوتی",audio);Text("در فرم ثبت مصوبه در دسترس است",style=MaterialTheme.typography.bodySmall)}
            }
        }}
        item {CountLabel("مصوبات",tasks.size,style=MaterialTheme.typography.titleSmall.copy(fontWeight=FontWeight.Bold))}
        if(tasks.isEmpty()) item {Text("هنوز مصوبه‌ای ثبت نشده است.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
        items(tasks,key={it.id}){t->TaskCard(t,null,today,{edit(t)}){status(t.id,it)}}
    }
}
