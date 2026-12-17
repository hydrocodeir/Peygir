import { officeDay, officeTime } from './office-time.mjs';

const DAY = 86400000;
const MAX_MESSAGE = 3900;
const MAX_ATTEMPTS = 9;
const dateLabel = new Intl.DateTimeFormat('fa-IR', { timeZone: 'UTC', dateStyle: 'medium' });
const digits = new Intl.NumberFormat('fa-IR', { useGrouping: false, minimumIntegerDigits: 2 });
const statusNames = { WAITING: 'در انتظار', ACTIVE: 'در حال انجام', REVIEW: 'در انتظار بررسی', DONE: 'انجام‌شده' };
const priorityNames = { LOW: 'کم', NORMAL: 'عادی', HIGH: 'زیاد', URGENT: 'فوری' };
const activeSettings = "enabled=1 AND token<>''";

const date = (day) => Number.isInteger(day) ? dateLabel.format(day * DAY) : 'تعیین نشده';
const clock = (minute) => digits.format(Math.floor(minute / 60)) + ':' + digits.format(minute % 60);
const time = (meeting) => Number.isInteger(meeting.start)
  ? clock(meeting.start) + (Number.isInteger(meeting.end) ? ' تا ' + clock(meeting.end) : '')
  : 'بدون ساعت';
const plain = (value, limit = 260) => {
  const text = String(value ?? '').replace(/\s+/gu, ' ').trim();
  return text.length > limit ? text.slice(0, limit).replace(/[\uD800-\uDBFF]$/u, '') + '…' : text;
};
const same = (left, right) => JSON.stringify(left) === JSON.stringify(right);

function templateText(template, fields) {
  return template.replaceAll('\\n', '\n').replace(/\{(title|date|time|location|owner|due)\}/g,
    (_, key) => fields[key] || 'تعیین نشده');
}

function meetingText(event, p, previous = null) {
  const lines = [
    '📅 ' + event,
    plain(p.title),
    `تاریخ و ساعت: ${date(p.date)}، ${time(p)}`,
  ];
  if (previous && ['date', 'start', 'end'].some((key) => previous[key] !== p[key]))
    lines.push(`زمان قبلی: ${date(previous.date)}، ${time(previous)}`);
  if (p.location) lines.push('مکان: ' + plain(p.location));
  if (p.reserved && !p.cancelled && !event.includes('حذف')) lines.push('وضعیت: رزرو');
  return lines.join('\n');
}

function taskText(event, p, details = []) {
  return [
    '📝 ' + event,
    plain(p.title),
    'مهلت: ' + date(p.due),
    'وضعیت: ' + (statusNames[p.status] ?? 'تعیین نشده'),
    p.priority && 'اولویت: ' + (priorityNames[p.priority] ?? p.priority),
    ...details,
  ].filter(Boolean).join('\n');
}

function meetingNotifications(settings, previous, current) {
  const p = current.payload, old = previous?.payload;
  const oldIds = new Set(previous && !previous.deleted ? old.attendees ?? [] : []);
  const ids = new Set(current.deleted ? [] : p.attendees ?? []);
  if (previous?.deleted && current.deleted) return [];
  const isNew = !previous;
  const event = current.deleted ? 'جلسه حذف شد'
    : p.cancelled && (isNew || !old.cancelled || previous.deleted) ? 'جلسه لغو شد'
    : previous?.deleted ? 'جلسه دوباره فعال شد'
    : old?.cancelled && !p.cancelled ? 'جلسه دوباره فعال شد'
    : isNew ? (p.reserved ? 'جلسه رزرو شد' : 'جلسه ثبت شد')
    : 'اطلاعات جلسه تغییر کرد';
  const changed = isNew || current.deleted || previous.deleted ||
    ['title', 'date', 'start', 'end', 'location', 'notes'].some((key) => (old[key] ?? '') !== (p[key] ?? '')) ||
    ['reserved', 'cancelled'].some((key) => Boolean(old[key]) !== Boolean(p[key])) ||
    !same([...oldIds].sort(), [...ids].sort()) || !same([...(old.guests ?? [])].sort(), [...(p.guests ?? [])].sort());
  if (!changed) return [];
  const notices = [];
  if (settings.dm_attendees) {
    if (current.deleted) {
      if (old) notices.push({ ids: [...oldIds], route: 'meetingDirect', message: meetingText(event, old) });
    } else {
      const added = [...ids].filter((id) => !oldIds.has(id));
      const retained = [...ids].filter((id) => oldIds.has(id));
      const removed = [...oldIds].filter((id) => !ids.has(id));
      const invitation = isNew || p.cancelled || previous?.deleted ? event : 'به جلسه دعوت شدید';
      notices.push({ ids: added, route: 'meetingDirect', message: meetingText(invitation, p) });
      notices.push({ ids: retained, route: 'meetingDirect', message: meetingText(event, p, old) });
      if (removed.length)
        notices.push({ ids: removed, route: 'meetingDirect', message: meetingText('دعوت شما به جلسه لغو شد', old) });
    }
  }
  if (isNew && !current.deleted && !p.cancelled && !p.reserved && settings.announce_meetings && settings.group_chat_id) {
    notices.push({ group: settings.group_chat_id, route: 'meetingGroup', message: templateText(settings.meeting_template, {
      title: plain(p.title), date: date(p.date), time: time(p), location: plain(p.location),
    }) });
  }
  return notices;
}

