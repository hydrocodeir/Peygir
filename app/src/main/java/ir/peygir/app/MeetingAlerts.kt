package ir.peygir.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.core.app.NotificationCompat
import java.time.LocalDate
import java.time.ZoneId

internal data class MeetingAlertPlan(val meeting: Meeting,val at: Long,val end: Long,val key: String)

/** Local scheduling only: neither per-meeting overrides nor delivery markers are synchronized. */
internal object MeetingAlerts {
    const val CHANNEL="meeting_reminders"
    const val SNOOZE="ir.peygir.app.notification.MEETING_SNOOZE"
    private const val SNOOZE_DELAY=10*60_000L
    fun create(db: SQLiteDatabase) {db.execSQL("CREATE TABLE IF NOT EXISTS meeting_alerts(meeting_id INTEGER PRIMARY KEY REFERENCES meetings(id) ON DELETE CASCADE,lead INTEGER,delivered_key TEXT NOT NULL DEFAULT '')")}
    fun createSnoozes(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS meeting_alert_snoozes(meeting_id INTEGER PRIMARY KEY REFERENCES meetings(id) ON DELETE CASCADE,original_key TEXT NOT NULL,at INTEGER NOT NULL)")
    }
    fun overrides(db: SQLiteDatabase)=db.rawQuery("SELECT meeting_id,lead FROM meeting_alerts",null).use{c->buildMap<Long,Int?>{while(c.moveToNext()) put(c.getLong(0),if(c.isNull(1)) null else c.getInt(1))}}
    fun save(db: SQLiteDatabase,id: Long,lead: Int?) {
        require(lead==null || lead in UserOptions.leads)
        val previous=db.rawQuery("SELECT lead FROM meeting_alerts WHERE meeting_id=?",arrayOf(id.toString())).use{c->if(!c.moveToFirst()) false to null else true to if(c.isNull(0)) null else c.getInt(0)}
        if(previous.second==lead && (previous.first || lead==null)) return
        if(!previous.first) db.insertOrThrow("meeting_alerts",null,ContentValues().apply{put("meeting_id",id);put("lead",lead)})
        else db.update("meeting_alerts",ContentValues().apply{put("lead",lead);put("delivered_key","")},"meeting_id=?",arrayOf(id.toString()))
    }
    fun plans(data: Snapshot,defaultLead: Int,zone: ZoneId=ZoneId.systemDefault()): List<MeetingAlertPlan> = data.meetings.mapNotNull{m->
        val lead=m.alertMinutes ?: defaultLead
        if(m.cancelled || lead<0 || m.start==null || m.end==null || m.end<=m.start) null else {
            val day=LocalDate.ofEpochDay(m.date)
            val start=day.atStartOfDay().plusMinutes(m.start.toLong()).atZone(zone).toInstant().toEpochMilli()
            val end=day.atStartOfDay().plusMinutes(m.end.toLong()).atZone(zone).toInstant().toEpochMilli()
            MeetingAlertPlan(m,start-lead*60_000L,end,"${m.date}|${m.start}|$lead")
        }
    }
    fun next(context: Context,store: Store,data: Snapshot,now: Long): Long? {
        val delivered=delivered(store)
        return scheduled(context,store,data).filter{it.at>now && delivered[it.meeting.id]!=it.key}.minOfOrNull{it.at}
    }
    private fun scheduled(context: Context,store: Store,data: Snapshot): List<MeetingAlertPlan> {
        val snoozes=store.syncDb{db->db.rawQuery("SELECT meeting_id,original_key,at FROM meeting_alert_snoozes",null).use{rows->
            buildMap{while(rows.moveToNext()) put(rows.getLong(0),rows.getString(1) to rows.getLong(2))}
        }}
        return plans(data,UserOptions.read(context).meetingLead).map {plan->
            val snooze=snoozes[plan.meeting.id]
            if(snooze?.first==plan.key && snooze.second<plan.end)
                plan.copy(at=snooze.second,key="${plan.key}|${snooze.second}")
            else plan
        }
    }
    internal fun joinUri(location: String): Uri? {
        val value=Uri.parse(location.trim())
        return value.takeIf{it.scheme=="https" && !it.host.isNullOrBlank() && it.userInfo==null}
    }
    fun snooze(context: Context,intent: Intent, now: Long=System.currentTimeMillis()): Boolean {
        val id=intent.getLongExtra("meeting_id",0)
        val key=intent.getStringExtra("meeting_alarm_key") ?: return false
        if(!SharedCredentials(context).alerts() || context.getSharedPreferences("shared_status",0).getBoolean("auth_expired",false)) return false
        val store=Store.get(context)
        val data=store.snapshot()
        val plan=scheduled(context,store,data).firstOrNull{it.meeting.id==id && it.key==key} ?: return false
        val at=now+SNOOZE_DELAY
        if(at>=plan.end || delivered(store)[id]!=key) return false
        val original=plans(data,UserOptions.read(context).meetingLead).first{it.meeting.id==id}
        store.syncDb{db->db.insertWithOnConflict("meeting_alert_snoozes",null,ContentValues().apply{
            put("meeting_id",id);put("original_key",original.key);put("at",at)
        },SQLiteDatabase.CONFLICT_REPLACE)}
        context.getSystemService(NotificationManager::class.java).cancel(tag(context,id),0)
        Reminders.schedule(context)
        return true
    }
    private fun delivered(store: Store)=store.syncDb{db->db.rawQuery("SELECT meeting_id,delivered_key FROM meeting_alerts",null).use{c->buildMap<Long,String>{while(c.moveToNext()) put(c.getLong(0),c.getString(1))}}}
    private fun tag(c: Context,id: Long)="meeting:${Accounts.id(c).takeIf{Accounts.notificationTag(c)!=null}?.let{it+":"}.orEmpty()}$id"
    fun process(context: Context,store: Store,data: Snapshot,now: Long) {
        val manager=context.getSystemService(NotificationManager::class.java)
        val plans=scheduled(context,store,data)
        val byId=plans.associateBy{it.meeting.id}
        manager.activeNotifications.filter{it.tag?.startsWith("meeting:")==true && (it.notification.extras.getString(Accounts.EXTRA).orEmpty()==Accounts.id(context) || Accounts.notificationTag(context)==null && !it.notification.extras.containsKey(Accounts.EXTRA))}.forEach{n->
            val id=n.tag.substringAfterLast(':').toLongOrNull();val current=byId[id]
            if(current==null || current.end<=now || n.notification.extras.getString("peygir_meeting_key")!=current.key) manager.cancel(n.tag,n.id)
        }
        val sent=delivered(store)
        plans.filter{it.at<=now && now-it.at<=15*60_000 && it.end>now && sent[it.meeting.id]!=it.key}.forEach{p->
            if(!Reminders.allowed(context,CHANNEL)) return@forEach
            val m=p.meeting
            val intent=Accounts.intent(context,Intent(context,MainActivity::class.java)).putExtra("meeting_id",m.id).setData(Uri.parse("peygir://meeting-reminder/${Accounts.id(context)}/${m.id}"))
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val open=PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val body="${Solar.label(LocalDate.ofEpochDay(m.date))} - ${m.clockLabel()}"+
                m.location.takeIf{it.isNotBlank()}?.let{"\n"+if(joinUri(it)!=null) "جلسهٔ آنلاین" else it}.orEmpty()
            val builder=NotificationCompat.Builder(context,CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle((Accounts.profile(context)?.label?.let{it+" - "} ?: "")+if(m.reserved) "رزرو جلسه - ${m.title}" else "یادآوری جلسه - ${m.title}")
                .setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body)).setContentIntent(open).setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_REMINDER).setPriority(NotificationCompat.PRIORITY_HIGH).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .addExtras(android.os.Bundle().apply{putString("peygir_meeting_key",p.key);putString(Accounts.EXTRA,Accounts.id(context))})
                .addAction(0,"جزئیات جلسه",open)
            joinUri(m.location)?.takeUnless{m.reserved}?.let {uri->
                val join=PendingIntent.getActivity(context,m.id.toInt(),Intent(Intent.ACTION_VIEW,uri),PendingIntent.FLAG_IMMUTABLE)
                builder.addAction(NotificationCompat.Action.Builder(0,"ورود به جلسه",join).setAuthenticationRequired(true).build())
            }
            if(now+SNOOZE_DELAY<p.end) {
                val later=Accounts.intent(context,Intent(context,ReminderActionReceiver::class.java)).setAction(SNOOZE)
                    .setData(Uri.Builder().scheme("peygir").authority("meeting-alarm").appendPath(Accounts.id(context)).appendPath(m.id.toString()).appendPath(p.key).build())
                    .putExtra("meeting_id",m.id).putExtra("meeting_alarm_key",p.key)
                val action=PendingIntent.getBroadcast(context,0,later,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                builder.addAction(NotificationCompat.Action.Builder(0,"۱۰ دقیقه دیگر",action).setAuthenticationRequired(true).build())
            }
            val n=builder.build()
            runCatching {
                manager.notify(tag(context,m.id),0,n)
                val valid=store.syncDb{db->
                    val exists=db.rawQuery("SELECT 1 FROM meetings WHERE id=? AND date=? AND start=?",arrayOf(m.id.toString(),m.date.toString(),m.start.toString())).use{it.moveToFirst()}
                    if(exists) {
                        db.insertWithOnConflict("meeting_alerts",null,ContentValues().apply{put("meeting_id",m.id);put("lead",m.alertMinutes)},SQLiteDatabase.CONFLICT_IGNORE)
                        db.update("meeting_alerts",ContentValues().apply{put("delivered_key",p.key)},"meeting_id=?",arrayOf(m.id.toString()))
                    };exists
                }
                if(!valid) manager.cancel(tag(context,m.id),0)
            }
        }
    }
    fun channel(manager: NotificationManager) {manager.createNotificationChannel(NotificationChannel(CHANNEL,"یادآوری جلسات",NotificationManager.IMPORTANCE_HIGH))}
}
