ALTER TABLE users ADD COLUMN bale_chat_id TEXT;
CREATE TABLE bale_settings(
  workspace TEXT PRIMARY KEY REFERENCES workspaces(id) ON DELETE CASCADE,
  enabled INTEGER NOT NULL DEFAULT 0,
  token TEXT NOT NULL DEFAULT '',
  group_chat_id TEXT NOT NULL DEFAULT '',
  announce_meetings INTEGER NOT NULL DEFAULT 1,
  announce_resolutions INTEGER NOT NULL DEFAULT 1,
  dm_attendees INTEGER NOT NULL DEFAULT 1,
  dm_assignees INTEGER NOT NULL DEFAULT 1,
  meeting_template TEXT NOT NULL DEFAULT '📅 جلسهٔ جدید: {title}\nتاریخ: {date}\nساعت: {time}\nمکان: {location}',
  resolution_template TEXT NOT NULL DEFAULT '📝 مصوبهٔ جدید: {title}\nمسئول: {owner}\nمهلت: {due}'
);
CREATE TABLE bale_outbox(
  id TEXT PRIMARY KEY,
  workspace TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
  chat_id TEXT NOT NULL,
  message TEXT NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0,
  next_attempt INTEGER NOT NULL DEFAULT 0,
  created INTEGER NOT NULL,
  delivered INTEGER NOT NULL DEFAULT 0
  ,last_error TEXT NOT NULL DEFAULT ''
);
CREATE INDEX bale_outbox_pending ON bale_outbox(delivered,next_attempt,created);
