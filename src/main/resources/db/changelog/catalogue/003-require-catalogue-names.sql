--liquibase formatted sql

--changeset catalogue:003
ALTER TABLE categories
    ADD CONSTRAINT categories_name_not_blank CHECK (name ~ '[^[:space:]]');

ALTER TABLE cost_centers
    ADD CONSTRAINT cost_centers_name_not_blank CHECK (name ~ '[^[:space:]]');
