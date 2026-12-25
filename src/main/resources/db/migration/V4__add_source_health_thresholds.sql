CREATE TABLE health_threshold (
    id TINYINT NOT NULL,
    unstable_failures INT NOT NULL,
    broken_failures INT NOT NULL,
    dormant_days INT NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT ck_health_threshold_single_row CHECK (id = 1)
);

INSERT INTO health_threshold (id, unstable_failures, broken_failures, dormant_days) VALUES (1, 2, 5, 90);

ALTER TABLE source
    ADD COLUMN unstable_failures INT NULL,
    ADD COLUMN broken_failures INT NULL,
    ADD COLUMN dormant_days INT NULL;

ALTER TABLE item ADD INDEX idx_item_source_listed_at (source_id, listed_at);