function taskNotifications(settings, previous, current) {
  const p = current.payload, old = previous?.payload;
  if (previous?.deleted && current.deleted) return [];
  const isNew = !previous;
  const oldOwner = previous && !previous.deleted ? old.assignee : null;
  const owner = current.deleted ? null : p.assignee;
  const notifiedFields = ['title', 'description', 'owner', 'due', 'priority', 'status', 'meeting', 'assignee', 'extension', 'reviewNote'];
  const changed = isNew || current.deleted || previous.deleted ||
    notifiedFields.some((key) => !same(old[key] ?? null, p[key] ?? null));
  if (!changed) return [];
  const notices = [];
  if (settings.dm_assignees) {
    if (oldOwner && oldOwner !== owner) {
      const event = current.deleted ? 'مصوبه حذف شد' : 'مصوبه از مسئولیت شما برداشته شد';
      notices.push({ ids: [oldOwner], route: 'taskDirect', message: taskText(event, old) });
    }
    if (owner) {
      let event = isNew ? 'مصوبه ثبت شد' : 'مصوبه تغییر کرد';
      if (previous?.deleted) event = 'مصوبه دوباره فعال شد';
      else if (!isNew && owner !== oldOwner) event = 'مصوبه به شما واگذار شد';
      else if (!isNew && p.status !== old.status) event = 'وضعیت مصوبه تغییر کرد';
      else if (!isNew && !same(p.extension ?? null, old.extension ?? null)) {
        event = ({ PENDING: 'درخواست تمدید مصوبه ثبت شد', APPROVED: 'تمدید مصوبه تأیید شد',
          REJECTED: 'تمدید مصوبه رد شد' })[p.extension?.status] ?? event;
      }
      const details = [];
      if (old && owner === oldOwner && p.due !== old.due) details.push('مهلت قبلی: ' + date(old.due));
      if (p.description && (owner !== oldOwner || p.description !== old?.description))
        details.push('شرح: ' + plain(p.description, 550));
      if (p.reviewNote && owner === oldOwner && p.reviewNote !== old.reviewNote)
        details.push('یادداشت بررسی: ' + plain(p.reviewNote, 550));
      notices.push({ ids: [owner], route: 'taskDirect', message: taskText(event, p, details) });
    }
  }
  if (isNew && !current.deleted && settings.announce_resolutions && settings.group_chat_id) {
    notices.push({ group: settings.group_chat_id, route: 'taskGroup', message: templateText(settings.resolution_template, {
      title: plain(p.title), owner: plain(p.owner), due: date(p.due),
    }) });
  }
  return notices;
}

