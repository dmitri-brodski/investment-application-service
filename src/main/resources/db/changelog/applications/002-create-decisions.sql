--liquibase formatted sql

--changeset applications:002
ALTER TABLE applications ADD COLUMN resolution_reason VARCHAR(32)
    CONSTRAINT applications_resolution_reason_check CHECK (
        resolution_reason IS NULL OR (status = 'REJECTED' AND resolution_reason = 'REVIEW_EXPIRED')
    );

CREATE TABLE application_decisions (
    id UUID PRIMARY KEY,
    application_id UUID NOT NULL REFERENCES applications (id),
    approver_id UUID NOT NULL,
    outcome VARCHAR(7) NOT NULL CHECK (outcome IN ('APPROVE', 'REJECT')),
    comment TEXT,
    recorded_at TIMESTAMPTZ(6) NOT NULL,
    CONSTRAINT application_decisions_unique_approver UNIQUE (application_id, approver_id)
);

CREATE INDEX application_decisions_history_idx ON application_decisions (application_id, recorded_at, id);
