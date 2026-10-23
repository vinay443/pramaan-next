-- An RC assessment is per (application, environment, requirement): the same RC can be evidenced in several
-- environments (e.g. DEMO mock evidence and UAT documents from a SharePoint library) without overwriting each other.
UPDATE rc_assessment SET environment = 'UNSPECIFIED' WHERE environment IS NULL;
ALTER TABLE rc_assessment ALTER COLUMN environment SET NOT NULL;
ALTER TABLE rc_assessment DROP CONSTRAINT uq_rc_assessment;
ALTER TABLE rc_assessment ADD CONSTRAINT uq_rc_assessment UNIQUE (application_slug, environment, requirement_key);
