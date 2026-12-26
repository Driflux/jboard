CREATE TABLE alert_state (
    subject VARCHAR(100) NOT NULL,
    state VARCHAR(20) NOT NULL,
    digest_pending BOOLEAN NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (subject)
);

ALTER TABLE item ADD INDEX idx_item_collected_at (collected_at);