function followupNotifications(settings, previous, current, task) {
  if (!settings.dm_assignees || !task || task.deleted || !task.payload.assignee) return [];
  if (current.deleted && (!previous || previous.deleted)) return [];
  const note = (current.deleted ? previous.payload : current.payload).text.trim();
  if (!current.deleted && previous && !previous.deleted && previous.payload.text.trim() === note) return [];
  // The client may send an audit note for a status transition that already has an alert.
  if (task.payload.reviewNote && ['گزارش انجام: ', 'دلیل بازگشت: '].some((prefix) => note === prefix + task.payload.reviewNote))
    return [];
  const event = current.deleted ? 'نتیجهٔ پیگیری مصوبه حذف شد'
    : previous && !previous.deleted ? 'نتیجهٔ پیگیری مصوبه تغییر کرد'
    : 'نتیجهٔ پیگیری مصوبه ثبت شد';
  return [{ ids: [task.payload.assignee], route: 'taskDirect', message: taskText(event, task.payload, [plain(note, 550)]) }];
}

export async function baleMutationStatement(env, workspace, operationId, previous, current, task) {
  if (!['meeting', 'task', 'followup'].includes(current.kind)) return null;
  const settings = await env.DB.prepare(`SELECT * FROM bale_settings WHERE workspace=? AND ${activeSettings}`)
    .bind(workspace).first();
  if (!settings) return null;
  const notices = current.kind === 'meeting' ? meetingNotifications(settings, previous, current)
    : current.kind === 'task' ? taskNotifications(settings, previous, current)
    : followupNotifications(settings, previous, current, task);
  const ids = [...new Set(notices.flatMap(({ ids }) => ids ?? []))];
  const users = ids.length ? (await env.DB.prepare(`SELECT id,bale_chat_id FROM users
    WHERE workspace=? AND active=1 AND bale_chat_id<>'' AND id IN (SELECT value FROM json_each(?))`)
    .bind(workspace, JSON.stringify(ids)).all()).results : [];
  const byId = new Map(users.map((row) => [row.id, row.bale_chat_id]));
  const destinations = new Map();
  for (const { ids, group, route, message } of notices) {
    for (const user of ids ?? []) {
      const chat = byId.get(user);
      if (chat && !destinations.has(chat)) destinations.set(chat, { chat, user, route, message });
    }
    if (group && !destinations.has(group)) destinations.set(group, { chat: group, route, message });
  }
  if (!destinations.size) return null;
  const rows = [...destinations.values()].map(({ chat, user = null, route, message }) =>
    [`${workspace}:event:${operationId}:${chat}`, chat, user, route, message.slice(0, MAX_MESSAGE).replace(/[\uD800-\uDBFF]$/u, '')]);
  const followupGuard = current.kind === 'followup'
    ? "AND EXISTS(SELECT 1 FROM records WHERE workspace=? AND id=? AND kind='task' AND deleted=0 AND json_extract(payload,'$.assignee')=?)"
    : '';
  const followupArgs = followupGuard ? [workspace, task.id, task.payload.assignee] : [];
  // Clients submit new series in date order. Earlier records still count after cancellation or deletion.
  const series = current.kind === 'meeting' && !previous ? current.payload.series : null;
  const seriesGuard = series
    ? "AND NOT EXISTS(SELECT 1 FROM records WHERE workspace=? AND kind='meeting' AND json_extract(payload,'$.series')=? AND id<>?)"
    : '';
  const seriesArgs = series ? [workspace, series, current.id] : [];
  return env.DB.prepare(`INSERT OR IGNORE INTO bale_outbox(id,workspace,chat_id,recipient_id,route,message,next_attempt,created)
    SELECT json_extract(value,'$[0]'),?,json_extract(value,'$[1]'),json_extract(value,'$[2]'),
      json_extract(value,'$[3]'),json_extract(value,'$[4]'),?,? FROM json_each(?)
    WHERE EXISTS(SELECT 1 FROM records WHERE workspace=? AND id=? AND operation=?) ${followupGuard} ${seriesGuard}`)
    .bind(workspace, current.changed, current.changed, JSON.stringify(rows), workspace, current.id, operationId, ...followupArgs, ...seriesArgs);
}

