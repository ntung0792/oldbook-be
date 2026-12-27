-- One row per installation. The mode is saved on the first start and never changes.
CREATE TABLE store_setting (
    id   smallint PRIMARY KEY CHECK (id = 1),
    mode text     NOT NULL CHECK (mode IN ('DEMO', 'REAL'))
);
