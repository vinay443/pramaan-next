-- Execution history of predefined-query runs, failed ones included. A failed run has no evidence.
CREATE TABLE predefined_query_run (
    id               UUID PRIMARY KEY,
    control_id       VARCHAR(64)  NOT NULL,
    application_slug VARCHAR(120) NOT NULL,
    mode             VARCHAR(16)  NOT NULL,
    outcome          VARCHAR(30)  NOT NULL,
    evidence_id      UUID,
    sha256           VARCHAR(64),
    error            VARCHAR(1000),
    run_at           TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_predefined_query_run_time ON predefined_query_run(run_at);
CREATE INDEX ix_predefined_query_run_evidence ON predefined_query_run(evidence_id);
