--liquibase formatted sql

--changeset applications:003
CREATE TABLE application_expiry_lease (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    owner_token UUID,
    expires_at TIMESTAMPTZ(6),
    CHECK ((owner_token IS NULL) = (expires_at IS NULL))
);

INSERT INTO application_expiry_lease (id) VALUES (1);
