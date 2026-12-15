--liquibase formatted sql

--changeset catalogue:001
CREATE TABLE categories (
    id UUID PRIMARY KEY,
    name VARCHAR(120) NOT NULL
);

CREATE TABLE cost_centers (
    id UUID PRIMARY KEY,
    name VARCHAR(120) NOT NULL
);

CREATE TABLE category_cost_centers (
    category_id UUID NOT NULL REFERENCES categories (id),
    cost_center_id UUID NOT NULL REFERENCES cost_centers (id),
    PRIMARY KEY (category_id, cost_center_id)
);