function agendaMessages(day, meetings) {
  const heading = '📅 برنامهٔ جلسات شما برای ' + date(day);
  const pages = [];
  let page = '';
  for (const { payload: p } of meetings) {
    const line = `• ${time(p)} | ${plain(p.title)}${p.reserved ? ' (رزرو)' : ''}${p.location ? ' | ' + plain(p.location) : ''}`;
    if (page && page.length + line.length > MAX_MESSAGE - heading.length - 40) {
      pages.push(page);
      page = '';
    }
    page += (page ? '\n' : '') + line;
  }
  if (page) pages.push(page);
  return pages.map((lines, index) => heading + (pages.length > 1 ? ` (${index + 1}/${pages.length})` : '') + '\n' + lines);
}

export async function enqueueBaleAgendas(env, now = Date.now()) {
  const today = officeDay(now);
  if (now < officeTime(today, 22 * 60)) return;
  const tomorrow = today + 1;
  const expires = officeTime(tomorrow, 6 * 60);
  const { results } = await env.DB.prepare(`SELECT m.workspace,u.id AS recipient,u.bale_chat_id AS chat,m.payload
    FROM records m JOIN bale_settings s ON s.workspace=m.workspace
    JOIN json_each(m.payload,'$.attendees') attendees
    JOIN users u ON u.workspace=m.workspace AND u.id=attendees.value
    WHERE m.kind='meeting' AND m.deleted=0 AND json_extract(m.payload,'$.date')=?
      AND COALESCE(json_extract(m.payload,'$.cancelled'),0)=0
      AND s.enabled=1 AND s.token<>'' AND s.nightly_agenda=1 AND u.active=1 AND u.bale_chat_id<>''
      AND NOT EXISTS(SELECT 1 FROM bale_agenda_runs r WHERE r.workspace=m.workspace AND r.recipient=u.id AND r.day=?)
    ORDER BY m.workspace,u.id,COALESCE(json_extract(m.payload,'$.start'),1440),
      COALESCE(json_extract(m.payload,'$.end'),1440),m.id`).bind(tomorrow, tomorrow).all();
  const schedules = new Map();
  for (const row of results) {
    const key = row.workspace + ':' + row.recipient;
    if (!schedules.has(key)) schedules.set(key, { workspace: row.workspace, recipient: row.recipient, chat: row.chat, meetings: [] });
    schedules.get(key).meetings.push({ payload: JSON.parse(row.payload) });
  }
  const entries = [...schedules.values()];
  for (let offset = 0; offset < entries.length; offset += 25) {
    const batch = crypto.randomUUID();
    const members = entries.slice(offset, offset + 25);
    const rows = members.flatMap(({ workspace, recipient, chat, meetings }) =>
      agendaMessages(tomorrow, meetings).map((message, part) =>
        [`${workspace}:agenda:${tomorrow}:${recipient}:${String(part).padStart(6, '0')}`, workspace, recipient, chat, message]));
    await env.DB.batch([
      env.DB.prepare(`INSERT OR IGNORE INTO bale_agenda_runs(workspace,recipient,day,batch)
        SELECT json_extract(value,'$[0]'),json_extract(value,'$[1]'),?,? FROM json_each(?)`)
        .bind(tomorrow, batch, JSON.stringify(members.map(({ workspace, recipient }) => [workspace, recipient]))),
      env.DB.prepare(`INSERT OR IGNORE INTO bale_outbox(id,workspace,recipient_id,chat_id,message,route,next_attempt,created,expires_at)
        SELECT json_extract(value,'$[0]'),r.workspace,r.recipient,json_extract(value,'$[3]'),
          json_extract(value,'$[4]'),'agenda',?,?,?
        FROM json_each(?) JOIN bale_agenda_runs r ON r.workspace=json_extract(value,'$[1]')
          AND r.recipient=json_extract(value,'$[2]') AND r.day=? AND r.batch=?`)
        .bind(now, now, expires, JSON.stringify(rows), tomorrow, batch),
    ]);
  }
  await env.DB.prepare('DELETE FROM bale_agenda_runs WHERE day<?').bind(today - 30).run();
}

