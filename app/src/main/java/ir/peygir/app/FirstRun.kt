package ir.peygir.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object FirstRun {
    private fun prefs(c: Context)=c.getSharedPreferences("first_run",0)
    fun complete(c: Context)=prefs(c).edit().putBoolean("complete",true).commit()
    fun needsSetup(c: Context): Boolean {
        if(prefs(c).getBoolean("complete",false)) return false
        val store=Store.get(c)
        val legacy=SharedCredentials(c).connected() || SharedStore(store).binding().isNotBlank() || store.snapshot().let{it.tasks.isNotEmpty() || it.meetings.isNotEmpty() || it.recordings.isNotEmpty() || it.backlog.isNotEmpty()}
        if(legacy) {complete(c);return false}
        return true
    }
}

@Composable internal fun PeygirEntry(content: @Composable ()->Unit) {
    val c=LocalContext.current
    var setup by remember {mutableStateOf<Boolean?>(null)}
    LaunchedEffect(Unit) {setup=withContext(Dispatchers.IO){runCatching{FirstRun.needsSetup(c)}.getOrDefault(false)}}
    when(setup) {
        null->PeygirTheme("system"){Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){CircularProgressIndicator()}}
        false->content()
        true->PeygirTheme("system") {FirstRunScreen {FirstRun.complete(c);setup=false}}
    }
}

@Composable internal fun FirstRunScreen(finished: ()->Unit) {
    val context=LocalContext.current
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){Text("پیگیر")}
        SharedLoginDialog({}, {SharedSync.request(context);finished()},onboarding=true)
    }
}

@Composable internal fun ReminderAccessActions(channel: String? = null,exactAction: Boolean=true,notificationLabel: String="فعال‌سازی اعلان یادآوری") {
    val c=LocalContext.current
    fun notificationAllowed()=channel?.let{Reminders.allowed(c,it)} ?: Reminders.allowed(c)
    var allowed by remember {mutableStateOf(notificationAllowed())}
    var exact by remember {mutableStateOf(Reminders.exact(c))}
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val notification=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed=notificationAllowed()
        Reminders.background {Reminders.process(c)}
    }
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver {_,e->if(e==Lifecycle.Event.ON_RESUME) {allowed=notificationAllowed();exact=Reminders.exact(c)}}
        lifecycle.addObserver(observer);onDispose{lifecycle.removeObserver(observer)}
    }
    if(!allowed) TextButton(onClick={
        if(Build.VERSION.SDK_INT>=33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(c,Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notification.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else openReminderSettings(c,Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))
    }) {Text(notificationLabel)}
    if(exactAction && !exact && Build.VERSION.SDK_INT>=31) TextButton(onClick={
        openReminderSettings(c,Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:${c.packageName}")))
    }) {Text("فعال‌سازی یادآوری در ساعت دقیق")}
}

private fun openReminderSettings(context: Context, intent: Intent) {
    try {context.startActivity(intent)}
    catch(_:android.content.ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${context.packageName}")))
    }
}
