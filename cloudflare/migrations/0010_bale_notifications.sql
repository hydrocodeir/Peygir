ALTER TABLE bale_settings ADD COLUMN nightly_agenda INTEGER NOT NULL DEFAULT 1;
ALTER TABLE bale_outbox ADD COLUMN recipient_id TEXT;
ALTER TABLE bale_outbox ADD COLUMN route TEXT NOT NULL DEFAULT '';
ALTER TABLE bale_outbox ADD COLUMN expires_at INTEGER NOT NULL DEFAULT 0;
CREATE TABLE bale_agenda_runs(workspace TEXT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,recipient TEXT NOT NULL,day INTEGER NOT NULL,batch TEXT NOT NULL,PRIMARY KEY(workspace,recipient,day));
CREATE INDEX IF NOT EXISTS records_meeting_series ON records(workspace,json_extract(payload,'$.series')) WHERE kind='meeting';
