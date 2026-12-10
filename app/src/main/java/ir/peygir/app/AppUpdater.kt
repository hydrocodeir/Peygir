package ir.peygir.app

import android.app.Activity
import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal data class AndroidUpdate(val code: Long,val version: String,val size: Long,val sha256: String,val minSdk: Int,val url: String,val notes: String) {
    companion object {
        const val MAX_APK=1024L*1024*1024
        fun source(value: String): URL {
            val u=URL(value)
            require(u.protocol=="https" && u.host.isNotBlank() && u.userInfo==null && u.ref==null && u.query==null && (u.port==-1 || u.port==443)) {"نشانی به‌روزرسانی باید HTTPS و بدون اطلاعات ورود باشد."}
            return u
        }
        fun parse(p: JSONObject,source: String): AndroidUpdate {
            fun number(key: String): Long {val n=p.get(key);require(n is Number && n.toDouble().isFinite() && n.toDouble()==n.toLong().toDouble());return n.toLong()}
            val base=AndroidUpdate.source(source)
            val code=number("versionCode");val size=number("size");val sdk=number("minSdk")
            val version=p.getString("versionName");val sha=p.getString("sha256")
            require(p.getString("packageName")==BuildConfig.APPLICATION_ID && code in 1..Int.MAX_VALUE && size in 1..MAX_APK && sdk in 26..100 && version.matches(Regex("[0-9]+\\.[0-9]+\\.[0-9]+")) && sha.matches(Regex("[a-f0-9]{64}"))) {"اطلاعات نسخهٔ جدید معتبر نیست."}
            val path=p.getString("apk")
            require(path=="/updates/android/peygir-$code.apk") {"مسیر فایل نصب معتبر نیست."}
            val target=source(URL(base,path).toString())
            require(target.host==base.host && target.port==base.port)
            val notes=p.optString("notes","");require(notes.length<=12000)
            return AndroidUpdate(code,version,size,sha,sdk.toInt(),target.toString(),notes)
        }
    }
}

internal data class AppUpdateState(val busy: Boolean=false,val downloading: Boolean=false,val info: AndroidUpdate?=null,val progress: Int=0,val ready: Boolean=false,val message: String="",val error: Boolean=false,val source: String="")