const allowedTarget = `(q.route='' OR
  (q.route='meetingGroup' AND s.announce_meetings=1 AND s.group_chat_id=q.chat_id) OR
  (q.route='taskGroup' AND s.announce_resolutions=1 AND s.group_chat_id=q.chat_id) OR
  ((CASE q.route WHEN 'meetingDirect' THEN s.dm_attendees WHEN 'taskDirect' THEN s.dm_assignees
      WHEN 'agenda' THEN s.nightly_agenda ELSE 0 END)=1 AND EXISTS(
    SELECT 1 FROM users u WHERE u.workspace=q.workspace AND u.id=q.recipient_id
      AND u.active=1 AND u.bale_chat_id=q.chat_id)))`;

async function deliverBale(env, item, now) {
  const lease = now + 30000;
  const claimed = await env.DB.prepare('UPDATE bale_outbox SET next_attempt=? WHERE id=? AND delivered=0 AND next_attempt=?')
    .bind(lease, item.id, item.next_attempt).run();
  if (!claimed.meta?.changes) return;
  const settings = await env.DB.prepare(`SELECT s.token FROM bale_outbox q JOIN bale_settings s USING(workspace)
    WHERE q.id=? AND q.delivered=0 AND s.enabled=1 AND s.token<>'' AND ${allowedTarget}`).bind(item.id).first();
  const finish = (delivered, error = '') => env.DB.prepare('UPDATE bale_outbox SET delivered=?,last_error=? WHERE id=? AND next_attempt=? AND delivered=0')
    .bind(delivered, error, item.id, lease).run();
  if (!settings || item.expires_at && item.expires_at <= now) return finish(3);

  let retryAfter = 0;
  try {
    const response = await fetch(`https://tapi.bale.ai/bot${settings.token}/sendMessage`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ chat_id: item.chat_id, text: item.message }),
      redirect: 'error', signal: AbortSignal.timeout(12000),
    });
    const result = await response.json().catch(() => null);
    if (response.ok && result?.ok === true) return finish(1);
    const status = Number.isInteger(result?.error_code) ? result.error_code : response.status;
    if (status === 429) retryAfter = Math.min(DAY, (Number(result?.parameters?.retry_after) || 0) * 1000);
    else if (status >= 400 && status < 500 && status !== 408)
      return finish(2, status === 401 ? 'بله توکن ربات را نپذیرفت' : `بله پیام را نپذیرفت (${status})`);
  } catch {
    // Transport failures and malformed upstream replies use the same retry limit.
  }
  if (item.attempts + 1 >= MAX_ATTEMPTS) return finish(2, 'پس از چند تلاش ارسال نشد');
  const delay = Math.max(retryAfter, Math.min(3600000, 30000 * 2 ** item.attempts));
  await env.DB.prepare(`UPDATE bale_outbox SET attempts=attempts+1,next_attempt=?,last_error=?
    WHERE id=? AND next_attempt=? AND delivered=0`)
    .bind(now + delay, 'خطای موقت شبکه یا سرویس بله', item.id, lease).run();
}

export async function flushBale(env, now = Date.now(), { includeAgenda = true } = {}) {
  const started = Date.now();
  await env.DB.prepare(`UPDATE bale_outbox SET delivered=3 WHERE delivered=0 AND expires_at>0 AND expires_at<=?`).bind(now).run();
  const { results } = await env.DB.prepare(`SELECT q.* FROM bale_outbox q JOIN bale_settings s USING(workspace)
    WHERE q.delivered=0 AND q.next_attempt<=? AND s.enabled=1 AND s.token<>'' AND (? OR q.route<>'agenda')
    ORDER BY q.next_attempt,q.created,q.rowid LIMIT 50`).bind(now, includeAgenda ? 1 : 0).all();
  // Keep the order of messages to the same conversation while processing other conversations concurrently.
  const byChat = new Map();
  for (const item of results) {
    const key = item.workspace + ':' + item.chat_id;
    if (!byChat.has(key)) byChat.set(key, []);
    byChat.get(key).push(item);
  }
  const chats = [...byChat.values()];
  for (let i = 0; i < chats.length; i += 5) {
    await Promise.all(chats.slice(i, i + 5).map(async (items) => {
      for (const item of items) await deliverBale(env, item, now + Date.now() - started);
    }));
  }
  await env.DB.prepare('DELETE FROM bale_outbox WHERE created<? AND delivered<>0').bind(now - 30 * DAY).run();
}
