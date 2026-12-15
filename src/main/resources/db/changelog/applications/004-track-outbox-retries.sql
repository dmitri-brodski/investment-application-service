--liquibase formatted sql

--changeset applications:004
ALTER TABLE application_outbox
    ADD COLUMN publication_attempts INTEGER NOT NULL DEFAULT 0 CHECK (publication_attempts >= 0),
    ADD COLUMN next_publication_at TIMESTAMPTZ(6);