/** No session cookies/tokens are sent. Updates are public, HTTPS and verified before installation. */
internal object AppUpdater {
    val state=MutableStateFlow(AppUpdateState())
    private val worker=Executors.newSingleThreadExecutor()
    const val CHANNEL="app_updates"
    private const val NOTICE=7010
    internal const val CHECK_JOB=7011
    internal const val VERIFY_JOB=7012
    internal const val DOWNLOAD="ir.peygir.update.DOWNLOAD"
    private const val INTERVAL=6*60*60*1000L
    private fun prefs(c: Context)=Accounts.root(c).getSharedPreferences("app_updates",0)
    private fun file(c: Context)=File(Accounts.root(c).cacheDir,"updates/update.apk")
    fun source(c: Context)=prefs(c).getString("source",null) ?: ((SharedCredentials(c).read()?.endpoint ?: "https://peygir.hydrocode.ir").trimEnd('/')+"/updates/android/latest.json")
    @Synchronized fun saveSource(c: Context,value: String) {
        check(!state.value.busy)
        AndroidUpdate.source(value)
        prefs(c).edit().putString("source",value).remove("ready_manifest").remove("ready_source")
            .remove("manifest").remove("manifest_source").remove("last_check").remove("announced").apply()
        file(c).delete();state.value=AppUpdateState(source=value)
        c.getSystemService(NotificationManager::class.java).cancel(NOTICE)
    }
    private fun connection(url: String): HttpsURLConnection {
        val c=AndroidUpdate.source(url).openConnection() as HttpsURLConnection
        c.connectTimeout=15000;c.readTimeout=30000;c.instanceFollowRedirects=false
        c.setRequestProperty("Accept-Encoding","identity")
        c.setRequestProperty("User-Agent","Peygir/${BuildConfig.VERSION_NAME}")
        return c
    }
    fun onForeground(context: Context) {
        val app=context.applicationContext
        val jobs=app.getSystemService(JobScheduler::class.java)
        if(jobs.getPendingJob(CHECK_JOB)==null) jobs.schedule(
            JobInfo.Builder(CHECK_JOB,ComponentName(app,AppUpdateJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(INTERVAL).setPersisted(true).build()
        )
        val p=prefs(app)
        when {
            p.contains("download_id")->refreshDownload(app)
            System.currentTimeMillis()-p.getLong("last_check",0)>=INTERVAL->check(app,quiet=true)
            state.value.info==null->restore(app)
        }
    }

    @Synchronized fun check(c: Context,quiet: Boolean=false,finished: ()->Unit={}) {
        if(state.value.busy || prefs(c).contains("download_id")) {finished();return}
        val app=Accounts.root(c).applicationContext;val endpoint=source(c)
        val previous=state.value
        state.value=AppUpdateState(busy=true,source=endpoint)
        worker.execute {
            runCatching {
                val conn=connection(endpoint)
                val raw=try {
                    require(conn.responseCode==200) {if(conn.responseCode==404) "هنوز نسخه‌ای روی سرور به‌روزرسانی منتشر نشده است." else "سرور به‌روزرسانی در دسترس نیست؛ دوباره تلاش کنید."}
                    val bytes=conn.inputStream.use{input->val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(4096);while(out.size()<=65536){val n=input.read(buffer);if(n<0) break;out.write(buffer,0,n)};out.toByteArray()}
                    require(bytes.size<=65536) {"اطلاعات نسخه بیش از اندازه بزرگ است."}
                    bytes.toString(Charsets.UTF_8)
                } finally {conn.disconnect()}
                val info=AndroidUpdate.parse(JSONObject(raw),endpoint)
                require(info.minSdk<=Build.VERSION.SDK_INT) {"نسخهٔ جدید به اندروید جدیدتری نیاز دارد."}
                val newer=info.code>BuildConfig.VERSION_CODE
                val ready=newer && prefs(app).getString("ready_manifest",null)==raw && prefs(app).getString("ready_source",null)==endpoint && file(app).length()==info.size
                if(!ready) {file(app).delete();prefs(app).edit().remove("ready_manifest").remove("ready_source").apply()}
                prefs(app).edit().putString("manifest",raw).putString("manifest_source",endpoint)
                    .putLong("last_check",System.currentTimeMillis()).apply()
                state.value=AppUpdateState(info=info,ready=ready,source=endpoint,message=when {
                    ready->"فایل بررسی شد و آمادهٔ نصب است."
                    newer->"نسخهٔ ${info.version.fa()} آمادهٔ دریافت است."
                    else->"برنامه به‌روز است."
                })
                if(newer) announce(app,info,ready,endpoint)
                else app.getSystemService(NotificationManager::class.java).cancel(NOTICE)
            }.onFailure {
                prefs(app).edit().putLong("last_check",System.currentTimeMillis()).apply()
                state.value=if(quiet) previous else previous.copy(busy=false,error=true,message=readable(it))
            }
            finished()
        }
    }
    private fun manifest(c: Context): Pair<String,AndroidUpdate>? {
        val p=prefs(c)
        val source=p.getString("manifest_source",null) ?: return null
        val raw=p.getString("manifest",null) ?: return null
        return runCatching {source to AndroidUpdate.parse(JSONObject(raw),source)}
            .getOrNull()?.takeIf{it.second.code>BuildConfig.VERSION_CODE && it.second.minSdk<=Build.VERSION.SDK_INT}
    }
    @Synchronized private fun restore(c: Context) {
        if(state.value.busy) return
        val (endpoint,info)=manifest(c) ?: run {
            c.getSystemService(NotificationManager::class.java).cancel(NOTICE)
            return
        }
        val p=prefs(c)
        val ready=p.getString("ready_manifest",null)==p.getString("manifest",null) &&
            p.getString("ready_source",null)==endpoint && file(c).length()==info.size
        state.value=AppUpdateState(info=info,source=endpoint,ready=ready,progress=if(ready) 100 else 0,
            message=if(ready) "فایل بررسی شد و آمادهٔ نصب است." else "نسخهٔ ${info.version.fa()} آمادهٔ دریافت است.")
        announce(c,info,ready,endpoint)
    }

    fun cancel(c: Context) {worker.execute{cancelDownload(c.applicationContext)}}
    @Synchronized private fun cancelDownload(c: Context) {
        val p=prefs(c)
        val id=p.getLong("download_id",-1)
        if(id<0) return
        c.getSystemService(DownloadManager::class.java).remove(id)
        p.edit().remove("download_id").remove("announced").apply()
        state.value=state.value.copy(busy=false,downloading=false,progress=0,message="دریافت لغو شد.")
    }

    @Synchronized fun download(c: Context, expectedCode: Long?=null) {
        val app=Accounts.root(c).applicationContext
        val p=prefs(app)
        if(state.value.busy || state.value.ready || p.contains("download_id")) return
        val (endpoint,info)=manifest(app) ?: return
        if(expectedCode!=null && expectedCode!=info.code) return
        runCatching {
            val name="peygir-update-${info.code}.apk"
            val destination=File(requireNotNull(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)),name)
            if(destination.exists()) check(destination.delete())
            val request=DownloadManager.Request(Uri.parse(info.url))
                .setTitle("پیگیر ${info.version.fa()}")
                .setDescription("دریافت به‌روزرسانی در پس‌زمینه")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(app,Environment.DIRECTORY_DOWNLOADS,name)
            val manager=app.getSystemService(DownloadManager::class.java)
            val id=manager.enqueue(request)
            check(id>=0) {"شروع دریافت نسخهٔ جدید ناموفق بود."}
            if(!p.edit().putLong("download_id",id).commit()) {
                manager.remove(id)
                error("ذخیرهٔ وضعیت دریافت ناموفق بود.")
            }
            state.value=AppUpdateState(info=info,source=endpoint,busy=true,downloading=true,message="در حال دریافت در پس‌زمینه…")
            app.getSystemService(NotificationManager::class.java).cancel(NOTICE)
        }.onFailure {state.value=AppUpdateState(info=info,source=endpoint,error=true,message=readable(it))}
    }

    fun completed(c: Context,id: Long) {
        val app=c.applicationContext
        if(id<0 || prefs(app).getLong("download_id",-1)!=id) return
        app.getSystemService(JobScheduler::class.java).schedule(
            JobInfo.Builder(VERIFY_JOB,ComponentName(app,AppUpdateJob::class.java)).setMinimumLatency(0).build()
        )
    }

    fun refreshDownload(c: Context,finished: ()->Unit={}) {
        val app=c.applicationContext
        worker.execute {
            try {reconcileDownload(app)} finally {finished()}
        }
    }

    @Synchronized private fun reconcileDownload(app: Context) {
        val p=prefs(app)
        val id=p.getLong("download_id",-1)
        if(id<0) {restore(app);return}
        val manager=app.getSystemService(DownloadManager::class.java)
        val (endpoint,info)=manifest(app) ?: run {
            manager.remove(id)
            p.edit().remove("download_id").apply()
            return
        }
        val target=file(app)
        val part=File(target.parentFile,"update.part")
        val result=runCatching {
            val (status,bytes)=manager.query(DownloadManager.Query().setFilterById(id)).use {cursor->
                check(cursor.moveToFirst()) {"دریافت پیدا نشد؛ دوباره تلاش کنید."}
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) to
                    cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            }
            check(bytes<=info.size) {"حجم فایل نصب معتبر نیست."}
            if(status in setOf(DownloadManager.STATUS_PENDING,DownloadManager.STATUS_PAUSED,DownloadManager.STATUS_RUNNING)) {
                state.value=AppUpdateState(info=info,source=endpoint,busy=true,downloading=true,
                    progress=(bytes.coerceIn(0,info.size)*100/info.size).toInt(),
                    message=if(status==DownloadManager.STATUS_PAUSED) "دریافت موقتاً متوقف است؛ خودکار ادامه پیدا می‌کند." else "در حال دریافت در پس‌زمینه…")
                return
            }
            check(status==DownloadManager.STATUS_SUCCESSFUL && bytes==info.size) {"دریافت فایل کامل نشد؛ دوباره تلاش کنید."}
            target.parentFile!!.mkdirs()
            android.os.ParcelFileDescriptor.AutoCloseInputStream(manager.openDownloadedFile(id)).use {input->
                part.outputStream().use {out -> input.copyTo(out) }
            }
            verify(app,part,info)
            target.delete()
            check(part.renameTo(target)) {"ذخیرهٔ فایل نصب ناموفق بود."}
            check(p.edit().remove("download_id").putString("ready_manifest",p.getString("manifest",null))
                .putString("ready_source",endpoint).commit())
            state.value=AppUpdateState(info=info,source=endpoint,progress=100,ready=true,message="فایل بررسی شد و آمادهٔ نصب است.")
            announce(app,info,true,endpoint)
        }
        manager.remove(id)
        result.onFailure {
            part.delete();target.delete()
            p.edit().remove("download_id").remove("ready_manifest").remove("ready_source").remove("announced").apply()
            state.value=AppUpdateState(info=info,source=endpoint,error=true,message=readable(it))
        }
    }

