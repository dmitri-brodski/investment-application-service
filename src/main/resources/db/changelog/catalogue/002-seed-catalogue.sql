--liquibase formatted sql

--changeset catalogue:002
INSERT INTO categories (id, name) VALUES
    ('3a77859a-d165-46b8-a847-5c8d3022d4c5', 'Equipment'),
    ('a62d5d21-3f03-45e6-b812-a51526d57495', 'Technology');

INSERT INTO cost_centers (id, name) VALUES
    ('6ee4e320-6c73-45b5-8586-b79a946004e2', 'Engineering'),
    ('29f32cf6-4714-4657-a5bd-2ace0b076e72', 'Facilities'),
    ('a20690a3-dfa3-4a26-8efc-9153d199ddb0', 'Operations');

INSERT INTO category_cost_centers (category_id, cost_center_id) VALUES
    ('3a77859a-d165-46b8-a847-5c8d3022d4c5', '29f32cf6-4714-4657-a5bd-2ace0b076e72'),
    ('3a77859a-d165-46b8-a847-5c8d3022d4c5', 'a20690a3-dfa3-4a26-8efc-9153d199ddb0'),
    ('a62d5d21-3f03-45e6-b812-a51526d57495', '6ee4e320-6c73-45b5-8586-b79a946004e2'),
    ('a62d5d21-3f03-45e6-b812-a51526d57495', 'a20690a3-dfa3-4a26-8efc-9153d199ddb0');
