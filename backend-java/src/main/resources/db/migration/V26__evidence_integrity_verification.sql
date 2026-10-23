-- Persisted hash-integrity verification: state/time/actor of the last check on each version, and a flag on the record
-- when a version's stored bytes no longer match the SHA-256 recorded at ingestion. Additive; nothing is rewritten.
ALTER TABLE evidence_version ADD COLUMN integrity_state      VARCHAR(20) NOT NULL DEFAULT 'NOT_VERIFIED';
ALTER TABLE evidence_version ADD COLUMN integrity_checked_at TIMESTAMPTZ;
ALTER TABLE evidence_version ADD COLUMN integrity_checked_by VARCHAR(160);
ALTER TABLE evidence_record  ADD COLUMN integrity_flagged    BOOLEAN NOT NULL DEFAULT FALSE;
