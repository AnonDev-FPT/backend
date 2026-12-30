-- V6: Tighten job pause limit to max 14 cumulative days + max 2 pauses per job,
-- and add notifications table for 48h pre-expiry pause reminders.

ALTER TABLE job_postings
    ADD COLUMN IF NOT EXISTS pause_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS pause_reminder_48h_sent_at TIMESTAMPTZ;

UPDATE job_postings
SET pause_count = 1
WHERE pause_count = 0
  AND (status = 'PAUSED' OR paused_days_used > 0 OR paused_seconds_used > 0);

CREATE TABLE IF NOT EXISTS notifications (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type VARCHAR(50) NOT NULL,
    title VARCHAR(255) NOT NULL,
    message TEXT NOT NULL,
    reference_id UUID,
    is_read BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_notifications_user_created
    ON notifications(user_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_notifications_user_unread
    ON notifications(user_id, is_read);
