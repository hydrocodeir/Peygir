package ir.peygir.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable internal fun AppUpdatePanel() {
    val context=LocalContext.current
    val state by AppUpdater.state.collectAsState()
    var source by rememberSaveable{mutableStateOf(AppUpdater.source(context))}
    var advanced by rememberSaveable{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    LaunchedEffect(state.downloading) {
        while(state.downloading) {AppUpdater.refreshDownload(context);delay(1500)}
    }
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("نسخهٔ نصب‌شده: ${BuildConfig.VERSION_NAME.fa()}",style=MaterialTheme.typography.titleSmall)
        Text("نسخهٔ جدید را مستقیم از سرور پیگیر دریافت کنید. اطلاعات و حساب‌ها با نصب به‌روزرسانی حفظ می‌شوند.",style=MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick={AppUpdater.check(context)},enabled=!state.busy,modifier=Modifier.fillMaxWidth().testTag("check_app_update")){Text(if(state.busy && !state.downloading) "در حال بررسی نسخه…" else "بررسی نسخهٔ جدید")}
        if(state.message.isNotBlank()) Text(state.message,color=if(state.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,modifier=Modifier.testTag("app_update_status"))
        state.info?.takeIf{it.code>BuildConfig.VERSION_CODE}?.let {info->
            Text("نسخهٔ ${info.version.fa()} • ${(info.size/1024/1024).fa()} مگابایت",style=MaterialTheme.typography.titleSmall)
            if(info.notes.isNotBlank()) Text(info.notes,style=MaterialTheme.typography.bodySmall)
            if(state.downloading) {
                LinearProgressIndicator(progress={state.progress/100f},modifier=Modifier.fillMaxWidth())
                Text("${state.progress.fa()}٪ دریافت شده؛ می‌توانید از برنامه خارج شوید.")
                TextButton(onClick={AppUpdater.cancel(context)}){Text("لغو دریافت")}
            } else if(state.ready) {
                Button(onClick={runCatching{AppUpdater.install(context)}.onFailure{error=it.message.orEmpty()}},enabled=!state.busy,modifier=Modifier.fillMaxWidth().testTag("install_app_update")){Text("نصب نسخهٔ جدید")}
            } else Button(onClick={AppUpdater.download(context)},enabled=!state.busy,modifier=Modifier.fillMaxWidth()){Text("دانلود در پس‌زمینه")}
        }
        ReminderAccessActions(AppUpdater.CHANNEL,exactAction=false,notificationLabel="فعال‌سازی اعلان به‌روزرسانی")
        TextButton(onClick={advanced=!advanced}){Text("نشانی سرور به‌روزرسانی")}
        if(advanced) {
            OutlinedTextField(source,{source=it;error=""},label={Text("نشانی اطلاعات نسخه (HTTPS)")},enabled=!state.busy,modifier=Modifier.fillMaxWidth(),singleLine=false)
            OutlinedButton(onClick={runCatching{AppUpdater.saveSource(context,source.trim());error=""}.onFailure{error=it.message ?: "نشانی معتبر نیست."}},enabled=!state.busy){Text("ذخیرهٔ نشانی")}
            Text("این نشانی برای همهٔ حساب‌های همین گوشی استفاده می‌شود.",style=MaterialTheme.typography.bodySmall)
        }
        if(error.isNotBlank()) Text(error,color=MaterialTheme.colorScheme.error)
    }
}

@Composable internal fun AppUpdateNotice(message: (String)->Unit) {
    val context=LocalContext.current
    val state by AppUpdater.state.collectAsState()
    val update=state.info?.takeIf{it.code>BuildConfig.VERSION_CODE} ?: return
    var dismissed by rememberSaveable(update.code,state.ready){mutableStateOf(false)}
    if(dismissed || state.busy || state.error) return
    OutlinedCard(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=4.dp)) {
        Column(Modifier.padding(horizontal=12.dp,vertical=4.dp)) {
            Text(if(state.ready) "نسخهٔ ${update.version.fa()} آمادهٔ نصب است" else "نسخهٔ ${update.version.fa()} منتشر شد",
                style=MaterialTheme.typography.titleSmall)
            Row {
                TextButton(onClick={
                    if(state.ready) runCatching {AppUpdater.install(context)}.onFailure{message(it.message ?: "نصب باز نشد.")}
                    else AppUpdater.download(context)
                }) {Text(if(state.ready) "نصب نسخهٔ جدید" else "دانلود در پس‌زمینه")}
                TextButton(onClick={dismissed=true}) {Text("بعداً")}
            }
        }
    }
}
