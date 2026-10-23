-- Framework / reusable-control (RC) onboarding model + deterministic RC assessments.
-- DEMO data: every mapping is seeded UNASSESSED / non-authoritative / PENDING_INTERNAL_VALIDATION.
-- Additive only: the JSON control catalogues and every existing table keep working unchanged.

CREATE TABLE framework (
    id            UUID PRIMARY KEY,
    code          VARCHAR(40)  NOT NULL UNIQUE,
    label         VARCHAR(120) NOT NULL,
    display_order INT          NOT NULL DEFAULT 0,
    mock          BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL
);

CREATE TABLE reusable_control (
    id          UUID PRIMARY KEY,
    rc_id       VARCHAR(20)  NOT NULL UNIQUE,
    name        VARCHAR(200) NOT NULL,
    domain      VARCHAR(80),
    description VARCHAR(1000),
    mock        BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ  NOT NULL
);

CREATE TABLE framework_rc_mapping (
    id                UUID PRIMARY KEY,
    framework_code    VARCHAR(40) NOT NULL REFERENCES framework(code),
    rc_id             VARCHAR(20) NOT NULL REFERENCES reusable_control(rc_id),
    mapping_strength  VARCHAR(20) NOT NULL DEFAULT 'UNASSESSED',
    authoritative     BOOLEAN     NOT NULL DEFAULT FALSE,
    mapping_source    VARCHAR(40) NOT NULL DEFAULT 'DEMO',
    validation_status VARCHAR(40) NOT NULL DEFAULT 'PENDING_INTERNAL_VALIDATION',
    created_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_framework_rc_mapping UNIQUE (framework_code, rc_id)
);
CREATE INDEX ix_framework_rc_mapping_rc ON framework_rc_mapping(rc_id);

-- What evidence an RC needs. OS / DB / NGINX / MIDDLEWARE are baseline types here, never frameworks.
CREATE TABLE evidence_requirement (
    id               UUID PRIMARY KEY,
    requirement_key  VARCHAR(40)  NOT NULL UNIQUE,
    rc_id            VARCHAR(20)  NOT NULL REFERENCES reusable_control(rc_id),
    description      VARCHAR(400) NOT NULL,
    technology       VARCHAR(60),
    baseline_type    VARCHAR(40),
    evidence_type    VARCHAR(120),
    expected_criteria VARCHAR(600) NOT NULL,
    rule_id          VARCHAR(60)  NOT NULL,
    mock             BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_evidence_requirement_rc ON evidence_requirement(rc_id);

-- System assessment (never an auditor decision): one row per (application, requirement), upserted per evaluation.
CREATE TABLE rc_assessment (
    id                    UUID PRIMARY KEY,
    application_slug      VARCHAR(120) NOT NULL,
    environment           VARCHAR(40),
    rc_id                 VARCHAR(20)  NOT NULL,
    requirement_key       VARCHAR(40)  NOT NULL,
    rule_id               VARCHAR(60)  NOT NULL,
    result                VARCHAR(30)  NOT NULL,
    expected_criteria     VARCHAR(600) NOT NULL,
    actual_value          VARCHAR(600),
    reason                VARCHAR(1000) NOT NULL,
    evidence_ids          VARCHAR(2000),
    evaluated_at          TIMESTAMPTZ  NOT NULL,
    mock                  BOOLEAN      NOT NULL DEFAULT TRUE,
    production_evidence   BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_rc_assessment UNIQUE (application_slug, requirement_key)
);
CREATE INDEX ix_rc_assessment_app ON rc_assessment(application_slug);
CREATE INDEX ix_rc_assessment_rc ON rc_assessment(rc_id);
