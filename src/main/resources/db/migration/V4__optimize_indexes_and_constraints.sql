-- V4: Fix DISPUTE_REFUNDED check constraint and add missing indexes for hot queries

DO $$
DECLARE
    con_name text;
BEGIN
    SELECT c.conname INTO con_name
    FROM pg_constraint c
    JOIN pg_class t ON c.conrelid = t.oid
    WHERE t.relname = 'interview_invitations'
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) ILIKE '%post_unlock_hiring_status%';
    IF con_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE interview_invitations DROP CONSTRAINT %I', con_name);
    END IF;
END $$;

ALTER TABLE interview_invitations
    ADD CONSTRAINT chk_invitations_post_unlock_hiring_status
    CHECK (post_unlock_hiring_status IN (
        'AWAITING_UPDATE', 'INTERVIEW_SCHEDULED', 'HIRED', 'REJECTED', 'DISPUTE_REFUNDED'
    ));

-- Hot path indexes for jobs, attempts, invitations, billing, and proctoring retention
CREATE INDEX IF NOT EXISTS idx_job_postings_company_status
    ON job_postings(company_id, status);

CREATE INDEX IF NOT EXISTS idx_job_postings_status_published
    ON job_postings(status, published_at DESC);

CREATE INDEX IF NOT EXISTS idx_test_attempts_job_passed
    ON test_attempts(job_posting_id, is_passed_threshold);

CREATE INDEX IF NOT EXISTS idx_test_attempts_candidate
    ON test_attempts(candidate_id);

CREATE INDEX IF NOT EXISTS idx_invitations_candidate_sent
    ON interview_invitations(candidate_id, sent_at DESC);

CREATE INDEX IF NOT EXISTS idx_invitations_company
    ON interview_invitations(company_id);

CREATE INDEX IF NOT EXISTS idx_invitations_status_expires
    ON interview_invitations(invitation_status, expires_at);

CREATE INDEX IF NOT EXISTS idx_invitations_overdue_status
    ON interview_invitations(invitation_status, post_unlock_hiring_status, status_update_deadline);

CREATE INDEX IF NOT EXISTS idx_company_subs_company_status
    ON company_subscriptions(company_id, status);

CREATE INDEX IF NOT EXISTS idx_wallet_tx_company_created
    ON wallet_transactions(company_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_proctoring_logs_expiry
    ON proctoring_logs(is_anonymized_after_expiry, retention_expires_at);