    private fun announce(c: Context,info: AndroidUpdate,ready: Boolean,source: String) {
        val manager=c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"به‌روزرسانی پیگیر",NotificationManager.IMPORTANCE_DEFAULT))
        val key="$source|${info.code}|${info.sha256}|$ready"
        val prefs=prefs(c)
        if(prefs.getString("announced",null)==key || !Reminders.allowed(c,CHANNEL)) return
        val action=if(ready) PendingIntent.getActivity(c,NOTICE,Intent(c,InstallUpdateActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        else PendingIntent.getBroadcast(c,NOTICE,Intent(c,UpdateDownloadReceiver::class.java).setAction(DOWNLOAD)
            .setData(Uri.parse("peygir://update/download/${info.code}")).putExtra("version_code",info.code),
            PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(c,NOTICE+1,Intent(c,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
        runCatching {manager.notify(NOTICE,NotificationCompat.Builder(c,CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if(ready) "به‌روزرسانی پیگیر آمادهٔ نصب است" else "نسخهٔ جدید پیگیر در دسترس است")
            .setContentText("نسخهٔ ${info.version.fa()} • ${(info.size/1024/1024).fa()} مگابایت")
            .setContentIntent(open).setOnlyAlertOnce(false).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(0,if(ready) "نصب نسخهٔ جدید" else "دانلود در پس‌زمینه",action).build())}
            .onSuccess {prefs.edit().putString("announced",key).apply()}
    }
    @Suppress("DEPRECATION") private fun signers(p: PackageInfo): Set<String> {
        val signatures=if(Build.VERSION.SDK_INT>=28) p.signingInfo?.apkContentsSigners else p.signatures
        return signatures.orEmpty().map{digest(it.toByteArray())}.toSet()
    }
    private fun digest(bytes: ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    @Suppress("DEPRECATION") fun verify(c: Context,apk: File,info: AndroidUpdate) {
        require(apk.isFile && apk.length()==info.size) {"فایل نصب کامل نیست."}
        val hash=MessageDigest.getInstance("SHA-256")
        apk.inputStream().use{input->val buf=ByteArray(65536);while(true){val n=input.read(buf);if(n<0) break;hash.update(buf,0,n)}}
        val actual=hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        require(actual==info.sha256) {"صحت فایل نصب تأیید نشد؛ دوباره دریافت کنید."}
        val pm=c.packageManager
        val flags=if(Build.VERSION.SDK_INT>=28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive=pm.getPackageArchiveInfo(apk.absolutePath,flags) ?: error("فایل نصب معتبر نیست.")
        val installed=pm.getPackageInfo(c.packageName,flags)
        require(archive.packageName==c.packageName && PackageInfoCompat.getLongVersionCode(archive)==info.code && info.code>PackageInfoCompat.getLongVersionCode(installed)) {"فایل نصب با این برنامه یا نسخه سازگار نیست."}
        require(signers(installed).isNotEmpty() && signers(archive)==signers(installed)) {"امضای فایل نصب با نسخهٔ نصب‌شده یکسان نیست."}
    }
    fun install(c: Context) {
        restore(c)
        val current=state.value;val info=current.info ?: return
        require(current.ready && !current.busy && file(c).isFile && file(c).length()==info.size) {"ابتدا فایل نصب را دریافت کنید."}
        if(!c.packageManager.canRequestPackageInstalls()) {
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:${c.packageName}")))
            state.value=current.copy(message="اجازهٔ نصب را فعال کنید، به پیگیر برگردید و «نصب نسخهٔ جدید» را بزنید.")
            return
        }
        val uri=FileProvider.getUriForFile(c,"${c.packageName}.updates",file(c))
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        c.getSystemService(NotificationManager::class.java).cancel(NOTICE)
    }
    fun downloadActive(c: Context)=prefs(c).contains("download_id")
    private fun readable(t: Throwable)=if(t is IllegalArgumentException || t is IllegalStateException) t.message ?: "عملیات ناموفق بود." else "ارتباط یا ذخیرهٔ فایل ناموفق بود؛ اینترنت و فضای خالی گوشی را بررسی و دوباره تلاش کنید."
}

class UpdateDownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        if(intent.action==AppUpdater.DOWNLOAD) AppUpdater.download(context,intent.getLongExtra("version_code",0))
    }
}

class UpdateDownloadCompleteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        if(intent.action==DownloadManager.ACTION_DOWNLOAD_COMPLETE)
            AppUpdater.completed(context,intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID,-1))
    }
}

class InstallUpdateActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {AppUpdater.install(this)}.onFailure {
            android.widget.Toast.makeText(this,it.message ?: "نصب نسخه باز نشد.",android.widget.Toast.LENGTH_LONG).show()
        }
        finish()
    }
}

class AppUpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val done={android.os.Handler(mainLooper).post{jobFinished(params,false)};Unit}
        if(params.jobId==AppUpdater.VERIFY_JOB || AppUpdater.downloadActive(applicationContext))
            AppUpdater.refreshDownload(applicationContext,done)
        else AppUpdater.check(applicationContext,quiet=true,finished=done)
        return true
    }
    override fun onStopJob(params: JobParameters)=true
}
