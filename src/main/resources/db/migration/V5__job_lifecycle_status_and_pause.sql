-- V5: Job lifecycle statuses (PAUSED, ARCHIVED, CANCELLED), pause tracking, billing plan tracking, and free-trial refund cap

DO $$
DECLARE
    con_name text;
BEGIN
    SELECT c.conname INTO con_name
    FROM pg_constraint c
    JOIN pg_class t ON c.conrelid = t.oid
    WHERE t.relname = 'job_postings'
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) ILIKE '%status%';
    IF con_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE job_postings DROP CONSTRAINT %I', con_name);
    END IF;
END $$;

ALTER TABLE job_postings
    ADD CONSTRAINT chk_job_postings_status
    CHECK (status IN ('DRAFT', 'ACTIVE', 'PAUSED', 'EXPIRED', 'ARCHIVED', 'CLOSED', 'CANCELLED'));

-- Safely add created_at and backfill existing rows before setting NOT NULL
ALTER TABLE job_postings
    ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ;

UPDATE job_postings
SET created_at = COALESCE(published_at, NOW())
WHERE created_at IS NULL;

ALTER TABLE job_postings
    ALTER COLUMN created_at SET DEFAULT NOW(),
    ALTER COLUMN created_at SET NOT NULL;

UPDATE job_postings
SET published_at = created_at
WHERE published_at IS NULL;

-- Pause tracking (cumulative cap 30 days) & subscription plan snapshot
ALTER TABLE job_postings
    ADD COLUMN IF NOT EXISTS paused_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS paused_days_used INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS paused_seconds_used BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS billing_plan_code VARCHAR(30);

-- Anti-abuse cap: FREE_TRIAL refund allowed at most 1 time per company (MST)
ALTER TABLE companies
    ADD COLUMN IF NOT EXISTS free_job_refund_count INT NOT NULL DEFAULT 0;

-- Indexes for lifecycle sweep scheduler
CREATE INDEX IF NOT EXISTS idx_job_postings_status_expires
    ON job_postings(status, expires_at);

CREATE INDEX IF NOT EXISTS idx_job_postings_paused
    ON job_postings(status, paused_at);
