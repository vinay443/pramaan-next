-- DriftEvent.diffHash is a plain String with @Column(length = 64). Hibernate's schema validator expects VARCHAR, but
-- V25__tech_baseline_drift.sql created the column as CHAR(64) (bpchar), so the backend refused to start on PostgreSQL
-- ("found [bpchar], but expecting [varchar(64)]"). V25 has already been applied to dev databases and must not be edited:
-- fix forward, exactly as V10/V11 did for the evidence sha256 columns. The hash is a 64-character hex string, so no data changes.
ALTER TABLE drift_event ALTER COLUMN diff_hash TYPE VARCHAR(64);
