-- Application technology baseline (versioned per application + environment), drift events and their items.
-- References applications by slug (like evidence_record / rc_assessment); no application or onboarding table is duplicated.
CREATE TABLE tech_baseline (
    id               UUID PRIMARY KEY,
    application_slug VARCHAR(120) NOT NULL,
    environment      VARCHAR(40)  NOT NULL,
    version          INT          NOT NULL,
    components_json  VARCHAR(8000) NOT NULL,
    platform_json    VARCHAR(2000) NOT NULL,
    source           VARCHAR(60)  NOT NULL,
    reason           VARCHAR(30)  NOT NULL,
    mock             BOOLEAN      NOT NULL DEFAULT TRUE,
    captured_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_tech_baseline UNIQUE (application_slug, environment, version)
);
CREATE INDEX ix_tech_baseline_app ON tech_baseline(application_slug);

CREATE TABLE drift_event (
    id               UUID PRIMARY KEY,
    application_slug VARCHAR(120) NOT NULL,
    environment      VARCHAR(40)  NOT NULL,
    baseline_version INT          NOT NULL,
    status           VARCHAR(30)  NOT NULL,
    diff_hash        CHAR(64)     NOT NULL,
    recommendation   VARCHAR(10),
    observed_json    VARCHAR(8000) NOT NULL,
    impact_json      VARCHAR(8000),
    plan_json        VARCHAR(4000),
    scan_id          VARCHAR(64),
    source           VARCHAR(60)  NOT NULL,
    mock             BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    closed_at        TIMESTAMPTZ,
    -- the same diff against the same baseline version is one event, however many times the check runs
    CONSTRAINT uq_drift_event UNIQUE (application_slug, environment, baseline_version, diff_hash)
);
CREATE INDEX ix_drift_event_status ON drift_event(status);

CREATE TABLE drift_item (
    id               UUID PRIMARY KEY,
    drift_event_id   UUID NOT NULL REFERENCES drift_event(id) ON DELETE CASCADE,
    item_type        VARCHAR(30)  NOT NULL,
    technology       VARCHAR(120) NOT NULL,
    role             VARCHAR(30),
    from_value       VARCHAR(120),
    to_value         VARCHAR(120),
    detail           VARCHAR(400)
);
CREATE INDEX ix_drift_item_event ON drift_item(drift_event_id);
