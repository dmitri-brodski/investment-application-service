--liquibase formatted sql

--changeset applications:001
CREATE TABLE applications (
    id UUID PRIMARY KEY,
    requester_id UUID NOT NULL,
    title TEXT NOT NULL CONSTRAINT applications_title_not_blank CHECK (title ~ '[^[:space:]]'),
    description TEXT NOT NULL CONSTRAINT applications_description_not_blank CHECK (description ~ '[^[:space:]]'),
    amount NUMERIC NOT NULL CHECK (amount > 0 AND amount < 'Infinity'::numeric AND scale(amount) <= 2),
    currency VARCHAR(3) NOT NULL CHECK (currency IN ('EUR', 'USD')),
    category_id UUID NOT NULL,
    cost_center_id UUID NOT NULL,
    applied_rate NUMERIC(5, 4) NOT NULL CHECK (applied_rate > 0 AND applied_rate < 'Infinity'::numeric),
    required_approvals NUMERIC NOT NULL CHECK (
        required_approvals > 0 AND required_approvals < 'Infinity'::numeric AND scale(required_approvals) = 0
    ),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED')),
    created_at TIMESTAMPTZ(6) NOT NULL,
    review_deadline TIMESTAMPTZ(6) NOT NULL
);

CREATE INDEX applications_created_idx ON applications (created_at DESC, id);
CREATE INDEX applications_requester_created_idx ON applications (requester_id, created_at DESC, id);
CREATE INDEX applications_pending_deadline_idx ON applications (review_deadline, id) WHERE status = 'PENDING';

CREATE TABLE application_outbox (
    event_id UUID PRIMARY KEY,
    application_id UUID NOT NULL REFERENCES applications (id),
    event_type VARCHAR(64) NOT NULL,
    schema_version INTEGER NOT NULL CHECK (schema_version > 0),
    occurred_at TIMESTAMPTZ(6) NOT NULL,
    payload JSONB NOT NULL,
    published_at TIMESTAMPTZ(6),
    CONSTRAINT application_outbox_unique_type UNIQUE (application_id, event_type)
);

CREATE INDEX application_outbox_pending_idx ON application_outbox (occurred_at, event_id) WHERE published_at IS NULL;
