--liquibase formatted sql

--changeset notifications:001
CREATE TABLE notification_inbox (
    id UUID PRIMARY KEY,
    event_id UUID NOT NULL,
    recipient_id UUID NOT NULL,
    type VARCHAR(32) NOT NULL,
    application_id UUID NOT NULL,
    message TEXT NOT NULL,
    occurred_at TIMESTAMPTZ(6) NOT NULL,
    read_at TIMESTAMPTZ(6),
    review_deadline TIMESTAMPTZ(6),
    status VARCHAR(16),
    resolution_reason VARCHAR(32),
    CONSTRAINT notification_inbox_event_recipient_unique UNIQUE (event_id, recipient_id),
    CONSTRAINT notification_inbox_type_fields CHECK (
        (type IN ('APPLICATION_ACCEPTED', 'APPLICATION_REVIEW_REQUESTED')
            AND review_deadline IS NOT NULL AND status IS NULL AND resolution_reason IS NULL)
        OR (type = 'APPLICATION_FINALIZED' AND review_deadline IS NULL
            AND status IS NOT NULL AND status IN ('APPROVED', 'REJECTED')
            AND (resolution_reason IS NULL OR (status = 'REJECTED' AND resolution_reason = 'REVIEW_EXPIRED')))
    )
);

CREATE INDEX notification_inbox_recipient_idx ON notification_inbox (recipient_id, occurred_at DESC, id);
